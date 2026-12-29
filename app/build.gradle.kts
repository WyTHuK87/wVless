plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.wyt.mihomo"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.wyt.mihomo.config"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
dependencies {
    implementation("org.yaml:snakeyaml:2.4")
}
