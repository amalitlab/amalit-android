pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "AmalitAndroid"

// :amalitkit is the port of amalit-ios' AmalitKit Swift package — the shared
// client stack (OAuth, secure storage, GraphQL). Kept a separate module so the
// UI can never reach around it into raw HTTP.
include(":amalitkit")
include(":app")
