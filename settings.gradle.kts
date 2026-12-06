pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "ATLAS"

include(":app")

val enablePlayAssetDelivery = providers.gradleProperty("enablePlayAssetDelivery")
  .map { it.equals("true", ignoreCase = true) }
  .orElse(false)
  .get()

if (enablePlayAssetDelivery) {
  include(":smollm2_model")
}

