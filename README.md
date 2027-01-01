# Marrow

Marrow is a Gradle plugin that lets you call [Blood](https://github.com/anomalyco/blood) code from Kotlin Multiplatform. You export functions from a Blood package. Marrow compiles the package, generates a Kotlin binding for each export, and links the native code. You write no JNI, cinterop, or JavaScript code.

It works with Android, iOS, macOS, Linux, and the JVM on macOS. It also works with Kotlin/JS and Kotlin/Wasm, in browsers and in Node.js. Builds need an Apple silicon Mac. The [Marrow docs](https://marrow.staticvar.dev/docs/) have a [quick start](https://marrow.staticvar.dev/docs/#quickstart) and help with [build problems](https://marrow.staticvar.dev/docs/#troubleshooting).

> [!WARNING]
> Marrow `0.0.28-0.4.0` is a developer preview. Blood is pre-alpha and can break compatibility in any release before 1.0. Test your bindings each time you upgrade.

## Add Marrow to your project

You need macOS 15 or later, Xcode, and a full ARM64 JDK 21. You do not need your own copy of Blood.

This quick start uses the code from the [starter](samples/starter). These are the files that you write.

```text
your-module/
├── build.gradle.kts
├── blood/
│   ├── package.blood
│   └── temperature.blood
└── src/commonMain/kotlin/
    └── Temperature.kt
```

1. Describe the Blood package in `blood/package.blood`.

   ```blood
   Package {
       name: "starter"
       ffi: Ffi { symbols: ["starter_*"] }
   }
   ```

2. Export a function from `blood/temperature.blood`.

   ```blood
   namespace starter

   @export("starter_celsius_to_fahrenheit")
   pub fn celsius_to_fahrenheit(celsius: f64) -> f64 { celsius * 9.0 / 5.0 + 32.0 }
   ```

3. Apply the plugin in `build.gradle.kts`.

   ```kotlin
   plugins {
       kotlin("multiplatform") version "2.5.0"
       id("dev.staticvar.marrow") version "0.0.28-0.4.0"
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

4. Call the generated `Starter` object from `src/commonMain/kotlin/Temperature.kt`.

   ```kotlin
   package com.example.starter

   fun celsiusToFahrenheit(celsius: Double): Double = Starter.celsiusToFahrenheit(celsius)
   ```

Marrow finds the exported functions each time you build. When you add, change, or remove a supported export, you do not need to edit `build.gradle.kts`.

Gradle downloads [`dev.staticvar.marrow`](https://plugins.gradle.org/plugin/dev.staticvar.marrow) from the Gradle Plugin Portal. If your `settings.gradle.kts` has a `pluginManagement` block with its own repositories, include `gradlePluginPortal()` there. Your dependency repositories must include `mavenCentral()`. If Gradle runs out of metaspace, copy the `org.gradle.jvmargs` line from the starter's [`gradle.properties`](samples/starter/gradle.properties).

### How the names fit together

| In the quick start | What it does |
|---|---|
| `blood/package.blood` | Describes the Blood package. The file must have this name. |
| `blood/temperature.blood` | Contains Blood code. You choose the file name, and it does not affect the Kotlin name. |
| `name: "starter"` and `library = "starter"` | Name the Blood package. The two values must match. |
| `Starter` | The generated object. Its name is the `library` name in PascalCase, unless you set `objectName`. |
| `symbols: ["starter_*"]` | Lists the C symbols that the package can use. The `*` covers every symbol that starts with `starter_`. |
| `namespace starter` | Groups names inside Blood code. It does not set the Kotlin package. |
| `@export("starter_celsius_to_fahrenheit")` | Exports the function under this symbol. Marrow binds only exported functions. |
| `kotlinPackage` | Sets the Kotlin package of `Starter`. It does not need to match the library name. |
| `Starter.celsiusToFahrenheit` | The generated function. Marrow removes `starter_` from the start of the symbol and uses lower camel case. |
| `celsiusToFahrenheit` in `Temperature.kt` | Your public function. `Starter` is `internal`, so other modules call this function instead. |

A Blood package can have many `.blood` files and many exports, and they all become functions of the same object. One module can also bind [multiple Blood packages](https://marrow.staticvar.dev/docs/#multiple-packages), each with its own object.

### Export with or without the library name

The library name at the start of a symbol is optional. With `library = "image_processor"`, the generated object is `ImageProcessor`. Each of these exports gives the same Kotlin call.

| Export | `symbols` in `package.blood` | Kotlin call |
|---|---|---|
| `@export("image_processor_apply_blur")` | `["image_processor_*"]` | `ImageProcessor.applyBlur` |
| `@export("apply_blur")` | `["apply_blur"]` | `ImageProcessor.applyBlur` |

Marrow removes the exact text `image_processor_` once from the start of the symbol. If the symbol does not start with that text, Marrow converts the full symbol.

The `symbols` list must allow the symbol that you use. In the starter, `starter_*` alone does not allow `apply_blur`. If you export both symbols, list both and set `kotlinName` for one of them. If an app combines several Blood packages, start each symbol with its package name, because two packages cannot export the same symbol.

The docs explain [each file](https://marrow.staticvar.dev/docs/#files) and [the naming rules](https://marrow.staticvar.dev/docs/#naming) in more detail.

## Run the starter

The [starter](samples/starter) is the quick start code with one shared test. You do not need the Android SDK.

```sh
git clone https://github.com/static-var/Marrow.git
cd Marrow
./gradlew -p samples/starter jvmTest macosArm64Test --continue
```

The last command runs the [test](samples/starter/src/commonTest/kotlin/TemperatureTest.kt) on the JVM and on native macOS. It ends with `BUILD SUCCESSFUL`.

To see that the tests call Blood, change `32.0` to `30.0` in [`temperature.blood`](samples/starter/blood/temperature.blood) and run the last command again. Both `jvmTest` and `macosArm64Test` fail. Undo the change and both pass again.

To run the same test in a browser and in Node.js, [add the web targets](#add-web-targets).

To run the starter with a plugin that you build from this checkout, publish the plugin to a local directory. Then pass the absolute path of that directory as `marrow.repository`.

```sh
./gradlew -p marrow-plugin publishAllPublicationsToBuildRepository
./gradlew -p samples/starter jvmTest macosArm64Test --continue "-Pmarrow.repository=$PWD/marrow-plugin/build/repository"
```

## Change the generated bindings

A module with `package.blood` directly in `blood` usually needs only `library` and `kotlinPackage`. Use the other settings to rename or exclude an export, pass text, or pass part of an array. This example uses the package from the [words sample](samples/words).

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

With this block, you can make these calls from the `com.example.words` package. Without the `objectName` line, the object is `Words`.

```kotlin
val count: ULong = WordsBindings.countWords("one two") // 2
val average: ULong = WordsBindings.average("one two".encodeToByteArray(), 4) // 3
val tidy: String = WordsBindings.tidy("  one   two ") // "one two"
```

| Setting | Effect |
|---|---|
| `library` | The name in `package.blood`. Required if `package.blood` is directly in `blood` or in a custom `source` directory. Leave it out if [each package has its own folder in `blood`](https://marrow.staticvar.dev/docs/#multiple-packages), even if there is only one. Start with a lowercase letter and use only lowercase letters, digits, and underscores. Use a different name for each Blood package in one app. |
| `kotlinPackage` | Required. The Kotlin package of the generated object. Multiple Blood packages share it. |
| `objectName` | The name of the generated object. The default is the `library` name in PascalCase, so `image_processor` becomes `ImageProcessor`. |
| `source` | The directory that contains `package.blood`. The default is `blood`. Leave it out if each package has its own folder in `blood`. |
| `bloodPackage("name") { }` | Contains `objectName`, `function`, and `exclude` for a package that [has its own folder in `blood`](https://marrow.staticvar.dev/docs/#multiple-packages). |
| `exclude("symbol")` | Leaves out an export. You can pass more than one symbol. |
| `kotlinName` | Replaces the default function name, which is the symbol in lower camel case without the library name in front. |
| `offset("parameter")` | Lets Kotlin pass part of an array that Blood only reads. An `Int` parameter, such as `textOffset`, follows the array. Blood receives the elements from that index to the end of the array. |
| `textInput()` | Adds an overload that takes a `String`. The function must have one array parameter, a `[u8]` that Blood only reads. |
| `textTransform()` | Adds an overload that takes and returns a `String`. The Blood function must have the form `([u8], mut [u8]) -> u64` and return the output length in bytes. |

Parameters keep the names from the C header. Blood adds an underscore to a C keyword there, so `register` becomes `register_`.

The docs have [an example of an offset](https://marrow.staticvar.dev/docs/#offsets).

The text overloads are extension functions. If you call one from another Kotlin package, import it by name. The function that takes arrays stays available.

`exclude` and `function` use the exact symbol from `@export`. The build stops in these cases.

- **Marrow cannot bind an export.** The error shows the declaration and the `exclude` line to add.
- **A `function` entry does not match.** The package does not export the symbol, or an option does not fit the function. Update the entry when you rename or remove an export.
- **Two exports get the same Kotlin name.** For example, `image_processor_apply_blur` and `apply_blur` both become `applyBlur`. Set `kotlinName` for one of them.
- **The Kotlin name is a Kotlin keyword.** Set `kotlinName`. For example, `starter_when` cannot become `when`.
- **An export differs between targets.** All targets share one Kotlin object. Export the same function for every target or exclude its symbol.

You can exclude a symbol that only some targets export. For this reason, Marrow does not report an excluded symbol that it cannot find. Check the spelling.

## Add web targets

Marrow supports the `js` and `wasmJs` targets, in browsers and in Node.js. To add both to the [starter](samples/starter), replace the `kotlin` block in its `build.gradle.kts`. The Blood files, `Temperature.kt`, and the test do not change.

```kotlin
kotlin {
    jvm()
    macosArm64()
    js {
        browser()
        nodejs()
    }
    wasmJs {
        browser()
        nodejs()
    }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
```

To build for the web, Blood needs a Clang that can compile for `wasm32`. The Clang in Xcode 16.4 cannot. If your build stops because Clang cannot target `wasm32-unknown-unknown`, keep Xcode and also install LLVM 23 with [Homebrew](https://brew.sh).

```sh
brew install llvm@23
```

Blood looks for this Clang in `/opt/homebrew/opt/llvm@23`, the default Homebrew location on Apple silicon. You do not need to set a path. You also do not need to install LLD yourself, because Marrow selects the linker.

Run the test in Node.js. You do not need to install Node.js, because Gradle downloads it.

```sh
./gradlew -p samples/starter jsNodeTest wasmJsNodeTest --continue
```

Install Chrome, and run the same test in a browser.

```sh
./gradlew -p samples/starter jsBrowserTest wasmJsBrowserTest --continue
```

Gradle also creates `kotlin-js-store/yarn.lock`. Commit this file with your project.

To build for the web, Blood also needs a program named `wasm-ld`. You do not need to install it. Marrow selects it in this order.

1. If you set the environment variable `BLOOD_WASM_LD` to the full path of a `wasm-ld`, Marrow uses that file and does not check its version.
2. Otherwise, Marrow checks only the first executable `wasm-ld` on your `PATH`. It uses that one if it is from LLD 23 or later.
3. Otherwise, Marrow uses LLD 23.1.8 from your Gradle user home. If it is not there, Marrow downloads it.

The download is a pinned archive of the official Rust compiler. Marrow checks its SHA-256 digest and unpacks only the linker files, so you do not need to set up Rust. An offline build stops if it needs this linker and the Gradle user home does not have it. Build for the web once online first, or use one of the other two options.

You call the same generated object, with the same [supported types](#supported-types). These points are different on the web.

- **Your app contains the Blood module.** Marrow puts the WebAssembly module into the generated Kotlin code, so you do not host or load a separate file for it. Calls return their result directly. The first call also compiles the module, and its thread waits for that.
- **Each call copies its arrays.** Marrow copies every array to Blood before the call, and copies the `mut` arrays back after it.
- **A trap resets the Blood package.** It throws the same exception as on the other targets, and the next call works. But that call starts with new memory, so data that your Blood code kept between calls is gone.
- **The bits of a `NaN` can change.** The value is still `NaN`. Check it with `isNaN()`, not with `toRawBits()`.
- **Blood code has no access to the system.** It cannot call a C library or a JavaScript function, open a file, read the clock, or get random numbers. Do this in Kotlin, and pass the values to Blood.
- **Marrow does not support `wasmWasi`.** The build stops if your module has this target.

The docs explain these points and [what a browser needs](https://marrow.staticvar.dev/docs/#web-browsers) in more detail. If your page has a Content Security Policy that blocks WebAssembly, add `'wasm-unsafe-eval'` to its `script-src` list.

Marrow does not use [blood-web](https://github.com/anomalyco/blood-web), a framework for web pages in Blood, and your app does not need it. Only the demos on the [Marrow website](https://marrow.staticvar.dev/) use blood-web.

## Set up an Android app

1. Install the NDK that Marrow uses.

   ```sh
   sdkmanager "ndk;30.0.16248370"
   ```

   To use another NDK, install it and set its version in the module that applies Marrow.

   ```kotlin
   marrow {
       ndkVersion = "30.0.16248370"
   }
   ```

   To set the version for all modules, add `marrow.ndkVersion=30.0.16248370` to the `gradle.properties` file of the root project. The value in the `marrow` block has priority. Marrow does not read `ndkVersion` from an `android` block.

2. In the app module, keep only the ARM64 native code.

   ```kotlin
   android {
       defaultConfig {
           ndk { abiFilters += "arm64-v8a" }
       }
   }
   ```

   Marrow builds only `arm64-v8a` code. If another dependency adds code for a different ABI, the app can install on a device that cannot load your Blood library. The filter prevents this.

## Link another C library

Your Blood code can call a C library that the system does not link by default, such as zlib. The setup depends on the target.

- **iOS, macOS, and Linux.** Blood builds a static library, which cannot store linker options. Do not name the C library in `package.blood` for these targets, or Blood stops the build. Add `linkerOpts` in each module that links an executable, a test, or a framework.

  ```kotlin
  kotlin {
      iosArm64 {
          binaries.all { linkerOpts("-lz") }
      }
  }
  ```

- **JVM and Android.** Blood links a shared library, so name the C library in the `ffi` value of `package.blood`. Use `macos: Link { libs: ["z"] }` for the JVM. Use `common: Link { libs: ["z"] }` for Android.

- **Web.** A web build cannot use a C library. It also stops if `package.blood` names one under `common`, so one Blood package cannot link a C library for Android and also have a web target.

The `macos` value also applies to `macosArm64()`, and the `common` value applies to every target. For this reason, one Blood package cannot link an extra C library for both `jvm()` and `macosArm64()`. It also cannot link one for both Android and a Kotlin/Native target.

## Upgrade from Marrow 0.2

Marrow 0.3.0 changes the default name of the generated object. In 0.2, the default was `Bindings`. It is now the `library` name in PascalCase, so `library = "starter"` gives `Starter`. The function names do not change.

If you already set `objectName`, change only the version. Otherwise, calls to `Bindings` stop compiling after the upgrade. Choose one of these fixes.

- **Update the callers.** Replace `Bindings` with the new object name in your Kotlin code and imports.
- **Keep the old name.** Set `objectName` in the `marrow` block. Also do this if the same Kotlin package already has a class or object with the new name.

  ```kotlin
  marrow {
      objectName = "Bindings"
  }
  ```

## Upgrade from manual bindings

Marrow 0.1.0 needed a `BindingSpec` with one `BoundFunction` for each function. Since version 0.2.0, Marrow reads the functions from the C header that Blood writes. If you already use 0.2, follow [the steps for that version](#upgrade-from-marrow-02).

1. Set the version of `dev.staticvar.marrow` to `0.0.28-0.4.0`. If you use `dev.staticvar.marrow.host-test`, set the same version there.
2. Set `library` and `kotlinPackage` in the `marrow` block to the values from your `BindingSpec`.
3. Set `objectName` to the object name from your `BindingSpec`. You can leave it out if that name is the `library` name in PascalCase. If your package is not in `blood`, keep your `source` line.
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

The benchmark converts an RGB image to grayscale. It compares a [plain Kotlin loop](benchmarks/src/commonMain/kotlin/Benchmark.kt), which handles one pixel per step, with the same formula in [Blood](native/filter.blood), called through Marrow. Each ratio compares Blood with that loop only. It does not compare Blood 0.0.28 with an earlier version. These are the times for one 1920 × 1080 image.

| Runtime | Plain Kotlin loop, median (range) | Blood through Marrow, median (range) | Kotlin time ÷ Blood time |
|---|---:|---:|---:|
| JVM | 0.865 ms (0.856 to 0.878) | 0.235 ms (0.228 to 0.242) | 3.68× |
| Kotlin/Native | 1.389 ms (1.360 to 1.405) | 0.100 ms (0.098 to 0.102) | 13.94× |

Each call into Blood has a fixed cost, so the Kotlin loop is faster for very small images. Blood is faster from 1,365 pixels up in the sizes measured. These are medians in nanoseconds. A ratio below 1 means that the Kotlin loop is faster.

| Pixels | JVM Kotlin | JVM Blood | JVM ratio | Native Kotlin | Native Blood | Native ratio |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1.06 | 201.7 | 0.005× | 2.96 | 20.3 | 0.15× |
| 21 | 9.64 | 209.4 | 0.05× | 15.9 | 19.7 | 0.81× |
| 1,365 | 555 | 350 | 1.58× | 937 | 82.7 | 11.33× |
| 21,845 | 8,854 | 4,182 | 2.12× | 15,035 | 1,075 | 13.98× |
| 349,525 | 143,901 | 38,842 | 3.70× | 231,205 | 16,672 | 13.87× |

A different Kotlin loop can be much faster. In a separate Kotlin/Native test at 1920 × 1080, a Kotlin loop unrolled by hand to 16 pixels per step took 0.130 ms. Blood took 0.097 ms, so the ratio was 1.34×. These are also medians of 11 runs with Blood 0.0.28. That test used a different benchmark program, which is not in this repository, and it did not cover the JVM. Its times are not in the tables or the raw data.

### How the times were measured

- **Machine.** Apple M4 Pro, macOS 27.0.1 ARM64, Corretto 21.0.11, Kotlin 2.5.0, and release builds with Blood 0.0.28.
- **Marrow version.** The times were measured with a build of Marrow 0.2.1 from this repository.
- **Runs.** There were 11 fresh runs. On the JVM, each image size had its own process in each run. A run did 10 warm-up rounds and then 12 measured rounds. Kotlin and Blood took turns to go first. A build with Blood 0.0.27 took turns with these runs as a check for slowdowns. The check passed its 10% limit. The 0.0.27 times are not in the tables or the raw data.
- **Numbers.** Each run reports the median of its measured rounds. The tables show the median and range of the 11 runs. Each ratio divides the two medians before rounding. The [raw data (CSV)](site/benchmark-runs.csv) has the times from each run in nanoseconds.
- **Timed work.** The Blood time includes the whole Marrow call, with its array checks and the JNI or cinterop bridge. Both sides reuse arrays that were allocated before the timer started.
- **Checks.** The benchmark compares every output byte of the two versions before and after the timed rounds. The script rejects the results if the medians or upper quartiles vary too much.

These numbers describe one filter on one Mac. The Kotlin side is a portable loop on one thread, without manual unrolling or SIMD code. The benchmark does not measure phones, the web targets, first calls, array allocation, or a complete app. Measure your own function before you move it to Blood.

### Run the benchmark

You need Python 3 and an Apple silicon Mac with macOS 15 or later, Xcode, and an ARM64 JDK 21 with `java` on your `PATH`. Close other apps first to keep other work on the Mac to a minimum.

```sh
scripts/check-benchmark --runs 11
```

The script prints the median, range, and ratio for each size. It saves one CSV file per run and runtime in `benchmarks/build/check/<date>-<time>/`, with times in nanoseconds.

## Compatibility

Version `0.0.28-0.4.0` is the developer preview of Marrow 0.4.0 for Blood 0.0.28. It adds the web targets. To upgrade from 0.3, change only the version. Each plugin version uses only one Blood release, because the generated code depends on its header and runtime. To change the Blood version, change the plugin version.

Marrow downloads the official Blood archive, checks its SHA-256 digest, and keeps it in your Gradle user home. It does the same with the linker for the web targets when it [needs to download one](#add-web-targets). Marrow does not change a Blood version that you installed yourself. If your package, its workspace, or the `BLOOD_TOOLCHAIN` variable asks for a different release, the build stops.

Marrow is tested with Gradle 9.9.3, Kotlin 2.5.0, and Android Gradle Plugin 9.5.3. Every build needs an Apple silicon Mac and an ARM64 JDK, also for Android, Linux, and web targets. Marrow supports these nine targets.

| Kotlin target | Runs on | Also needed to build |
|---|---|---|
| `jvm()` | macOS 15 or later, Apple silicon only | Nothing else |
| `android { }` | Android API 28 or later, `arm64-v8a` only | Android SDK and NDK 30.0.16248370 |
| `iosArm64()` | iOS 17.4 or later | Nothing else |
| `iosSimulatorArm64()` | iOS 17.4 or later, in a simulator on Apple silicon | Nothing else |
| `macosArm64()` | macOS 15 or later, Apple silicon only | Nothing else |
| `linuxX64()`, `linuxArm64()` | Linux, tested with glibc 2.36 | Nothing else |
| `js { }` | Node.js and browsers, tested in Chrome, Firefox, and a macOS `WKWebView` | [Clang with `wasm32` support](#add-web-targets), and `wasm-ld`, which Marrow downloads if needed |
| `wasmJs { }` | Node.js and [browsers that support Kotlin/Wasm](https://kotlinlang.org/docs/wasm-faq.html#which-browsers-support-kotlin-wasm), tested in Chrome, Firefox, and a macOS `WKWebView` | [Clang with `wasm32` support](#add-web-targets), and `wasm-ld`, which Marrow downloads if needed |

- The JVM library does not load on Linux, Windows, or Intel Macs. The Linux targets are for Kotlin/Native programs.
- The Android target needs the `com.android.kotlin.multiplatform.library` plugin. The native code does not run on x86 emulators or 32-bit devices. See [how to set up an Android app](#set-up-an-android-app).
- The web targets have [their own limits](#add-web-targets).
- Both web targets are tested in Node.js and Chrome on every change. Marrow 0.4.0 was also tested in Firefox and in a macOS `WKWebView`, which uses WebKit, but not in Safari itself.
- All other targets, such as `wasmWasi`, Windows, and Intel Apple targets, stop the build with an error.

## Supported types

Every target supports the same types.

| Blood | Kotlin |
|---|---|
| `i8`, `i16`, `i32`, `i64` | `Byte`, `Short`, `Int`, `Long` |
| `u8`, `u16`, `u32`, `u64` | `UByte`, `UShort`, `UInt`, `ULong` |
| `f32`, `f64`, `bool` | `Float`, `Double`, `Boolean` |
| `[T]` and `mut [T]` with a number type | The array with the same width, such as `ByteArray` for `[u8]` |
| `[u8]` with UTF-8 text | `String`, if you use `textInput()` or `textTransform()` |

Functions return one scalar or nothing. To get an array back, pass one for Blood to fill. Marrow does not support structs, callbacks, async functions, `f16`, or Boolean arrays.

## Limits to plan for

- **Traps become exceptions.** A trap is a Blood runtime error, such as a division by zero. Marrow throws `ArithmeticException` with a message like `Blood runtime trap: code 2 (division_by_zero) in marrow_divide`. Ignore the contents of output arrays after an exception.
- **Traps can leak memory.** A trap skips Blood cleanup and leaks the heap memory that the call still held. Some traps end the whole process. On the web, [the next call starts with new memory](#add-web-targets) instead. Check input before the call.
- **Arrays must stay separate.** If you pass the same array as input and output, Marrow throws `IllegalArgumentException`. Do not use an array on another thread until the call returns.
- **Offsets must be in the array.** An offset can be from 0 to the array size. Any other offset throws `IllegalArgumentException`.
- **Blood borrows arrays for one call.** The C header looks the same for a slice and for a raw pointer with a length. If an export has a number pointer `data_ptr` and then a `size_t` named `data_len`, Marrow binds them as one array. Blood must not keep the pointer after the call. The pointer can be null if the array is empty. Exclude an export that does not follow these rules.
- **Text must be valid Unicode.** The text overloads throw `CharacterCodingException` for a `String` with an unpaired surrogate. `textTransform()` also throws it if Blood returns invalid UTF-8.
- **Text results have a size limit.** `textTransform()` works only if the output is no longer than the input in UTF-8 bytes. A longer result throws `IllegalStateException`.
- **Each Apple binary needs the minimum version.** Marrow sets iOS 17.4 and macOS 15.0 only in the module that applies it. If another module links the framework or executable, set the minimum there too. Use `minVersion.ios=17.4` [for iOS](marrow-plugin/src/test/resources/umbrella/build.gradle.kts) and `minVersion.macos=15.0` for macOS. Set the deployment target of your Xcode app to the same version or later.

## Test Android code on your Mac

Android host tests run on the Mac, so they need the macOS version of your Blood library. A module that applies `dev.staticvar.marrow` already has it. If an Android module depends on that module but has no Blood package of its own, add [`dev.staticvar.marrow.host-test`](https://plugins.gradle.org/plugin/dev.staticvar.marrow.host-test) to its `plugins` block.

```kotlin
id("dev.staticvar.marrow.host-test") version "0.0.28-0.4.0"
```

Use the same version for both Marrow plugins.

This works for project dependencies in the same Gradle build. A published AAR does not contain the macOS library. See the [host test module](marrow-plugin/src/test/resources/android/client/build.gradle.kts) that Marrow's own tests use.

## More examples

- [Audio](samples/audio) uses three Blood packages in one module. It decodes PCM data and changes its volume. It does not record or play sound.
- [Words](samples/words) passes Kotlin strings to Blood and builds for every target in the table except the web targets.
- [Web](samples/web) runs the words sample and the type tests of Marrow in Node.js and Chrome.
- [Grayscale filter](native/filter.blood) reads and writes byte arrays. Its [Kotlin API](src/commonMain/kotlin/Marrow.kt) checks the array sizes before each call. That API is an object named `Marrow`, so [the build](build.gradle.kts) sets `objectName = "Bindings"` to give the generated object a different name.

## License

Marrow has the [MIT license](LICENSE). The Blood code in the words example has [its own license](marrow-plugin/src/test/resources/words/LICENSE).
