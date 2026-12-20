pluginManagement {
    includeBuild("../..")
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

includeBuild("../..")

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

rootProject.name = "jvm-once-per-load"
