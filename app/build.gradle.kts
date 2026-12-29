import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The Android version the APK declares it was built for. Override with -PtargetApi=NN
// (see build-all.ps1 / build-all.sh). The app itself runs on Android 10 and newer either way.
val targetApi = (project.findProperty("targetApi") as String?)?.toInt() ?: 36

// The app version. Override with -PappVersion=1.2 (or 1.2.3). The internal version code that
// Android uses to tell newer from older is derived from it: 1.2.3 becomes 10203.
val appVersion = (project.findProperty("appVersion") as String?) ?: "1.1"
val appVersionCode = appVersion.split(".").map { it.toIntOrNull() ?: 0 }.let { p ->
    p.getOrElse(0) { 0 } * 10000 + p.getOrElse(1) { 0 } * 100 + p.getOrElse(2) { 0 }
}

// Release signing. Point -PsigningProps at a properties file with storeFile, storePassword,
// keyAlias and keyPassword (storeFile is relative to that file). By default a file kept
// outside the repository is used if it exists; without one, release builds are left unsigned
// unless a key is injected on the command line, as build-all does with the debug key.
val signingPropsFile = (project.findProperty("signingProps") as String?)?.let { file(it) }
    ?: rootProject.file("../keys/voltrace-release.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.isFile) signingPropsFile.inputStream().use { load(it) }
}

android {
    namespace = "com.voltrace.app"

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = signingPropsFile.parentFile.resolve(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }
    compileSdk = 36

    defaultConfig {
        applicationId = "com.voltrace.app"
        minSdk = 29
        targetSdk = targetApi
        versionCode = appVersionCode
        versionName = appVersion
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.biometric:biometric:1.1.0")
    // SMB/CIFS client (LGPL-2.1). Its logging facade has no backend here, which is fine.
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    // jcifs-ng asks for an old BouncyCastle with known flaws; use the current one instead.
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
}
