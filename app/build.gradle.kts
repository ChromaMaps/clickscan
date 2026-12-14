import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.geodesk.scan"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.geodesk.scan"
        minSdk = 26
        targetSdk = 34
        versionCode = 18
        versionName = "0.8.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Same key for debug and release, so any build installs over the previous one and keeps
    // your scans. Keep signing/ backed up and out of public repos. Play Store: enrol in Play
    // App Signing and upload with this key.
    val signingProps = Properties().apply {
        rootProject.file("signing/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    signingConfigs {
        if (signingProps.isNotEmpty()) create("geodesk") {
            storeFile = rootProject.file("signing/" + signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("geodesk")?.let { signingConfig = it }
        }
        release {
            signingConfigs.findByName("geodesk")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Room schema JSONs are committed in app/schemas. The migration test reads them from assets.
    sourceSets { getByName("androidTest").assets.srcDir("$projectDir/schemas") }
    // One APK per CPU type for sideloading (a universal APK is ~200 MB because of OpenCV + ML Kit).
    // Ignored by bundleRelease: the Play Store splits App Bundles itself.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // Post-quantum crypto tables from Bouncy Castle (PdfBox encryption). Never used: PDF
            // passwords use AES/RC4. Saves ~4 MB.
            excludes += "/org/bouncycastle/pqc/**"
            excludes += "/org/bouncycastle/x509/*.properties"
        }
        // OpenCV ships libc++_shared.so; avoids "2 files found with path" if another library does too.
        jniLibs {
            // Compress native libraries (mostly OpenCV) inside the APK: much smaller download.
            // Android unpacks them once at install.
            useLegacyPackaging = true
        }
    }
}

ksp {
    // Locks the database schema: every version is written to app/schemas and checked by SchemaLockTest.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Compose / AndroidX
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.navigation:navigation-compose:2.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.6")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.core:core-ktx:1.13.1")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Storage
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Images
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Own camera with live edge overlay
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // Scanning: Google ML Kit document scanner (auto edges, crop UI, multi-page)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // OCR (on-device, Latin script)
    // OCR via Google Play services: model downloaded by Play (see manifest), not bundled (-12 MB).
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Own edge detection, perspective warp and filters
    // Slim OpenCV (core + imgproc only), built from source: see opencv/README.md. Was ~21 MB per ABI.
    implementation(project(":opencv"))

    // PDF writing (JPEG compression, passwords, text layer, merge, split)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
