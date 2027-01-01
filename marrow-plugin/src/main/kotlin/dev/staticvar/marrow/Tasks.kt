package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.BindingRequest
import dev.staticvar.marrow.bindings.BloodLibrary
import dev.staticvar.marrow.bindings.ExportSettings
import dev.staticvar.marrow.bindings.GeneratedDirectories
import dev.staticvar.marrow.bindings.checkDistinctExports
import dev.staticvar.marrow.bindings.checkSameExports
import dev.staticvar.marrow.bindings.commonBindings
import dev.staticvar.marrow.bindings.generateBindings
import dev.staticvar.marrow.bindings.resolve
import dev.staticvar.marrow.bindings.webBindings
import dev.staticvar.marrow.bindings.writeTo
import java.io.File
import java.nio.file.Files
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.newInstance
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.konan.target.PlatformManager

@DisableCachingByDefault(because = "Abstract superclass")
abstract class MarrowTask : DefaultTask() {
    /** See [MarrowExtension.library]. */
    @get:Input
    abstract val library: Property<String>

    @get:Inject
    internal abstract val files: FileSystemOperations

    @get:Inject
    internal abstract val processes: ExecOperations

    /** Removes files from an earlier run, which can have other names. */
    internal fun empty(directory: File) {
        files.delete { delete(directory) }
        directory.mkdirs()
    }
}

/** Builds the Blood library and its header for one target. */
@DisableCachingByDefault(because = "Blood has its own cache")
abstract class BuildBlood : MarrowTask() {
    @get:Input
    abstract val target: Property<BloodTarget>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    /** Identifies the tools that Marrow installs. The installations are not inputs, because Marrow verifies them before use. */
    @get:Input
    val toolDigests: List<String>
        get() = listOfNotNull(Release.macosArm64, WasmLinker.distribution.takeIf { target.get().isWeb }).map { it.archiveSha256 }

    /** Where Marrow installs the tools when this task runs. */
    @get:Internal
    abstract val toolCache: DirectoryProperty

    /** An archive of the locked Blood release to install instead of a download. */
    @get:Internal
    abstract val toolchainArchive: RegularFileProperty

    /** Whether Gradle or Blood is offline. Then this task downloads nothing. */
    @get:Internal
    abstract val offline: Property<Boolean>

    /** See [userSettings]. */
    @get:Input
    abstract val bloodSettings: MapProperty<String, String>

    /** The `BLOOD_TOOLCHAIN` environment variable. */
    @get:Input
    @get:Optional
    abstract val requestedToolchain: Property<String>

    /** Every place where Blood looks for the manifest that governs [source]. Most of these files do not exist. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val manifests: List<File>
        get() = directories().flatMap { listOf(it.resolve("workspace.blood"), it.resolve("package.blood")) }

    /** Every place where Blood looks for a standard library that replaces its own. These files do not exist in a valid build. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val localLibraries: List<File>
        get() = directories().map { it.resolve("std/package.blood") }

    /** Every place where Blood looks for the lock file of the packages that [source] needs. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val lockFiles: List<File>
        get() = directories().map { it.resolve("package.lock") }

    /** The [manifests], [lockFiles] and [localLibraries] that are symbolic links. Blood rejects or ignores them, but Gradle follows them. */
    @get:Input
    val symbolicLinks: List<String>
        get() = (manifests + lockFiles + localLibraries.flatMap { listOf(it.parentFile, it) })
            .filter { Files.isSymbolicLink(it.toPath()) }
            .map(File::getPath)

    @get:Input
    @get:Optional
    abstract val ndk: Property<String>

    /** See [MarrowExtension.llvmBin]. Only Linux targets use it. */
    @get:Input
    @get:Optional
    abstract val llvmBin: Property<String>

    /** The Kotlin/Native distribution whose LLVM is the default for [llvmBin]. */
    @get:Input
    @get:Optional
    abstract val konanHome: Property<String>

    /** The `BLOOD_WASM_LD` environment variable. Only the web target uses it. */
    @get:Input
    @get:Optional
    abstract val requestedWasmLinker: Property<String>

    /** The first `wasm-ld` on the PATH. Only the web target uses it. */
    @get:Input
    @get:Optional
    abstract val wasmLinkerOnPath: Property<String>

