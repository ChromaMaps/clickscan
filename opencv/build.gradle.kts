// Slim OpenCV 4.10.0: only the core and imgproc modules (+ Android Utils/OpenCVLoader).
// Native libraries were built from source with the NDK; see README.md in this folder.
plugins {
    id("com.android.library")
}

android {
    namespace = "org.opencv"
    compileSdk = 34
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
