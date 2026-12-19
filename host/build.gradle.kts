plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mybridge.host"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mybridge.host"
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

dependencies {
    // Shizuku: دسترسی shell روی خود گوشی (برای آزمایش و انتقال صدای مکالمه)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
