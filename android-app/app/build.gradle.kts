import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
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
    namespace = "me.rohandacoder.phonewheel"
    compileSdk = 36

    defaultConfig {
        applicationId = "me.rohandacoder.phonewheel"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.2.0"
        buildConfigField(
            "String",
            "UPDATE_MANIFEST_URL",
            "\"https://github.com/RohanDaCoder/PhoneWheel/releases/latest/download/phonewheel_update.json\"",
        )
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
}
