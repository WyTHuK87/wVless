pluginManagement {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "WyTMihomoConfig"

include(":app", ":core", ":common", ":hideapi", ":service")

project(":service").projectDir = file("vendor/ClashMetaForAndroid/service")

project(":core").projectDir = file("vendor/ClashMetaForAndroid/core")
project(":common").projectDir = file("vendor/ClashMetaForAndroid/common")
project(":hideapi").projectDir = file("vendor/ClashMetaForAndroid/hideapi")
