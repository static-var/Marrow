plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow") version "0.0.27-0.2.1"
}

marrow {
    library = "launch"
    kotlinPackage = "dev.staticvar.marrow.launch"
}

kotlin {
    val jvmMain = jvm().compilations.getByName("main")
    tasks.register<Sync>("prepareJvm") {
        from(jvmMain.output.allOutputs, jvmMain.runtimeDependencyFiles)
        into(layout.buildDirectory.dir("runtime"))
    }
    macosArm64 {
        binaries.executable { entryPoint = "dev.staticvar.marrow.launch.main" }
    }
}
