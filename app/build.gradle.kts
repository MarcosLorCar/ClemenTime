plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.google.services)
    alias(libs.plugins.detekt)
    alias(libs.plugins.spotless)
}

android {
    namespace = "com.marcoslorcar.clementime"
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "com.marcoslorcar.clementime"
        minSdk = 24
        //noinspection OldTargetApi
        targetSdk = 36

        // Git-based versioning: Single Source of Truth
        val gitVersionName =
            providers
                .exec {
                    commandLine("git", "describe", "--tags", "--always", "--dirty")
                    isIgnoreExitValue = true
                }
                .standardOutput
                .asText
                .map { it.trim().removePrefix("v") }
                .getOrElse("0.1.0-dev")

        val gitCommitCount =
            providers
                .exec {
                    commandLine("git", "rev-list", "--count", "HEAD")
                    isIgnoreExitValue = true
                }
                .standardOutput
                .asText
                .map { it.trim().toIntOrNull() ?: 0 }
                .getOrElse(0)

        val passedVersionName = project.findProperty("versionName") as? String
        val passedVersionCode = (project.findProperty("versionCode") as? String)?.toIntOrNull()
        val effectiveVersionName = passedVersionName ?: gitVersionName

        // SemVer-derived versionCode for exact release/pre-release tags (e.g. 1.6.0 -> 1060099,
        // 1.6.0-alpha.2 -> 1060002, 1.6.0-beta.1 -> 1060031, 1.6.0-rc.1 -> 1060061).
        // Prevents shallow-clone, hotfix-branch, and alpha->beta->rc collisions while guaranteeing
        // internal pre-releases sort strictly below their final production release.
        // Falls back to commit-count versioning for non-tag local development builds.
        val semVerMatch = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-([a-zA-Z]+)\.?(\d+)?)?$""").matchEntire(effectiveVersionName)
        val semVerVersionCode = semVerMatch?.let { match ->
            val major = match.groupValues[1].toInt()
            val minor = match.groupValues[2].toInt()
            val patch = match.groupValues[3].toInt()
            val preTag = match.groupValues[4].lowercase()
            val preNum = match.groupValues[5].toIntOrNull() ?: 1
            val base = major * 1_000_000 + minor * 10_000 + patch * 100
            if (preTag.isEmpty()) {
                base + 99
            } else {
                val channelOffset =
                    when (preTag) {
                        "alpha" -> 0
                        "beta" -> 30
                        "rc" -> 60
                        else -> 0
                    }
                val maxNum = if (preTag == "rc") 38 else 30
                base + (channelOffset + preNum.coerceIn(1, maxNum)).coerceIn(1, 98)
            }
        }

        // Starting from 1000 for local dev builds to ensure it's higher than previous manual versions
        versionCode = passedVersionCode ?: semVerVersionCode ?: (1000 + gitCommitCount)
        versionName = effectiveVersionName

        // Dynamic Git branch detection for local builds base URL
        val gitBranch =
            providers
                .exec {
                    commandLine("git", "rev-parse", "--abbrev-ref", "HEAD")
                    isIgnoreExitValue = true
                }
                .standardOutput
                .asText
                .map { it.trim() }
                .getOrElse("master")

        val effectiveBranch = if (gitBranch.isBlank() || gitBranch == "HEAD") "master" else gitBranch
        val defaultGithubRepoBaseUrl =
            "https://raw.githubusercontent.com/MarcosLorCar/ClemenTime/$effectiveBranch/schedules/dist/"
        val fallbackGithubRepoBaseUrl =
            "https://raw.githubusercontent.com/MarcosLorCar/ClemenTime/master/schedules/dist/"

        buildConfigField("String", "DEFAULT_GITHUB_REPO_BASE_URL", "\"$defaultGithubRepoBaseUrl\"")
        buildConfigField("String", "FALLBACK_GITHUB_REPO_BASE_URL", "\"$fallbackGithubRepoBaseUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val hasKeystore = System.getenv("KEYSTORE_PASSWORD") != null
            if (hasKeystore) {
                storeFile = file(System.getenv("KEYSTORE_PATH") ?: "release.jks")
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            ndk {
                debugSymbolLevel = "FULL"
            }
            // Use release signing if env vars are present, fallback to debug signing for local testing
            signingConfig =
                if (System.getenv("KEYSTORE_PASSWORD") != null) {
                    signingConfigs.getByName("release")
                } else {
                    signingConfigs.getByName("debug")
                }
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            keepDebugSymbols.add("**/libandroidx.graphics.path.so")
            keepDebugSymbols.add("**/libdatastore_shared_counter.so")
        }
    }
    lint {
        disable.addAll(listOf("WebpUnsupported", "VectorRaster"))
        error.add("UnusedResources")
    }

    testOptions {
        unitTests.all { test ->
            test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        }
        screenshotTests.create("screenshotTest") {
            engineVersion = libs.versions.screenshotValidationApi.get()
            targetVariants.add("debug")

            dependencies {
                implementation(libs.androidx.compose.ui.tooling)
                implementation(libs.screenshot.validation.api)
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline.set(rootProject.file("config/detekt/baseline.xml"))
    parallel = true
}

spotless {
    kotlin {
        target("src/**/*.kt")
        targetExclude("**/build/**")
        ktfmt(libs.versions.ktfmt.get()).kotlinlangStyle().configure {
            it.setMaxWidth(120)
        }
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktfmt(libs.versions.ktfmt.get()).kotlinlangStyle().configure {
            it.setMaxWidth(120)
        }
    }
}

afterEvaluate {
    tasks.findByName("detektDebugScreenshotTestSourceSet")?.let { task ->
        (task as dev.detekt.gradle.Detekt).source(files("src/screenshotTest/java"))
    }
    tasks.findByName("detektBaselineDebugScreenshotTestSourceSet")?.let { task ->
        (task as dev.detekt.gradle.DetektCreateBaselineTask).source(files("src/screenshotTest/java"))
    }
}

val kotlinVersion = libs.versions.kotlin.get()

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "kotlin-metadata-jvm") {
            useVersion(kotlinVersion)
            because("Keep Hilt's annotation processor compatible with Kotlin $kotlinVersion metadata")
        }
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.runtime)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.ui.text.google.fonts)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.splashscreen)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Hilt & WorkManager
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Glance Widget
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // Retrofit & OkHttp
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Firebase Cloud Messaging
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
}
