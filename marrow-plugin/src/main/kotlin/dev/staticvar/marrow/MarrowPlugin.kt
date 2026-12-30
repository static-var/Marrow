package dev.staticvar.marrow

import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import dev.staticvar.marrow.bindings.BindingSpec
import java.io.File
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.create
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.named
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

/** The Blood package that this module binds. */
interface MarrowExtension {
    val binding: Property<BindingSpec>

    /** The directory with `package.blood`. The package name must be the library name in [binding]. */
    val source: DirectoryProperty

    /** An NDK in the Android SDK that the Android plugin uses. */
    val ndkVersion: Property<String>

    /**
     * The `bin` directory of an LLVM with `ld.lld`, for Linux targets.
     * The default is the `BLOOD_LLVM_BIN` environment variable, then the LLVM that Kotlin/Native downloads.
     */
    val llvmBin: DirectoryProperty

    /**
     * The home directory of a JDK with JNI headers, for the macOS JVM library.
     * The default is the Gradle property `marrow.jdkHome`, relative to the settings directory, then the JDK that runs Gradle,
     * then another JDK that Gradle detects on this computer.
     */
    val jdkHome: DirectoryProperty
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
        marrow.ndkVersion.convention("30.0.16248370")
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
    val blood = tasks.blood(
        when (target.konanTarget) {
            KonanTarget.MACOS_ARM64 -> NativeTarget.MACOS
            KonanTarget.IOS_ARM64 -> NativeTarget.IOS
            KonanTarget.IOS_SIMULATOR_ARM64 -> NativeTarget.IOS_SIMULATOR
            KonanTarget.LINUX_X64 -> NativeTarget.LINUX_X64
            KonanTarget.LINUX_ARM64 -> NativeTarget.LINUX_ARM64
            else -> unsupported(target)
        },
    ).flatMap { it.outputDirectory }
    val c = tasks.generate.flatMap { it.c }
    if (target.konanTarget.family.isAppleFamily) {
        target.compilerOptions.freeCompilerArgs.add(
            "-Xoverride-konan-properties=minVersion.macos=$MACOS_VERSION;minVersion.ios=$IOS_VERSION",
        )
    }
    target.main {
        defaultSourceSet.kotlin.srcDir(tasks.generate.flatMap { it.native })
        val interop = (this as KotlinNativeCompilation).cinterops.create("marrow") {
            definitionFile.set(c.flatMap { directory -> tasks.binding.map { directory.file("${it.library}.def") } })
            includeDirs(c, blood)
            extraOpts("-libraryPath", blood.get().asFile.path)
        }
        project.tasks.named(interop.interopProcessingTaskName) {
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
    val binding: Provider<BindingSpec> get() = marrow.binding
    val ndkVersion: Provider<String> get() = marrow.ndkVersion

    /** Path of the NDK. It has a value only if the module has an Android target. */
    val ndk: Property<String> = project.objects.property(String::class.java)

    /** The targets that this module builds for its own use. The first one supplies the header. */
    private val ownTargets = sortedSetOf<NativeTarget>()
    private val blood = mutableMapOf<NativeTarget, TaskProvider<BuildBlood>>()
    private val jni = mutableMapOf<NativeTarget, TaskProvider<LinkJni>>()
    private val output = project.layout.buildDirectory.dir("marrow")

    val generate: TaskProvider<GenerateBindings> = project.tasks.register<GenerateBindings>("generateMarrowBindings") {
        binding.set(marrow.binding)
        header.set(project.provider { blood.getValue(ownTargets.first()) }.flatMap { it }.flatMap { it.header })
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

    private fun buildBlood(target: NativeTarget) = blood.getOrPut(target) {
        project.tasks.register<BuildBlood>("buildBlood${target.taskSuffix}") {
            binding.set(marrow.binding)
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
        project.tasks.register<LinkJni>("linkJni${target.taskSuffix}") {
            binding.set(marrow.binding)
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
