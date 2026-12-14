import java.util.Properties

plugins {
    id("com.android.application")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val smartSpectraApiKey: String = localProps.getProperty("smartspectra.apiKey")
    ?.takeIf { it.isNotBlank() }
    ?: providers.gradleProperty("smartspectraApiKey").orNull?.takeIf { it.isNotBlank() }
    ?: providers.environmentVariable("SMARTSPECTRA_API_KEY").orNull?.takeIf { it.isNotBlank() }
    ?: ""

fun String.asBuildConfigString(): String =
    replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.sealkeeper.calmpulse"
    compileSdk = 36
    compileSdkMinor = 1
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "com.sealkeeper.calmpulse"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            buildConfigField(
                "String",
                "SMARTSPECTRA_API_KEY",
                "\"${smartSpectraApiKey.asBuildConfigString()}\"",
            )
        }
        release {
            isMinifyEnabled = false
            buildConfigField(
                "String",
                "SMARTSPECTRA_API_KEY",
                "\"${smartSpectraApiKey.asBuildConfigString()}\"",
            )
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.camera:camera-view:1.6.0")
    implementation("androidx.camera:camera-camera2:1.6.0")
    implementation("androidx.camera:camera-lifecycle:1.6.0")

    // Official Presage SmartSpectra Android SDK (Maven Central)
    implementation("com.presagetech:smartspectra:3.5.0")

    testImplementation("junit:junit:4.13.2")
}
