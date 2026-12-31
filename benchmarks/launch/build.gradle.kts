plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow")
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
