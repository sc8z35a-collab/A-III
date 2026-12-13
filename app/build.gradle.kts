plugins {
    id("com.android.application")
}

android {
    buildToolsVersion = "37.0.0"
    namespace = "com.bista.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "com.bista.apex.lab"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "1.0.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
