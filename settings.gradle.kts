pluginManagement {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "WyTMihomoConfig"

include(":app", ":core", ":common", ":hideapi")

project(":core").projectDir = file("vendor/ClashMetaForAndroid/core")
project(":common").projectDir = file("vendor/ClashMetaForAndroid/common")
project(":hideapi").projectDir = file("vendor/ClashMetaForAndroid/hideapi")