    /** The file at [requestedWasmLinker] or [wasmLinkerOnPath], if there is one. An update of LLVM changes the file and not its path. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    @get:Optional
    val wasmLinkerFile: Provider<File>
        get() = requestedWasmLinker.orElse(wasmLinkerOnPath).map { File(it).takeIf(File::isFile) }

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    /**
     * A [snapshot] of the other packages in the workspace that the last build used.
     * Only Blood can list these packages, so they are not inputs that Gradle knows before this task runs.
     */
    @get:OutputFile
    abstract val localDependencies: RegularFileProperty

    @get:Internal
    val header: Provider<RegularFile> get() = outputDirectory.file(library.map { BloodLibrary(it).bloodHeader })

    /** The WebAssembly module. Only the web target has one. */
    @get:Internal
    val wasm: Provider<RegularFile> get() = outputDirectory.file(library.map { BloodLibrary(it).wasmModule })

    init {
        outputs.upToDateWhen { (it as BuildBlood).hasCurrentDependencies() }
    }

    private fun hasCurrentDependencies(): Boolean {
        val file = localDependencies.get().asFile
        return file.isFile && isCurrent(file.readText(), outputDirectory.get().asFile.canonicalFile)
    }

    @TaskAction
    fun build() {
        val distribution = Release.distributionFor(System.getProperty("os.name"), System.getProperty("os.arch"))
        // Fails before a download if the NDK is missing or the linker in BLOOD_WASM_LD is not valid.
        ndk.orNull?.let(::androidCompiler)
        val web = if (target.get().isWeb) webEnvironment() else emptyMap()
        val toolchain = install(distribution, toolchainArchive.orNull?.asFile)
        val compiler = BloodCompiler(processes, toolchain, source.get().asFile.canonicalFile, bloodSettings.get(), offline.get())
        compiler.checkLock(requestedToolchain.orNull, manifests, localLibraries)

        val names = BloodLibrary(library.get())
        val output = outputDirectory.get().asFile
        // Before the build, so that a change during the build counts as a change after it.
        localDependencies.get().asFile.writeText(snapshot(compiler.localDependencies(names.library), output.canonicalFile))
        empty(output)
        val file = output.resolve(target.get().bloodFile(names))
        val linux = if (target.get().isLinux) linuxEnvironment() else emptyMap()
        compiler.run(
            "build", names.library, "--release", "--target", target.get().triple, "--emit", target.get().emit,
            "--rt-prefix", names.runtimePrefix, "--emit-header", output.resolve(names.bloodHeader), "-o", file,
        ) {
            if (target.get().isMacos) environment("MACOSX_DEPLOYMENT_TARGET", MACOS_VERSION)
            ndk.orNull?.let { environment("ANDROID_NDK_HOME", it) }
            environment(linux)
            environment(web)
        }
        if (target.get() == BloodTarget.JVM) {
            processes.exec { commandLine("install_name_tool", "-id", "@rpath/${file.name}", file) }
            processes.exec { commandLine("codesign", "--force", "--sign", "-", file) }
        }
    }

    private fun install(distribution: Distribution, archive: File? = null): File {
        val cache = toolCache.get().asFile.resolve(distribution.tool.lowercase())
        return BloodInstaller(processes, distribution, cache.toPath(), archive, offline.get()).install()
    }

    /** [source] and its parents, nearest first. */
    private fun directories() = generateSequence(source.get().asFile.canonicalFile) { it.parentFile }.toList()

    private fun linuxEnvironment(): Map<String, String> {
        val bin = llvmBin.orNull ?: kotlinNativeLlvm()
        check(File(bin, "ld.lld").canExecute()) {
            "Marrow needs ld.lld for Linux targets, but $bin does not have it. " +
                "Set marrow.llvmBin or BLOOD_LLVM_BIN to the bin directory of an LLVM with lld, " +
                "or remove both to use the LLVM of Kotlin/Native."
        }
        // Blood requires AVX2 or LSE by default. Kotlin/Native binaries run on any x86-64 or ARMv8 CPU.
        return mapOf("BLOOD_LLVM_BIN" to bin, "BLOOD_CPU" to "generic")
    }

    private fun webEnvironment(): Map<String, File> {
        val requested = requestedWasmLinker.orNull
        val existing = wasmLinkerFile.orNull?.takeIf(File::canExecute)
        if (requested != null && existing == null) throw GradleException(
            "BLOOD_WASM_LD is '$requested', which is not an executable file. " +
                "Set it to the full path of a wasm-ld, or unset it to let Marrow select the linker for the js and wasmJs targets.",
        )
        val linker = existing?.takeIf { requested != null || WasmLinker.isReplaceableBy(it, processes) }
            ?: install(WasmLinker.distribution).resolve(WasmLinker.EXECUTABLE)
        return mapOf("BLOOD_WASM_LD" to linker)
    }

