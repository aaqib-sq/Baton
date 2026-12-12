plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePath = System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val keystorePassword = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keyAliasValue = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
val keyPasswordValue = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val signingReady = listOf(keystorePath, keystorePassword, keyAliasValue, keyPasswordValue).all { it != null }

// On CI the persistent signing secrets are mandatory: fail loudly instead of
// silently falling back to an ephemeral runner debug key.
if (System.getenv("CI") == "true" && !signingReady) {
    throw GradleException(
        "Missing persistent signing configuration on CI. " +
            "Set KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD " +
            "in GitHub Actions Secrets (the workflow decodes KEYSTORE_BASE64 " +
            "and passes its path as KEYSTORE_PATH)."
    )
}

android {
    namespace = "com.aaqib.baton"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aaqib.baton"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        if (signingReady) {
            create("persistent") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            if (signingReady) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (signingReady) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    testImplementation("junit:junit:4.13.2")
}
