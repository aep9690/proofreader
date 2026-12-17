plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.baselineprofile)
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
}

// Release signing. CI fills these from repository secrets; locally, set them in your shell.
// Every build signed with the same key installs over the previous one without uninstalling.
val keystorePath: String? = System.getenv("PROOFREADER_KEYSTORE")

android {
    namespace = "io.github.aep9690.proofreader"
    // Android 17 QPR2 (API 37.2): the Compose libraries need 37.1 or later to compile against.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "io.github.aep9690.proofreader"
        minSdk = 35
        targetSdk = 37
        // CI run number, so each build is newer than the last and installs as an update.
        // versionName matches the GitHub Release tag (v0.1.<run>) so Obtainium can compare them.
        val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionCode = runNumber
        versionName = "0.1.$runNumber"
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PROOFREADER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PROOFREADER_KEY_ALIAS")
                keyPassword = System.getenv("PROOFREADER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8: shrink, optimise and obfuscate. Smaller APK, faster cold start.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Android Lint: correctness, performance, security and accessibility checks.
        warningsAsErrors = true
        abortOnError = true
        checkAllWarnings = true
        checkDependencies = true
        // New library versions appear constantly; Dependabot handles those instead.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors = true
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Compose compiler reports: which composables can skip recomposition. Useful when tuning
// responsiveness. Build with -PcomposeReports to write them to app/build/compose-reports.
composeCompiler {
    if (project.hasProperty("composeReports")) {
        reportsDestination = layout.buildDirectory.dir("compose-reports")
        metricsDestination = layout.buildDirectory.dir("compose-reports")
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    parallel = true
}

baselineProfile {
    // Profiles are generated on demand on a phone (see docs/PERFORMANCE.md), then committed.
    automaticGenerationDuringBuild = false
}

dependencies {
    implementation(project(":rustcore"))
    implementation(libs.arcore)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    // Installs the baseline profile at install time, so the first cold start is already fast.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.tracing)
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)

    detektPlugins(libs.compose.rules.detekt)
}
