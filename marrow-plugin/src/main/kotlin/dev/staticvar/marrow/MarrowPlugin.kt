package dev.staticvar.marrow

import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import dev.staticvar.marrow.bindings.BloodLibrary
import dev.staticvar.marrow.bindings.ExportSettings
import dev.staticvar.marrow.bindings.TextOverload
import dev.staticvar.marrow.bindings.defaultObjectName
import java.io.File
import javax.inject.Inject
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.create
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.newInstance
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeCompilation
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.targets.js.KotlinWasmTargetType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinWasmTargetDsl
import org.jetbrains.kotlin.gradle.targets.native.internal.KotlinNativeDownloadTask
import org.jetbrains.kotlin.konan.target.KonanTarget

internal const val ANDROID_API = 28
internal const val MACOS_VERSION = "15.0"
internal const val IOS_VERSION = "17.4"

/**
 * How Marrow binds one Blood package.
 *
 * Marrow binds every function that the package exports. An export that Marrow cannot bind stops the build until the package
 * changes or [exclude] names the export.
 */
abstract class BloodPackage @Inject constructor(private val objects: ObjectFactory) {
    /** The name of the generated object. The default is the name of the package in Pascal case: `image_processor` becomes `ImageProcessor`. */
    abstract val objectName: Property<String>

    private val functions = mutableMapOf<String, MarrowFunction>()
    internal val settings: Map<String, ExportSettings> get() = functions.mapValues { it.value.settings }
    internal val excluded = mutableSetOf<String>()

    /** Leaves out the exports with these C symbols. */
    fun exclude(vararg symbols: String) {
        excluded += symbols
    }

    /** Changes the binding of the export with this C symbol. */
    fun function(symbol: String, configure: Action<MarrowFunction>) =
        configure.execute(functions.getOrPut(symbol) { objects.newInstance<MarrowFunction>() })
}

/**
 * The Blood packages that this module binds.
 *
 * If `blood` in the project directory has no `package.blood` but directories inside it do, Marrow binds the package in each of
 * these directories. A directory must have the name of its package. [bloodPackage] changes the bindings of one of them.
 *
 * Otherwise the module has one package. [library], [source] and the settings of [BloodPackage] in this extension apply to it.
 */
abstract class MarrowExtension @Inject constructor(objects: ObjectFactory, packageNames: List<String>) : BloodPackage(objects) {
    /** The packages in the directories of `blood`, by name. Empty if the module has one package. */
    internal val packages = packageNames.associateWith { name ->
        objects.newInstance<BloodPackage>().apply { objectName.convention(defaultObjectName(name)) }
    }

    /** The name in `package.blood`. The names of the native libraries and the default [objectName] derive from it. */
    abstract val library: Property<String>

    /** The Kotlin package of the generated objects. */
    abstract val kotlinPackage: Property<String>

    /** The directory with `package.blood`. The default is `blood` in the project directory. */
    abstract val source: DirectoryProperty

    /** Changes the bindings of the package in the directory [name] of `blood`. */
    fun bloodPackage(name: String, configure: Action<BloodPackage>) = configure.execute(
        packages[name] ?: throw GradleException(
            "Marrow has no Blood package '$name' to configure. Its packages in the directories of blood: " +
                "${packages.keys.joinToString().ifEmpty { "none" }}. Such a package needs the file blood/$name/package.blood, " +
                "and blood/package.blood must not exist.",
        ),
    )

    /** Fails if the settings do not fit [packages]. The answer is final only after the build script has run. */
    internal fun checkPackages() {
        val misplaced = listOfNotNull(
            "library".takeIf { library.isPresent },
            "source".takeIf { source.isPresent },
            "objectName".takeIf { objectName.isPresent },
            "function".takeIf { settings.isNotEmpty() },
            "exclude".takeIf { excluded.isNotEmpty() },
        )
        if (misplaced.isNotEmpty()) throw GradleException(
            "Marrow binds each package in the directories of blood: ${packages.keys.joinToString()}. " +
                "But the marrow block has settings for a single package: ${misplaced.joinToString()}. Remove library and source, " +
                "and move objectName, function and exclude to bloodPackage(\"<name>\") { }.",
        )
        requireDistinct(packages.mapValues { it.value.objectName.get() }, "Set another objectName for all but one of them.")
    }

    /**
     * The version of an NDK in the Android SDK that the Android plugin uses.
     * The default is the Gradle property `marrow.ndkVersion`, then `30.0.16248370`.
     */
    abstract val ndkVersion: Property<String>

    /** The directory of that NDK. It has a value only if the module has an Android target. */
    internal abstract val ndk: Property<String>

