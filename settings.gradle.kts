rootProject.name = "SmartTubeWindows"

pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}
dependencyResolutionManagement {
    repositories { mavenCentral(); google() }
}

include(":android-shim", ":engine", ":player-core", ":player", ":cli", ":app")
