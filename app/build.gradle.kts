import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing: the key and its password live OUTSIDE the project, in ~/mojocam-release/
// (never in git, never on GitHub). If that file is missing, the project still builds;
// the release build just comes out unsigned (phones won't install it).
val releaseKeyProps = Properties().apply {
    val f = file(System.getProperty("user.home") + "/mojocam-release/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = releaseKeyProps.getProperty("storeFile") != null

android {
    namespace = "org.example.camremote"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.diverbar.mojocam"
        minSdk = 24            // Android 7.0
        targetSdk = 34
        versionCode = 27
        versionName = "0.9.14"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true   // the WireGuard tunnel library uses Java 8+ APIs on old Android
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeyProps.getProperty("storeFile"))
                storePassword = releaseKeyProps.getProperty("storePassword")
                keyAlias = releaseKeyProps.getProperty("keyAlias")
                keyPassword = releaseKeyProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")

    val camerax = "1.3.4"                                   // Apache-2.0
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")       // PreviewView for the code scanner

    val media3 = "1.4.1"                                    // Apache-2.0, recordings player
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    implementation("org.nanohttpd:nanohttpd:2.3.1")         // BSD-3-Clause
    implementation("com.google.zxing:core:3.5.3")           // Apache-2.0, QR codes made and read on the phone (no Google services)

    // Away access (0.9): WireGuard's own Android tunnel library, Apache-2.0 (fine in a GPL-3.0-or-later app)
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")   // GPL-2.0 with Classpath Exception

    testImplementation("junit:junit:4.13.2")                // tests only, not shipped in the app

    // On-phone tests only, not shipped in the app (Apache-2.0)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