    /**
     * The `bin` directory of an LLVM with `ld.lld`, for Linux targets.
     * The default is the `BLOOD_LLVM_BIN` environment variable, then the LLVM that Kotlin/Native downloads.
     */
    abstract val llvmBin: DirectoryProperty

    /**
     * The home directory of a JDK with JNI headers, for the macOS JVM library.
     * The default is the Gradle property `marrow.jdkHome`, relative to the settings directory, then the JDK that runs Gradle,
     * then another JDK that Gradle detects on this computer.
     */
    abstract val jdkHome: DirectoryProperty
}

/** What the Blood header cannot tell about one export. */
abstract class MarrowFunction {
    /** The default is the C symbol in lower camel case, without `<library>_` in front if it has that prefix. */
    abstract val kotlinName: Property<String>

    private var text: TextOverload? = null
    private val offsets = mutableSetOf<String>()
    private var jvmCriticalMaxBytes: Int? = null
    internal val settings get() = ExportSettings(kotlinName.orNull, text, offsets.toSet(), jvmCriticalMaxBytes)

    /**
     * Adds an overload that takes a `String` for the only slice, a `[u8]` that holds UTF-8.
     * It throws `CharacterCodingException` for a `String` that is not valid Unicode.
     */
    fun textInput() {
        text = TextOverload.INPUT
    }

    /**
     * Adds an overload from `String` to `String` for a `([u8], mut [u8]) -> u64` function. Blood writes UTF-8 to the start
     * of the output and returns its length in bytes. The output has the size of the encoded input, and a longer result
     * throws `IllegalStateException`. Text that is not valid Unicode throws `CharacterCodingException`.
     */
    fun textTransform() {
        text = TextOverload.TRANSFORM
    }

    /**
     * Adds an `Int` parameter named `<slice>Offset` after a slice that Blood only reads.
     * Blood receives the elements from there to the end of the array.
     */
    fun offset(slice: String) {
        offsets += slice
    }

    /**
     * Asks the JVM for direct access to the arrays, through `GetPrimitiveArrayCritical`. The JVM can still copy them. Select
     * this only for a function that you measured and that meets every condition below. The header does not show what a function
     * does inside, so Marrow cannot detect one that blocks or is unsafe here.
     *
     * While Blood runs, the JVM can delay garbage collection. Every thread that needs memory then waits for this call, and
     * frequent calls can delay collections again and again. So for all inputs up to [maxBytes], the function must:
     * - return after a short and limited time.
     * - run on the calling thread only and never block. It must not wait for a lock or another thread, sleep, or use files,
     *   the network or other I/O.
     * - never call the JVM, directly or through other native code.
     * - never keep a pointer to an array after it returns.
     *
     * Keep other threads away from the arrays until the call returns. They could see output that is not complete.
     *
     * [maxBytes] is the largest total size of the arrays in one call. It must be positive. Every array argument counts with
     * its whole size, also the part before an offset, and an array counts again for each argument that it is passed to. A call
     * with more bytes uses the ordinary array access. There is no default, because the time per byte depends on the function.
     *
     * The results, the exceptions and the content of the arrays are the same as without this setting. It applies to the macOS
     * JVM library, which Android host tests also use. Android devices, Kotlin/Native and the web do not change.
     */
    fun jvmCritical(maxBytes: Int) {
        require(maxBytes > 0) { "jvmCritical needs a positive maxBytes, not $maxBytes" }
        require(jvmCriticalMaxBytes == null) { "jvmCritical is already set to $jvmCriticalMaxBytes bytes for this export" }
        jvmCriticalMaxBytes = maxBytes
    }
}

/**
 * The names of the packages in the directories of [directory]. Empty if [directory] itself is a package.
 * These file checks are inputs of the configuration cache, so Gradle notices when a package comes or goes.
 */
private fun findPackages(directory: File): List<String> {
    fun File.isPackage() = resolve("package.blood").isFile
    if (directory.isPackage()) return emptyList()
    val names = directory.listFiles().orEmpty().filter { it.isPackage() }.map { BloodLibrary(it.name).library }.sorted()
    requireDistinct(names.associateWith(::defaultObjectName), "Rename all but one of them.")
    return names
}

/** Fails if two packages, the keys, have the same name for Kotlin. macOS ignores case in the names of class files and directories. */
private fun requireDistinct(kotlinNames: Map<String, String>, remedy: String) {
    val sharing = kotlinNames.entries.groupBy { it.value.lowercase() }.values.firstOrNull { it.size > 1 } ?: return
    throw GradleException(
        "The Blood packages ${sharing.joinToString(" and ") { it.key }} cannot share the Kotlin name " +
            "${sharing.map { it.value }.distinct().joinToString(" or ")}. $remedy",
    )
}

