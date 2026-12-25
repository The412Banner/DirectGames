pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
// Google keeps a copy of Maven Central; the original turns busy machines away.
dependencyResolutionManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral() } }
rootProject.name = "DirectGames"
include(":app")
