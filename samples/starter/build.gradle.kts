import dev.staticvar.marrow.bindings.BindingSpec
import dev.staticvar.marrow.bindings.BoundFunction
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Scalar.DOUBLE

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow") version "0.0.27-0.1.0"
}

marrow {
    source = layout.projectDirectory.dir("blood")
    binding = BindingSpec(
        library = "starter",
        kotlinPackage = "com.example.starter",
        objectName = "Bindings",
        functions = listOf(
            BoundFunction("starter_celsius_to_fahrenheit", "celsiusToFahrenheit", listOf(Value("celsius", DOUBLE)), DOUBLE),
        ),
    )
}

kotlin {
    jvm()
    macosArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
