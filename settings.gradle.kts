rootProject.name = "boar"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

include(":api")
include(":common")
include(":bedrock")
include(":blockdata")
include(":geyser")