/**
 * Builds the Blood packages of a Kotlin Multiplatform module for its targets and adds the generated bindings to it.
 *
 * The first task that needs Blood installs the version that this plugin is locked to in the Gradle user home. It downloads the
 * official archive, or copies the one at the path in the Gradle property `marrow.toolchainArchive`, relative to the settings directory.
 *
 * The js and wasmJs targets also need `wasm-ld`. The environment variable `BLOOD_WASM_LD` always selects it. Without that variable,
 * Marrow uses the first executable `wasm-ld` on the PATH, but only if it reports LLD 23 or later. Otherwise the web task installs LLD
 * in the Gradle user home.
 */
class MarrowPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        val blood = project.layout.projectDirectory.dir("blood")
        val marrow = project.extensions.create<MarrowExtension>("marrow", findPackages(blood.asFile))
        marrow.ndkVersion.convention(project.providers.gradleProperty("marrow.ndkVersion").orElse("30.0.16248370"))
        marrow.llvmBin.convention(project.layout.dir(project.providers.environmentVariable("BLOOD_LLVM_BIN").map(::File)))
        marrow.jdkHome.convention(project.layout.settingsDirectory.dir(project.providers.gradleProperty("marrow.jdkHome")))

        val packages = mutableListOf<MarrowTasks>()
        if (marrow.packages.isEmpty()) {
            marrow.objectName.convention(marrow.library.map(::defaultObjectName))
            marrow.source.convention(blood)
            packages += MarrowTasks(project, marrow, packages, marrow, marrow.library, marrow.source)
        } else {
            marrow.packages.mapTo(packages) { (name, settings) ->
                val library = project.provider {
                    marrow.checkPackages()
                    name
                }
                val source = project.provider { blood.dir(name) }
                MarrowTasks(project, marrow, packages, settings, library, source, defaultObjectName(name), "marrow/$name")
            }
            project.tasks.register("generateMarrowBindings") {
                dependsOn(packages.map { it.generate })
                dependsOn(project.provider { packages.map { it.sharedCheck } })
            }
        }

        val kotlin = project.extensions.getByType<KotlinMultiplatformExtension>()
        kotlin.sourceSets.named("commonMain") { for (tasks in packages) this.kotlin.srcDir(tasks.generate.flatMap { it.common }) }
        kotlin.targets.configureEach { bind(project, packages) }
        project.pluginManager.withPlugin(ANDROID_PLUGIN) { packageForAndroid(project, marrow, packages) }
        project.pluginManager.apply(MarrowHostTestPlugin::class.java)
    }
}

private fun KotlinTarget.bind(project: Project, packages: List<MarrowTasks>) {
    when (platformType) {
        KotlinPlatformType.common -> return
        KotlinPlatformType.jvm -> main {
            for (tasks in packages) {
                defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.jvm })
                defaultSourceSet.resources.srcDir(tasks.jni(BloodTarget.JVM).flatMap { it.outputDirectory })
            }
        }
        KotlinPlatformType.androidJvm -> {
            if (!project.pluginManager.hasPlugin(ANDROID_PLUGIN)) throw GradleException("Marrow needs the $ANDROID_PLUGIN plugin")
            main { for (tasks in packages) defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.jni }) }
            val libraries = packages.map { tasks -> tasks.sharedJni.flatMap { it.libraries } }
            project.configurations.named { it == runtimeElementsConfigurationName }.configureEach { shareHostLibraries(libraries) }
        }
        KotlinPlatformType.native -> bindNative(this as KotlinNativeTarget, project, packages)
        KotlinPlatformType.js -> main { for (tasks in packages) defaultSourceSet.kotlin.srcDir(tasks.generateWeb.flatMap { it.js }) }
        KotlinPlatformType.wasm if (this as KotlinWasmTargetDsl).wasmTargetType == KotlinWasmTargetType.JS -> main {
            for (tasks in packages) defaultSourceSet.kotlin.srcDir(tasks.generateWeb.flatMap { it.wasmJs })
        }
        else -> unsupported(this)
    }
}

private fun unsupported(target: KotlinTarget): Nothing = throw GradleException(
    "Marrow does not support the Kotlin target '${target.name}'. " +
        "Use jvm, macosArm64, iosArm64, iosSimulatorArm64, linuxX64, linuxArm64, js, wasmJs or the Android library target.",
)

private fun KotlinTarget.main(configure: KotlinCompilation<*>.() -> Unit) =
    compilations.matching { it.name == KotlinCompilation.MAIN_COMPILATION_NAME }.configureEach { configure() }