    private fun kotlinNativeLlvm(): String {
        val home = konanHome.get()
        if (offline.get()) checkInstalled(home)
        val host = PlatformManager(home).hostPlatform
        if (offline.get()) checkInstalled(host.absoluteLlvmHome) else host.downloadDependencies()
        return "${host.absoluteLlvmHome}/bin"
    }

    private fun checkInstalled(directory: String) {
        if (File(directory).isDirectory) return
        throw GradleException(
            "Marrow needs the LLVM of Kotlin/Native for Linux targets, but $directory is missing and the build is offline. " +
                "Build once without --offline and BLOOD_OFFLINE, or set marrow.llvmBin to the bin directory of an LLVM with lld.",
        )
    }
}

/** Reads the exports of the Blood package from [header]. */
@DisableCachingByDefault(because = "Abstract superclass")
abstract class BindingTask : MarrowTask() {
    /** See [MarrowExtension.kotlinPackage]. */
    @get:Input
    abstract val kotlinPackage: Property<String>

    /** See [BloodPackage.objectName]. */
    @get:Input
    abstract val objectName: Property<String>

    /** See [BloodPackage.function]. */
    @get:Input
    internal abstract val settings: MapProperty<String, ExportSettings>

    /** See [BloodPackage.exclude]. */
    @get:Input
    abstract val excluded: SetProperty<String>

    /** The header of the target that supplies the shared bindings. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val header: RegularFileProperty

    @get:Input
    abstract val headerTarget: Property<BloodTarget>

    internal fun request() = BindingRequest(library.get(), kotlinPackage.get(), objectName.get(), settings.get(), excluded.get())

    internal fun sharedSpec() = request().resolve(header.get().asFile.readText(), headerTarget.get().isWeb)
}

/**
 * Fails if a target does not export what the shared bindings call, or if another package of the module exports the same function.
 * The tasks that use the Blood library of the target need this one.
 */
@DisableCachingByDefault(because = "Not worth caching")
abstract class CheckBindings : BindingTask() {
    @get:Input
    abstract val target: Property<BloodTarget>

    /** The headers of all packages in the module for [target]. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val targetHeaders: ConfigurableFileCollection

    init {
        // Without this, Gradle runs a task without outputs each time.
        outputs.upToDateWhen { true }
    }

    @TaskAction
    fun check() {
        val request = request()
        val headers = targetHeaders.associate { it.nameWithoutExtension to it.readText() }
        sharedSpec().checkSameExports(request.resolve(headers.getValue(request.library), target.get().isWeb))
        request.checkDistinctExports(headers)
    }
}

/**
 * Generates the Kotlin and C sources that all targets share. A module with only web targets gets only [common].
 *
 * Each directory is a separate output because the Android plugin reads `baselineProfiles` next to a source directory.
 */
@DisableCachingByDefault(because = "Not worth caching")
abstract class GenerateBindings : BindingTask() {
    /** The parent of the [GeneratedDirectories]. */
    @get:Internal
    abstract val outputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val common: DirectoryProperty

    @get:OutputDirectory
    abstract val jni: DirectoryProperty

    @get:OutputDirectory
    abstract val jvm: DirectoryProperty

    @get:OutputDirectory
    abstract val native: DirectoryProperty

    @get:OutputDirectory
    abstract val c: DirectoryProperty

    init {
        common.set(outputDirectory.dir(GeneratedDirectories.COMMON))
        jni.set(outputDirectory.dir(GeneratedDirectories.JNI))
        jvm.set(outputDirectory.dir(GeneratedDirectories.JVM))
        native.set(outputDirectory.dir(GeneratedDirectories.NATIVE))
        c.set(outputDirectory.dir(GeneratedDirectories.C))
    }

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        empty(output)
        val spec = sharedSpec()
        val files = if (headerTarget.get().isWeb) {
            listOf(commonBindings(spec))
        } else {
            generateBindings(spec, header.get().asFile.readText(), excluded.get())
        }
        files.writeTo(output)
    }
}

/** The largest module that Chrome compiles or starts on the main thread of a page without waiting. It was 4 KiB before Chrome 115. */
private const val CHROME_PAGE_LIMIT = 8 * 1024 * 1024

/** Generates the Kotlin sources for the js and wasmJs targets. Both contain the Blood module. */
@DisableCachingByDefault(because = "Not worth caching")
abstract class GenerateWebBindings : BindingTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val wasm: RegularFileProperty

