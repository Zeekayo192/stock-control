pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "StockControl"
include(":server")
if (providers.gradleProperty("serverOnly").orNull != "true") include(":androidApp")