private fun bindNative(target: KotlinNativeTarget, project: Project, packages: List<MarrowTasks>) {
    val nativeTarget = when (target.konanTarget) {
        KonanTarget.MACOS_ARM64 -> BloodTarget.MACOS
        KonanTarget.IOS_ARM64 -> BloodTarget.IOS
        KonanTarget.IOS_SIMULATOR_ARM64 -> BloodTarget.IOS_SIMULATOR
        KonanTarget.LINUX_X64 -> BloodTarget.LINUX_X64
        KonanTarget.LINUX_ARM64 -> BloodTarget.LINUX_ARM64
        else -> unsupported(target)
    }
    if (target.konanTarget.family.isAppleFamily) {
        target.compilerOptions.freeCompilerArgs.add(
            "-Xoverride-konan-properties=minVersion.macos=$MACOS_VERSION;minVersion.ios=$IOS_VERSION",
        )
    }
    for (tasks in packages) {
        val blood = tasks.blood(nativeTarget).flatMap { it.outputDirectory }
        val check = tasks.check(nativeTarget)
        val c = tasks.generate.flatMap { it.c }
        target.main {
            defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.native })
            val interop = (this as KotlinNativeCompilation).cinterops.create("marrow${tasks.taskSuffix}") {
                definitionFile.set(c.flatMap { directory -> tasks.library.map { directory.file("$it.def") } })
                includeDirs(c, blood)
                extraOpts("-libraryPath", blood.get().asFile.path)
            }
            project.tasks.named(interop.interopProcessingTaskName) {
                dependsOn(check)
                inputs.dir(c).withPathSensitivity(PathSensitivity.RELATIVE)
                inputs.dir(blood).withPathSensitivity(PathSensitivity.RELATIVE)
            }
        }
    }
}

private fun packageForAndroid(project: Project, marrow: MarrowExtension, packages: List<MarrowTasks>) {
    val android = project.extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>()
    marrow.ndk.set(
        android.sdkComponents.sdkDirectory.zip(marrow.ndkVersion) { sdk, version -> sdk.dir("ndk/$version").asFile.path },
    )
    android.onVariants { variant ->
        if (variant.minSdk.apiLevel < ANDROID_API) throw GradleException("Marrow needs minSdk $ANDROID_API or later")
        val jniLibs = checkNotNull(variant.sources.jniLibs)
        for (tasks in packages) {
            jniLibs.addGeneratedSourceDirectory(tasks.jni(BloodTarget.ANDROID)) { it.outputDirectory }
            // MarrowHostTestPlugin gives these libraries to the tests.
            if (variant.hostTests.isNotEmpty()) tasks.jni(BloodTarget.JVM)
        }
    }
}

private fun ProviderFactory.wasmLinkerOnPath(): Provider<String> =
    environmentVariable("PATH").map { path -> path.split(':').map { "$it/wasm-ld" }.firstOrNull { File(it).canExecute() } }