    /** The parent of [js] and [wasmJs]. */
    @get:Internal
    abstract val outputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val js: DirectoryProperty

    @get:OutputDirectory
    abstract val wasmJs: DirectoryProperty

    init {
        js.set(outputDirectory.dir(GeneratedDirectories.JS))
        wasmJs.set(outputDirectory.dir(GeneratedDirectories.WASM_JS))
    }

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        empty(output)
        val module = wasm.get().asFile.readBytes()
        if (module.size > CHROME_PAGE_LIMIT) logger.warn(
            "The Blood library '${library.get()}' has ${module.size} bytes for the web. Chrome does not start more than " +
                "$CHROME_PAGE_LIMIT bytes on the main thread of a page, so every call fails there. " +
                "Make the library smaller, or call it only in web workers or Node.js.",
        )
        webBindings(sharedSpec(), module).writeTo(output)
    }
}

/** Links the JNI adapter and puts it next to the Blood library, in the layout that the JVM or Android packages. */
@DisableCachingByDefault(because = "Not worth caching")
abstract class LinkJni : MarrowTask() {
    /** See [MarrowExtension.kotlinPackage]. */
    @get:Input
    abstract val kotlinPackage: Property<String>

    @get:Input
    abstract val target: Property<BloodTarget>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val blood: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    /** See [MarrowExtension.jdkHome]. */
    @get:Internal
    abstract val jdkHome: DirectoryProperty

    /** The `include` directory of a JDK. Android uses the headers in [ndk] instead. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:Optional
    val jdkHeaders: Provider<File>
        get() = providers.systemProperty("java.home").map { current ->
            if (target.get() == BloodTarget.ANDROID) return@map null
            jniHeaders(jdkHome.orNull?.asFile, File(current)) { objects.newInstance<JniHeaders>().detect() }
        }

    @get:Inject
    internal abstract val providers: ProviderFactory

    @get:Inject
    internal abstract val objects: ObjectFactory

    @get:Input
    @get:Optional
    abstract val ndk: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    /** The directory inside [outputDirectory] that holds the two libraries. */
    @get:Internal
    val libraries: Provider<Directory> get() = outputDirectory.dir(kotlinPackage.map(::layout))

    private fun layout(kotlinPackage: String) =
        if (target.get() == BloodTarget.ANDROID) "arm64-v8a" else kotlinPackage.replace('.', '/')

    @TaskAction
    fun link() {
        val names = BloodLibrary(library.get())
        empty(outputDirectory.get().asFile)
        val libraries = libraries.get().asFile
        val bloodLibrary = libraries.resolve(target.get().bloodFile(names))
        blood.get().asFile.resolve(bloodLibrary.name).copyTo(bloodLibrary)

        val adapter: String
        val compiler: List<String>
        if (target.get() == BloodTarget.ANDROID) {
            adapter = "lib${names.jniLibrary}.so"
            compiler = listOf(
                androidCompiler(ndk.get()).path,
                "-shared", "-fPIC", "-Wl,-z,defs,-z,max-page-size=16384,-soname,$adapter",
            )
        } else {
            adapter = names.jniDylib
            val headers = jdkHeaders.get()
            compiler = listOf(
                "clang", "-dynamiclib", "-mmacosx-version-min=$MACOS_VERSION",
                "-I$headers", "-I$headers/darwin",
                "-install_name", "@rpath/$adapter", "-Wl,-rpath,@loader_path",
            )
        }
        val include = listOf("-I${sources.get()}", "-I${blood.get()}")
        val source = sources.get().file("${names.jniLibrary}.c").asFile
        processes.exec { commandLine(compiler + include + listOf("-O3", source, bloodLibrary, "-o", libraries.resolve(adapter))) }
    }
}

/** Returns the C compiler in [ndk], the directory of an NDK in the Android SDK. */
private fun androidCompiler(ndk: String): File {
    val compiler = File(ndk, "toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android$ANDROID_API-clang")
    if (compiler.isFile) return compiler
    val version = File(ndk).name
    throw GradleException(
        "Marrow needs the Android NDK $version for the Android library, but $compiler is missing. " +
            "Install the NDK with: sdkmanager \"ndk;$version\". Or set marrow.ndkVersion, in the build script or as a Gradle property, " +
            "to the version of an installed NDK.",
    )
}
