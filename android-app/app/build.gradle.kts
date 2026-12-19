import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun requireSigningProperty(name: String): String =
    keystoreProperties.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: error("Missing '$name' in ${keystorePropertiesFile.path}")

android {
    namespace = "me.rohandacoder.gyrowheel"
    compileSdk = 36

    defaultConfig {
        applicationId = "me.rohandacoder.gyrowheel"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            if (!keystorePropertiesFile.exists()) {
                error(
                    "Missing ${keystorePropertiesFile.path}. Copy " +
                        "android-app/keystore.properties.example to " +
                        "android-app/keystore.properties and fill in storeFile, " +
                        "storePassword, keyAlias, and keyPassword."
                )
            }
            storeFile = rootProject.file(requireSigningProperty("storeFile"))
            storePassword = requireSigningProperty("storePassword")
            keyAlias = requireSigningProperty("keyAlias")
            keyPassword = requireSigningProperty("keyPassword")
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
