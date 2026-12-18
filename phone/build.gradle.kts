plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tikremote.phone"
    compileSdk = 34

    defaultConfig {
        // PHẢI trùng với module wear thì Data Layer mới nối được hai app.
        applicationId = "com.tikremote"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            java.srcDir("../shared/src/main/kotlin")
        }
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
}
