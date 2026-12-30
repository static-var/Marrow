# Marrow

Marrow is a Gradle plugin that lets you call [Blood](https://github.com/anomalyco/blood) code from Kotlin Multiplatform. You export functions from a Blood package. Marrow compiles the package, generates a Kotlin binding for each export, and links the native code. You write no JNI or cinterop code.

It works with Android, iOS, macOS, Linux, and the JVM on macOS. Builds need an Apple silicon Mac.

> [!WARNING]
> Blood is pre-alpha and can break compatibility in any release before 1.0. Test your bindings each time you upgrade.

## Add Marrow to your project

You need macOS 15 or later, Xcode, and a full ARM64 JDK 21. You do not need your own copy of Blood.

1. Create a `blood` directory in your Kotlin module. Add `blood/package.blood`.

   ```blood
   Package {
       name: "starter"
       ffi: Ffi { symbols: ["starter_*"] }
   }
   ```

   Then add `blood/temperature.blood`.

   ```blood
   namespace starter

   @export("starter_celsius_to_fahrenheit")
   pub fn celsius_to_fahrenheit(celsius: f64) -> f64 { celsius * 9.0 / 5.0 + 32.0 }
   ```

2. Apply the plugin in `build.gradle.kts`. Set the library name and the Kotlin package.

   ```kotlin
   plugins {
       kotlin("multiplatform") version "2.5.0"
       id("dev.staticvar.marrow") version "0.0.27-0.2.0"
   }

   marrow {
       library = "starter"
       kotlinPackage = "com.example.starter"
   }

   kotlin {
       jvm()
       macosArm64()
   }
   ```

3. Call the generated `Bindings` object from `src/commonMain/kotlin/Temperature.kt`.

   ```kotlin
   package com.example.starter

   fun celsiusToFahrenheit(celsius: Double): Double = Bindings.celsiusToFahrenheit(celsius)
   ```

`Bindings` is `internal`, so your own public functions define the API that other modules see. The `library` value must match the name in `package.blood`.

Marrow finds the exported functions each time you build. When you add, change, or remove a supported export, you do not need to edit `build.gradle.kts`. You can also [change names, use text, or exclude exports](#change-the-generated-bindings).

Gradle downloads [`dev.staticvar.marrow`](https://plugins.gradle.org/plugin/dev.staticvar.marrow) from the Gradle Plugin Portal. If your `settings.gradle.kts` has a `pluginManagement` block with its own repositories, include `gradlePluginPortal()` there. Your dependency repositories must include `mavenCentral()`. If Gradle runs out of metaspace, copy the `org.gradle.jvmargs` line from the starter's [`gradle.properties`](samples/starter/gradle.properties).

## Run the starter

The [starter](samples/starter) is the same code with one shared test. It uses a plugin that you build from this checkout. You do not need the Android SDK.

```sh
git clone https://github.com/static-var/Marrow.git
cd Marrow
./gradlew -p marrow-plugin publishAllPublicationsToBuildRepository
./gradlew -p samples/starter jvmTest macosArm64Test --continue
```

The last command runs the [test](samples/starter/src/commonTest/kotlin/TemperatureTest.kt) on the JVM and on native macOS. It ends with `BUILD SUCCESSFUL`.

To see that the tests call Blood, change `32.0` to `30.0` in [`temperature.blood`](samples/starter/blood/temperature.blood) and run the last command again. Both `jvmTest` and `macosArm64Test` fail. Undo the change and both pass again.

## Change the generated bindings

Marrow binds every function that your package exports. The Kotlin name is the exported symbol without the library name and underscore at the start, in lower camel case. For example, `starter_celsius_to_fahrenheit` becomes `celsiusToFahrenheit`. Parameters keep the names from the C header.

Most modules need only `library` and `kotlinPackage`. This example uses every binding option with the package from the [words sample](samples/words).

```kotlin
marrow {
    library = "words"
    kotlinPackage = "com.example.words"
    objectName = "WordsBindings"
    source = layout.projectDirectory.dir("native/words")

    exclude("words_each")
    function("words_count") {
        kotlinName = "countWords"
        textInput()
    }
    function("words_average") { offset("text") }
    function("words_tidy") { textTransform() }
}
```

You can then make these calls from the `com.example.words` package.

```kotlin
val count: ULong = WordsBindings.countWords("one two") // 2
val average: ULong = WordsBindings.average("one two".encodeToByteArray(), 4) // 3
val tidy: String = WordsBindings.tidy("  one   two ") // "one two"
```

| Setting | Effect |
|---|---|
| `library` | Required. The name in `package.blood`. |
| `kotlinPackage` | Required. The Kotlin package of the generated object. |
| `objectName` | The name of the generated object. The default is `Bindings`. |
| `source` | The directory that contains `package.blood`. The default is `blood`. |
| `exclude("symbol")` | Leaves out an export. You can pass more than one symbol. |
| `kotlinName` | Replaces the default function name. |
| `offset("parameter")` | Lets Kotlin pass part of an array that Blood only reads. An `Int` parameter, such as `textOffset`, follows the array. Blood receives the elements from that index to the end of the array. |
| `textInput()` | Adds an overload that takes a `String`. The function must have one array parameter, a `[u8]` that Blood only reads. |
| `textTransform()` | Adds an overload that takes and returns a `String`. The Blood function must have the form `([u8], mut [u8]) -> u64` and return the output length in bytes. |

The text overloads are extension functions. If you call one from another Kotlin package, import it by name. The function that takes arrays stays available.

`exclude` and `function` use the exact symbol from `@export`. The build stops in these cases.

- **Marrow cannot bind an export.** The error shows the declaration and the `exclude` line to add.
- **A `function` entry does not match.** The package does not export the symbol, or an option does not fit the function. Update the entry when you rename or remove an export.
- **Two exports get the same Kotlin name.** Set `kotlinName` for one of them.
- **An export differs between targets.** All targets share one Kotlin object. Export the same function for every target or exclude its symbol.

You can exclude a symbol that only some targets export. For this reason, Marrow does not report an excluded symbol that it cannot find. Check the spelling.

## Upgrade from manual bindings

Marrow 0.1.0 needed a `BindingSpec` with one `BoundFunction` for each function. Marrow 0.2.0 reads the functions from the C header that Blood writes.

1. Set the version of `dev.staticvar.marrow` to `0.0.27-0.2.0`. If you use `dev.staticvar.marrow.host-test`, set the same version there.
2. Set `library` and `kotlinPackage` in the `marrow` block to the values from your `BindingSpec`.
3. If your object name is not `Bindings`, set `objectName`. If your package is not in `blood`, keep your `source` line.
4. For each function that uses an option in this table, add a `function("symbol") { }` block.

   | In `BindingSpec` | In the `function` block |
   |---|---|
   | A Kotlin name that differs from the default | `kotlinName = "name"` |
   | `ReadSlice("rgb", UINT8, offset = true)` | `offset("rgb")` |
   | `TextOverload.INPUT` | `textInput()` |
   | `TextOverload.TRANSFORM` | `textTransform()` |

5. Delete the `binding = BindingSpec(...)` block and all imports from `dev.staticvar.marrow.bindings`.
6. Build the module. Marrow now also binds the exports that you did not list before. Add `exclude("symbol")` for each export that it cannot bind or that you do not want.

If the object, package, and function names stay the same, your Kotlin calls do not change.

## Benchmarks

The benchmark converts an RGB image to grayscale. It compares a [Kotlin loop](benchmarks/src/commonMain/kotlin/Benchmark.kt) with the same formula in [Blood](native/filter.blood), called through Marrow. These are the times for one 1920 × 1080 image.

| Runtime | Kotlin, median (range) | Blood through Marrow, median (range) | Kotlin time ÷ Blood time |
|---|---:|---:|---:|
| JVM | 0.856 ms (0.851 to 0.867) | 0.233 ms (0.229 to 0.242) | 3.67× |
| Kotlin/Native | 1.378 ms (1.338 to 1.406) | 0.099 ms (0.097 to 0.101) | 13.89× |

Each call into Blood has a fixed cost, so Kotlin is faster for very small images. Blood is faster from 1,365 pixels up in the sizes measured. These are medians in nanoseconds. A ratio below 1 means that Kotlin is faster.

| Pixels | JVM Kotlin | JVM Blood | JVM ratio | Native Kotlin | Native Blood | Native ratio |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1.06 | 198.7 | 0.005× | 2.94 | 20.1 | 0.15× |
| 21 | 9.62 | 207.3 | 0.05× | 15.8 | 19.8 | 0.80× |
| 1,365 | 549 | 346 | 1.59× | 935 | 82.8 | 11.29× |
| 21,845 | 8,775 | 3,991 | 2.20× | 14,996 | 1,065 | 14.07× |
| 349,525 | 142,853 | 38,920 | 3.67× | 230,252 | 16,687 | 13.80× |

### How the times were measured

- **Machine.** Apple M4 Pro, macOS 27.0.1 ARM64, Corretto 21.0.11, Kotlin 2.5.0, and release builds with Blood 0.0.27.
- **Marrow version.** The times were measured with Marrow 0.1.0. Marrow 0.2.0 generates the same bindings for this benchmark.
- **Runs.** There were 11 fresh runs. On the JVM, each image size had its own process in each run. A run did 10 warm-up rounds and then 12 measured rounds. Kotlin and Blood took turns to go first.
- **Numbers.** Each run reports the median of its measured rounds. The tables show the median and range of the 11 runs. Each ratio divides the two medians before rounding.
- **Timed work.** The Blood time includes the whole Marrow call, with its array checks and the JNI or cinterop bridge. Both sides reuse arrays that were allocated before the timer started.
- **Checks.** The benchmark compares every output byte of the two versions before and after the timed rounds. The script rejects the results if the medians or upper quartiles vary too much.

These numbers describe one filter on one Mac. The Kotlin side is a portable loop on one thread, without SIMD code. The benchmark does not measure phones, first calls, array allocation, or a complete app. Measure your own function before you move it to Blood.

### Run the benchmark

You need Python 3 and an Apple silicon Mac with macOS 15 or later, Xcode, and an ARM64 JDK 21 with `java` on your `PATH`. Close other apps first to keep other work on the Mac to a minimum.

```sh
scripts/check-benchmark --runs 11
```

The script prints the median, range, and ratio for each size. It saves one CSV file per run and runtime in `benchmarks/build/check/<date>-<time>/`, with times in nanoseconds.

## Compatibility

Version `0.0.27-0.2.0` is Marrow 0.2.0 for Blood 0.0.27. Each plugin version uses only one Blood release, because the generated code depends on its header and runtime. To change the Blood version, change the plugin version.

Marrow downloads the official Blood archive, checks its SHA-256 digest, and keeps it in your Gradle user home. It does not change a Blood version that you installed yourself. If your package, its workspace, or the `BLOOD_TOOLCHAIN` variable asks for a different release, the build stops.

Marrow is tested with Gradle 9.9.3, Kotlin 2.5.0, and Android Gradle Plugin 9.5.3. It supports these targets.

| Kotlin target | Runs on | Also needed to build |
|---|---|---|
| `jvm()` | macOS 15 or later, Apple silicon only | Nothing else |
| `android { }` | Android API 28 or later, `arm64-v8a` only | Android SDK and NDK 30.0.16248370 |
| `iosArm64()`, `iosSimulatorArm64()` | iOS 17.4 or later | Nothing else |
| `macosArm64()` | macOS 15 or later, Apple silicon only | Nothing else |
| `linuxX64()`, `linuxArm64()` | Linux, tested with glibc 2.36 | Nothing else |

- The JVM library does not load on Linux, Windows, or Intel Macs. The Linux targets are for Kotlin/Native programs.
- The Android target needs the `com.android.kotlin.multiplatform.library` plugin. The native code does not run on x86 emulators or 32-bit devices. Set `marrow.ndkVersion` to use another NDK.
- JavaScript, WebAssembly, Windows, and Intel Apple targets stop the build with an error.

## Supported types

| Blood | Kotlin |
|---|---|
| `i8`, `i16`, `i32`, `i64` | `Byte`, `Short`, `Int`, `Long` |
| `u8`, `u16`, `u32`, `u64` | `UByte`, `UShort`, `UInt`, `ULong` |
| `f32`, `f64`, `bool` | `Float`, `Double`, `Boolean` |
| `[T]` and `mut [T]` with a number type | The array with the same width, such as `ByteArray` for `[u8]` |
| `[u8]` with UTF-8 text | `String`, if you use `textInput()` or `textTransform()` |

Functions return one scalar or nothing. To get an array back, pass one for Blood to fill. Marrow does not support structs, callbacks, async functions, `f16`, or Boolean arrays. Each module can bind one Blood package.

## Limits to plan for

- **Traps become exceptions.** A trap is a Blood runtime error, such as a division by zero. Marrow throws `ArithmeticException` with a message like `Blood runtime trap: code 2 (division_by_zero) in marrow_divide`. Ignore the contents of output arrays after an exception.
- **Traps can leak memory.** A trap skips Blood cleanup and leaks the heap memory that the call still held. Some traps end the whole process. Check input before the call.
- **Arrays must stay separate.** Do not pass the same array as input and output. Do not use an array on another thread until the call returns.
- **Blood borrows arrays for one call.** The C header looks the same for a slice and for a raw pointer with a length. If an export has a number pointer `data_ptr` and then a `size_t` named `data_len`, Marrow binds them as one array. Blood must not keep the pointer after the call. The pointer can be null if the array is empty. Exclude an export that does not follow these rules.
- **Text results have a size limit.** `textTransform()` works only if the output is no longer than the input in UTF-8 bytes. A longer result throws `IllegalStateException`.
- **Each iOS framework needs the minimum version.** Marrow sets iOS 17.4 only in the module that applies it. If another module links the framework, [set the minimum there](marrow-plugin/src/test/resources/umbrella/build.gradle.kts) too.

## Test Android code on your Mac

Android host tests run on the Mac, so they need the macOS version of your Blood library. A module that applies `dev.staticvar.marrow` already has it. If an Android module depends on that module but has no Blood package of its own, add [`dev.staticvar.marrow.host-test`](https://plugins.gradle.org/plugin/dev.staticvar.marrow.host-test) to its `plugins` block.

```kotlin
id("dev.staticvar.marrow.host-test") version "0.0.27-0.2.0"
```

Use the same version for both Marrow plugins.

This works for project dependencies in the same Gradle build. A published AAR does not contain the macOS library. See the [host test module](marrow-plugin/src/test/resources/android/client/build.gradle.kts) that Marrow's own tests use.

## More examples

- [Words](samples/words) passes Kotlin strings to Blood and builds for every target in the table.
- [Grayscale filter](native/filter.blood) reads and writes byte arrays. Its [Kotlin API](src/commonMain/kotlin/Marrow.kt) checks the array sizes before each call.

## License

Marrow has the [MIT license](LICENSE). The Blood code in the words example has [its own license](marrow-plugin/src/test/resources/words/LICENSE).
