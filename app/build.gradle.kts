plugins {
    // AGP 9 has Kotlin support built in; no separate Kotlin plugin.
    id("com.android.application")
}

// CI passes these. Local builds get a version that never looks newer than a release.
val versionNameProp = (findProperty("flipcamVersionName") as String?) ?: "0.0.0"
val versionCodeProp = (findProperty("flipcamVersionCode") as String?)?.toInt() ?: 1

// "owner/repo" whose GitHub Releases the updater reads. Set automatically in GitHub Actions.
val updateRepo = (findProperty("flipcamRepo") as String?) ?: System.getenv("GITHUB_REPOSITORY") ?: ""

val keystorePath: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "app.flipcam"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.flipcam"
        minSdk = 30
        targetSdk = 37
        versionCode = versionCodeProp
        versionName = versionNameProp
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("ci") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "UPDATE_CHANNEL", "\"debug\"")
            signingConfigs.findByName("ci")?.let { signingConfig = it }
        }
        release {
            buildConfigField("String", "UPDATE_CHANNEL", "\"stable\"")
            signingConfig = signingConfigs.findByName("ci")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Android ships org.json; unit tests run on the JVM and need their own copy.
    testImplementation("org.json:json:20250517")
}
