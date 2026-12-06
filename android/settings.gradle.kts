pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // Prefer Google's Maven Central mirror before mavenCentral()/gradlePluginPortal()
        // to avoid HTTP 429 rate limits from repo.maven.apache.org on shared CI egress IPs.
        maven {
            name = "googleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            mavenContent {
                releasesOnly()
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Keep mavenCentral() after the mirror as fallback for newly published artifacts.
        maven {
            name = "googleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            mavenContent {
                releasesOnly()
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Malamute"
include(":app")
