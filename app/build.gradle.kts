plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing is optional and comes exclusively from environment variables
// injected by CI from GitHub Secrets. No key material or password ever lives in
// the repository. When the variables are absent, release builds stay unsigned
// and only the debug APK (signed with a throwaway debug key) is distributed.
// See docs/SIGNING.md.
val releaseKeystorePath = providers.environmentVariable("LECTRA_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("LECTRA_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("LECTRA_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("LECTRA_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseKeystorePath,
    releaseKeystorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

// CI passes the workflow run number so that successive builds signed with the
// same stable key can be installed as upgrades. Local builds default to 1.
val ciVersionCode = providers.environmentVariable("LECTRA_VERSION_CODE").orNull?.toIntOrNull()

android {
    namespace = "com.lectra.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.lectra.app"
        minSdk = 29
        targetSdk = 37
        versionCode = ciVersionCode ?: 1
        versionName = "1.0.0-rc.1"

        // whisper.cpp is built for 64-bit ARM phones only (the owner's phone
        // and nearly every Android 10+ phone). See docs/PHASE_5.md.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Native whisper.cpp (pinned, hash-verified source) and its JNI bridge.
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // Temporary-key debug builds get their own identity so they can be
            // installed next to the stably signed release app.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        // Version-update notices are informational; updates are done deliberately.
        informational += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
        // Lectra targets arm64 phones only (whisper.cpp is built for arm64-v8a);
        // ChromeOS/x86 support is out of scope. See docs/PHASE_5.md.
        disable += "ChromeOsAbiSupport"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    // WebView profiles: one cookie jar and storage per institution (docs/MULTI_INSTITUTION.md).
    implementation(libs.androidx.webkit)
    implementation(libs.play.services.auth)
    // Class reminders and battery-friendly background checks (docs/PHASE_V1.md).
    implementation(libs.androidx.work.runtime)

    testImplementation(libs.junit)
    // Real org.json on the JVM (android.jar only has stubs) for the simulated-Drive tests.
    testImplementation(libs.org.json)
}
