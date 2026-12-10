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

rootProject.name = "ORBIT-CONTROL"

include(":app")
include(":apps:orbit-master")
include(":apps:orbit-master:core")
include(":apps:orbit-node")
include(":shared:shared-models")
include(":shared:shared-utils")
include(":shared:shared-security")
include(":shared:shared-network")
include(":shared:shared-ui")