/** The tasks for one Blood package. Registers a task when the first target asks for it. */
private class MarrowTasks(
    private val project: Project,
    private val marrow: MarrowExtension,
    /** The tasks for all packages of the module, also this one. */
    private val packages: List<MarrowTasks>,
    private val settings: BloodPackage,
    val library: Provider<String>,
    private val source: Provider<Directory>,
    /** Tells the tasks of several packages apart. */
    val taskSuffix: String = "",
    buildPath: String = "marrow",
) {
    /** The targets that this module builds for its own use. The first one supplies the header. */
    private val ownTargets = sortedSetOf<BloodTarget>()
    private val blood = mutableMapOf<BloodTarget, TaskProvider<BuildBlood>>()
    private val checks = mutableMapOf<BloodTarget, TaskProvider<CheckBindings>>()
    private val jni = mutableMapOf<BloodTarget, TaskProvider<LinkJni>>()
    private val output = project.layout.buildDirectory.dir(buildPath)

    val generate: TaskProvider<GenerateBindings> = project.tasks.register<GenerateBindings>("generateMarrowBindings$taskSuffix") {
        readExports()
        outputDirectory.set(output.map { it.dir("generated") })
    }

    val generateWeb: TaskProvider<GenerateWebBindings> by lazy {
        val module = blood(BloodTarget.WEB).flatMap { it.wasm }
        val check = check(BloodTarget.WEB)
        project.tasks.register<GenerateWebBindings>("generateMarrowWebBindings$taskSuffix") {
            dependsOn(check)
            readExports()
            wasm.set(module)
            outputDirectory.set(output.map { it.dir("web") })
        }
    }

    /** The check of the target that supplies the header. */
    val sharedCheck: TaskProvider<CheckBindings> get() = checks.getValue(ownTargets.first())

    /** The macOS libraries for the host tests of other modules. An Android build of this module does not need them. */
    val sharedJni: TaskProvider<LinkJni> get() = linkJni(BloodTarget.JVM)

    fun blood(target: BloodTarget): TaskProvider<BuildBlood> {
        ownTargets.add(target)
        return buildBlood(target)
    }

    fun jni(target: BloodTarget): TaskProvider<LinkJni> {
        ownTargets.add(target)
        return linkJni(target)
    }

    /** Every task that uses the Blood library of a target depends on this task. */
    fun check(target: BloodTarget): TaskProvider<CheckBindings> = checks.getOrPut(target) {
        val bloodTasks = packages.map { it.buildBlood(target) }
        project.tasks.register<CheckBindings>("checkMarrowBindings$taskSuffix${target.taskSuffix}") {
            readExports()
            this.target.set(target)
            targetHeaders.from(bloodTasks.map { task -> task.flatMap { it.header } })
        }
    }

    private fun BindingTask.readExports() {
        library.set(this@MarrowTasks.library)
        kotlinPackage.set(marrow.kotlinPackage)
        objectName.set(this@MarrowTasks.settings.objectName)
        settings.set(project.provider { this@MarrowTasks.settings.settings })
        excluded.set(project.provider { this@MarrowTasks.settings.excluded })
        header.set(project.provider { blood.getValue(ownTargets.first()) }.flatMap { it }.flatMap { it.header })
        headerTarget.set(project.provider { ownTargets.first() })
    }

    private fun buildBlood(target: BloodTarget) = blood.getOrPut(target) {
        project.tasks.register<BuildBlood>("buildBlood$taskSuffix${target.taskSuffix}") {
            library.set(this@MarrowTasks.library)
            source.set(this@MarrowTasks.source)
            toolCache.set(project.gradle.gradleUserHomeDir.resolve("caches/marrow"))
            toolchainArchive.set(
                project.layout.settingsDirectory.file(project.providers.gradleProperty(BloodInstaller.ARCHIVE_PROPERTY)),
            )
            val gradleIsOffline = project.gradle.startParameter.isOffline
            offline.set(
                project.providers.environmentVariable("BLOOD_OFFLINE").map { gradleIsOffline || isOffline(it) }.orElse(gradleIsOffline),
            )
            bloodSettings.set(project.providers.environmentVariablesPrefixedBy("BLOOD_").map(::userSettings))
            requestedToolchain.set(project.providers.environmentVariable("BLOOD_TOOLCHAIN"))
            this.target.set(target)
            if (target == BloodTarget.ANDROID) ndk.set(marrow.ndk)
            if (target.isWeb) {
                // Like Blood, this ignores an empty variable.
                requestedWasmLinker.set(project.providers.environmentVariable("BLOOD_WASM_LD").filter(String::isNotEmpty))
                wasmLinkerOnPath.set(project.providers.wasmLinkerOnPath())
            }
            if (target.isLinux) {
                val kotlinNative = project.tasks.named<KotlinNativeDownloadTask>("downloadKotlinNativeDistribution")
                llvmBin.set(marrow.llvmBin.map { it.asFile.path })
                konanHome.set(project.provider { kotlinNative.get().konanHome.get().asFile.path })
                // The Kotlin task downloads the LLVM even if Gradle is offline.
                if (gradleIsOffline) mustRunAfter(kotlinNative) else dependsOn(kotlinNative)
            }
            outputDirectory.set(output.map { it.dir("blood/${target.triple}-${target.emit}") })
            localDependencies.set(output.map { it.file("dependencies/${target.triple}-${target.emit}.txt") })
        }
    }

    private fun linkJni(target: BloodTarget) = jni.getOrPut(target) {
        val bloodTask = buildBlood(target)
        val check = check(target)
        project.tasks.register<LinkJni>("linkJni$taskSuffix${target.taskSuffix}") {
            dependsOn(check)
            library.set(this@MarrowTasks.library)
            kotlinPackage.set(marrow.kotlinPackage)
            this.target.set(target)
            blood.set(bloodTask.flatMap { it.outputDirectory })
            sources.set(generate.flatMap { it.c })
            if (target == BloodTarget.ANDROID) {
                ndk.set(marrow.ndk)
            } else {
                jdkHome.set(marrow.jdkHome)
            }
            // The Android plugin replaces this location.
            outputDirectory.set(output.map { it.dir("jni/${target.taskSuffix.lowercase()}") })
        }
    }
}
