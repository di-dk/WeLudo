plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.dipesh.weludo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dipesh.weludo"
        minSdk = 21
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    val ksFile = System.getenv("WELUDO_KEYSTORE")?.let { file(it) }
    signingConfigs {
        if (ksFile != null && ksFile.exists()) {
            create("stable") {
                storeFile = ksFile
                if (ksFile.name.endsWith(".p12")) storeType = "pkcs12"
                storePassword = System.getenv("WELUDO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("WELUDO_KEY_ALIAS")
                keyPassword = System.getenv("WELUDO_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // CI signs with a stable key (from GitHub secrets) so in-game updates install over the old version.
            signingConfig = signingConfigs.findByName("stable") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
