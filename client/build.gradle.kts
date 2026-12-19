plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mybridge.client"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mybridge.client"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // کد مشترک بین دو اپ (پروتکل، احراز هویت، ابزار رابط کاربری)
    sourceSets["main"].java.srcDir("../common/src/main/kotlin")
}
