plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.wyt.mihomo"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.wyt.mihomo.config"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":common"))
    implementation(project(":service"))
    implementation(libs.kotlin.coroutine)
    implementation("org.yaml:snakeyaml:2.4")
}
