package dev.staticvar.marrow

import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import dev.staticvar.marrow.bindings.ExportSettings
import dev.staticvar.marrow.bindings.TextOverload
import dev.staticvar.marrow.bindings.defaultObjectName
import java.io.File
import javax.inject.Inject
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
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
import org.jetbrains.kotlin.gradle.targets.native.internal.KotlinNativeDownloadTask
import org.jetbrains.kotlin.konan.target.KonanTarget

internal const val ANDROID_API = 28
internal const val MACOS_VERSION = "15.0"
internal const val IOS_VERSION = "17.4"

/**
 * The Blood package that this module binds.
 *
 * Marrow binds every function that the package exports. An export that Marrow cannot bind stops the build until the package
 * changes or [exclude] names the export.
 */
abstract class MarrowExtension @Inject constructor(private val objects: ObjectFactory) {
    /** The name in `package.blood`. The names of the native libraries and the default [objectName] derive from it. */
    abstract val library: Property<String>

    /** The Kotlin package of the generated object. */
    abstract val kotlinPackage: Property<String>

    /** The name of the generated object. The default is [library] in Pascal case: `image_processor` becomes `ImageProcessor`. */
    abstract val objectName: Property<String>

    /** The directory with `package.blood`. The default is `blood` in the project directory. */
    abstract val source: DirectoryProperty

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

    /**
     * The version of an NDK in the Android SDK that the Android plugin uses.
     * The default is the Gradle property `marrow.ndkVersion`, then `30.0.16248370`.
     */
    abstract val ndkVersion: Property<String>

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
     * JVM library, which Android host tests also use. Android devices and Kotlin/Native do not change.
     */
    fun jvmCritical(maxBytes: Int) {
        require(maxBytes > 0) { "jvmCritical needs a positive maxBytes, not $maxBytes" }
        require(jvmCriticalMaxBytes == null) { "jvmCritical is already set to $jvmCriticalMaxBytes bytes for this export" }
        jvmCriticalMaxBytes = maxBytes
    }
}

/**
 * Builds one Blood package for the targets of a Kotlin Multiplatform module and adds the generated bindings to it.
 *
 * The first task that needs Blood installs the version that this plugin is locked to in the Gradle user home. It downloads the
 * official archive, or copies the one at the path in the Gradle property `marrow.toolchainArchive`, relative to the settings directory.
 */
class MarrowPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        val marrow = project.extensions.create<MarrowExtension>("marrow")
        marrow.objectName.convention(marrow.library.map(::defaultObjectName))
        marrow.source.convention(project.layout.projectDirectory.dir("blood"))
        marrow.ndkVersion.convention(project.providers.gradleProperty("marrow.ndkVersion").orElse("30.0.16248370"))
        marrow.llvmBin.convention(project.layout.dir(project.providers.environmentVariable("BLOOD_LLVM_BIN").map(::File)))
        marrow.jdkHome.convention(project.layout.settingsDirectory.dir(project.providers.gradleProperty("marrow.jdkHome")))
        val tasks = MarrowTasks(project, marrow)

        val kotlin = project.extensions.getByType<KotlinMultiplatformExtension>()
        kotlin.sourceSets.named("commonMain") { this.kotlin.srcDir(tasks.generate.flatMap { it.common }) }
        kotlin.targets.configureEach { bind(project, tasks) }
        project.pluginManager.withPlugin(ANDROID_PLUGIN) { packageForAndroid(project, tasks) }
        project.pluginManager.apply(MarrowHostTestPlugin::class.java)
    }
}

private fun KotlinTarget.bind(project: Project, tasks: MarrowTasks) {
    when (platformType) {
        KotlinPlatformType.common -> return
        KotlinPlatformType.jvm -> main {
            defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.jvm })
            defaultSourceSet.resources.srcDir(tasks.jni(NativeTarget.JVM).flatMap { it.outputDirectory })
        }
        KotlinPlatformType.androidJvm -> {
            if (!project.pluginManager.hasPlugin(ANDROID_PLUGIN)) throw GradleException("Marrow needs the $ANDROID_PLUGIN plugin")
            main { defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.jni }) }
            val libraries = tasks.sharedJni.flatMap { it.libraries }
            project.configurations.named { it == runtimeElementsConfigurationName }.configureEach { shareHostLibraries(libraries) }
        }
        KotlinPlatformType.native -> bindNative(this as KotlinNativeTarget, project, tasks)
        else -> unsupported(this)
    }
}

private fun unsupported(target: KotlinTarget): Nothing = throw GradleException(
    "Marrow does not support the Kotlin target '${target.name}'. " +
        "Use jvm, macosArm64, iosArm64, iosSimulatorArm64, linuxX64, linuxArm64 or the Android library target.",
)

private fun KotlinTarget.main(configure: KotlinCompilation<*>.() -> Unit) =
    compilations.matching { it.name == KotlinCompilation.MAIN_COMPILATION_NAME }.configureEach { configure() }

