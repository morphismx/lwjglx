pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        // org.lwjgl.lwjgl:2.9.4 was only ever published as a nightly, served from Mojang's repo.
        exclusiveContent {
            forRepository {
                maven("https://libraries.minecraft.net") {
                    name = "MojangLibraries"
                }
            }
            filter {
                includeVersionByRegex("org.lwjgl.lwjgl", ".*", ".*-nightly-.*")
            }
        }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "lwjglx"

include(
    ":patch-tool",
    ":api",
    ":core",
    ":shim",
    ":patch",
)
