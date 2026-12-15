// :rustcore wraps the Rust library for Android.
//
// 1. cargo-ndk cross-compiles rust/ffi into libproofreader_ffi.so for each phone CPU (ABI),
//    and the .so files are packed into the APK under lib/<abi>/.
// 2. Cargo builds the same crate for this computer, and uniffi-bindgen reads that build to
//    generate the Kotlin API (classes, functions, error types).
// 3. JVM unit tests load the computer build through JNA, so the Kotlin ↔ Rust bindings are
//    tested on every build without a phone.
//
// Generated code lives in its own module so the app can keep warnings-as-errors.
import org.gradle.internal.os.OperatingSystem

plugins {
    alias(libs.plugins.android.library)
}

val rustDir: Directory = rootProject.layout.projectDirectory.dir("rust")
val abis = listOf("arm64-v8a", "x86_64") // Pixel phones; x86_64 for emulators.
val minSdkVersion = 35

android {
    namespace = "io.github.aep9690.proofreader.core"
    // Android 17 QPR2 (API 37.2): the Compose libraries need 37.1 or later to compile against.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }
    ndkVersion = "30.0.16248370"
    defaultConfig {
        minSdk = minSdkVersion
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += abis }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Rust inputs: changing any of these reruns the Cargo tasks; otherwise Gradle skips them.
fun Task.rustInputs() {
    inputs.files(
        rustDir.file("Cargo.toml"),
        rustDir.file("Cargo.lock"),
        rustDir.file("rust-toolchain.toml"),
    )
    inputs.dir(rustDir.dir("core/src"))
    inputs.dir(rustDir.dir("ffi/src"))
    inputs.file(rustDir.file("ffi/uniffi.toml"))
}

val hostLibName =
    when {
        OperatingSystem.current().isWindows -> "proofreader_ffi.dll"
        OperatingSystem.current().isMacOsX -> "libproofreader_ffi.dylib"
        else -> "libproofreader_ffi.so"
    }
val hostLibDir = rustDir.dir("target/release")

val cargoNdk =
    tasks.register<Exec>("cargoNdkBuild") {
        description = "Cross-compiles the Rust library for Android with cargo-ndk."
        group = "rust"
        val outDir = layout.buildDirectory.dir("rustJniLibs")
        rustInputs()
        outputs.dir(outDir)
        workingDir = rustDir.asFile
        val ndkDir = androidComponents.sdkComponents.ndkDirectory
        doFirst { environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath) }
        executable = "cargo"
        args("ndk", "--platform", "$minSdkVersion")
        abis.forEach { args("-t", it) }
        argumentProviders.add(CommandLineArgumentProvider { listOf("-o", outDir.get().asFile.absolutePath) })
        args("build", "--release", "--locked", "-p", "proofreader-ffi")
    }

val cargoHostBuild =
    tasks.register<Exec>("cargoHostBuild") {
        description = "Builds the Rust library for this computer (bindings generation and JVM tests)."
        group = "rust"
        rustInputs()
        outputs.file(hostLibDir.file(hostLibName))
        workingDir = rustDir.asFile
        commandLine("cargo", "build", "--release", "--locked", "-p", "proofreader-ffi")
    }

abstract class UniffiBindgen : Exec() {
    @get:OutputDirectory
    abstract val outDir: DirectoryProperty
}

val uniffiBindgen =
    tasks.register<UniffiBindgen>("uniffiBindgen") {
        description = "Generates the Kotlin API for the Rust library."
        group = "rust"
        dependsOn(cargoHostBuild)
        rustInputs()
        outDir.set(layout.buildDirectory.dir("generated/uniffi/kotlin"))
        workingDir = rustDir.asFile
        val lib = hostLibDir.file(hostLibName).asFile.absolutePath
        commandLine(
            "cargo",
            "run",
            "--release",
            "--locked",
            "-p",
            "uniffi-bindgen",
            "--",
            // uniffi reads rust/ffi/uniffi.toml (package name) from the crate automatically.
            "generate",
            "--library",
            lib,
            "--language",
            "kotlin",
            "--no-format",
        )
        argumentProviders.add(CommandLineArgumentProvider { listOf("--out-dir", outDir.get().asFile.absolutePath) })
    }

abstract class CopyJniLibs : DefaultTask() {
    @get:InputDirectory
    abstract val from: DirectoryProperty

    @get:OutputDirectory
    abstract val into: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = into.get().asFile
        target.deleteRecursively()
        from.get().asFile.copyRecursively(target)
    }
}

val jniLibs =
    tasks.register<CopyJniLibs>("rustJniLibs") {
        dependsOn(cargoNdk)
        from.set(layout.buildDirectory.dir("rustJniLibs"))
        into.set(layout.buildDirectory.dir("generated/rustJniLibs"))
    }

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(uniffiBindgen, UniffiBindgen::outDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(jniLibs, CopyJniLibs::into)
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoHostBuild)
    // JNA looks here for the computer build of the Rust library.
    systemProperty("jna.library.path", hostLibDir.asFile.absolutePath)
}

dependencies {
    // On Android, JNA comes as an AAR with its own native helper for each ABI.
    api("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    // In JVM unit tests, the plain JAR has the helper for this computer.
    testImplementation(libs.jna)
    testImplementation(libs.junit)
}
