plugins { kotlin("multiplatform") }

kotlin {
    val jvmMain = jvm().compilations.getByName("main")
    tasks.register<Sync>("prepareJvmBenchmark") {
        dependsOn(":bloodJvm", jvmMain.compileTaskProvider)
        from(jvmMain.output.classesDirs, jvmMain.runtimeDependencyFiles)
        into(layout.buildDirectory.dir("runtime"))
    }
    macosArm64 {
        compilerOptions {
            freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.macos=15.0")
        }
        binaries.executable { entryPoint = "dev.staticvar.marrow.bench.main" }
    }
    sourceSets.commonMain.dependencies { implementation(project(":")) }
}