private fun bindNative(target: KotlinNativeTarget, project: Project, tasks: MarrowTasks) {
    val nativeTarget = when (target.konanTarget) {
        KonanTarget.MACOS_ARM64 -> NativeTarget.MACOS
        KonanTarget.IOS_ARM64 -> NativeTarget.IOS
        KonanTarget.IOS_SIMULATOR_ARM64 -> NativeTarget.IOS_SIMULATOR
        KonanTarget.LINUX_X64 -> NativeTarget.LINUX_X64
        KonanTarget.LINUX_ARM64 -> NativeTarget.LINUX_ARM64
        else -> unsupported(target)
    }
    val blood = tasks.blood(nativeTarget).flatMap { it.outputDirectory }
    val check = tasks.check(nativeTarget)
    val c = tasks.generate.flatMap { it.c }
    if (target.konanTarget.family.isAppleFamily) {
        target.compilerOptions.freeCompilerArgs.add(
            "-Xoverride-konan-properties=minVersion.macos=$MACOS_VERSION;minVersion.ios=$IOS_VERSION",
        )
    }
    target.main {
        defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.native })
        val interop = (this as KotlinNativeCompilation).cinterops.create("marrow") {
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

private fun packageForAndroid(project: Project, tasks: MarrowTasks) {
    val android = project.extensions.getByType<KotlinMultiplatformAndroidComponentsExtension>()
    tasks.ndk.set(
        android.sdkComponents.sdkDirectory.zip(tasks.ndkVersion) { sdk, version -> sdk.dir("ndk/$version").asFile.path },
    )
    android.onVariants { variant ->
        if (variant.minSdk.apiLevel < ANDROID_API) throw GradleException("Marrow needs minSdk $ANDROID_API or later")
        checkNotNull(variant.sources.jniLibs)
            .addGeneratedSourceDirectory(tasks.jni(NativeTarget.ANDROID)) { it.outputDirectory }
        // MarrowHostTestPlugin gives these libraries to the tests.
        if (variant.hostTests.isNotEmpty()) tasks.jni(NativeTarget.JVM)
    }
}

/** Registers a task when the first target asks for it. */
private class MarrowTasks(private val project: Project, private val marrow: MarrowExtension) {
    val library: Provider<String> get() = marrow.library
    val ndkVersion: Provider<String> get() = marrow.ndkVersion

    /** Path of the NDK. It has a value only if the module has an Android target. */
    val ndk: Property<String> = project.objects.property(String::class.java)

    /** The targets that this module builds for its own use. The first one supplies the header. */
    private val ownTargets = sortedSetOf<NativeTarget>()
    private val blood = mutableMapOf<NativeTarget, TaskProvider<BuildBlood>>()
    private val checks = mutableMapOf<NativeTarget, TaskProvider<CheckBindings>>()
    private val jni = mutableMapOf<NativeTarget, TaskProvider<LinkJni>>()
    private val output = project.layout.buildDirectory.dir("marrow")

    val generate: TaskProvider<GenerateBindings> = project.tasks.register<GenerateBindings>("generateMarrowBindings") {
        readExports()
        outputDirectory.set(output.map { it.dir("generated") })
    }

    /** The macOS libraries for the host tests of other modules. An Android build of this module does not need them. */
    val sharedJni: TaskProvider<LinkJni> get() = linkJni(NativeTarget.JVM)

    fun blood(target: NativeTarget): TaskProvider<BuildBlood> {
        ownTargets.add(target)
        return buildBlood(target)
    }

    fun jni(target: NativeTarget): TaskProvider<LinkJni> {
        ownTargets.add(target)
        return linkJni(target)
    }

    /** Every task that uses the Blood library of a target depends on this task. */
    fun check(target: NativeTarget): TaskProvider<CheckBindings> = checks.getOrPut(target) {
        val bloodTask = buildBlood(target)
        project.tasks.register<CheckBindings>("checkMarrowBindings${target.taskSuffix}") {
            readExports()
            targetHeader.set(bloodTask.flatMap { it.header })
        }
    }

    private fun BindingTask.readExports() {
        library.set(marrow.library)
        kotlinPackage.set(marrow.kotlinPackage)
        objectName.set(marrow.objectName)
        settings.set(project.provider { marrow.settings })
        excluded.set(project.provider { marrow.excluded })
        header.set(project.provider { blood.getValue(ownTargets.first()) }.flatMap { it }.flatMap { it.header })
    }

    private fun buildBlood(target: NativeTarget) = blood.getOrPut(target) {
        project.tasks.register<BuildBlood>("buildBlood${target.taskSuffix}") {
            library.set(marrow.library)
            source.set(marrow.source)
            toolchainCache.set(project.gradle.gradleUserHomeDir.resolve("caches/marrow/blood"))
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
            if (target == NativeTarget.ANDROID) ndk.set(this@MarrowTasks.ndk)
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

    private fun linkJni(target: NativeTarget) = jni.getOrPut(target) {
        val bloodTask = buildBlood(target)
        val check = check(target)
        project.tasks.register<LinkJni>("linkJni${target.taskSuffix}") {
            dependsOn(check)
            library.set(marrow.library)
            kotlinPackage.set(marrow.kotlinPackage)
            this.target.set(target)
            blood.set(bloodTask.flatMap { it.outputDirectory })
            sources.set(generate.flatMap { it.c })
            if (target == NativeTarget.ANDROID) {
                ndk.set(this@MarrowTasks.ndk)
            } else {
                jdkHome.set(marrow.jdkHome)
            }
            // The Android plugin replaces this location.
            outputDirectory.set(output.map { it.dir("jni/${target.taskSuffix.lowercase()}") })
        }
    }
}
