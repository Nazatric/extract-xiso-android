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

rootProject.name = "extract-xiso-android"
include(":app")

// The native build is driven by Gradle's CMake integration; the NDK is pinned in
// app/build.gradle.kts.  sdk.dir/ndk.dir are read from local.properties (or the
// ANDROID_HOME environment variable) so the tree builds on any machine with an
// Android SDK installed; CI installs the exact versions it needs.
val localProperties = file("local.properties")
if (localProperties.exists()) {
    localProperties.readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
        .forEach { line ->
            val key = line.substringBefore("=").trim()
            val value = line.substringAfter("=").trim().replace("\\", "/")
            if (key == "sdk.dir" || key == "ndk.dir") {
                System.setProperty(key, value)
            }
        }
}
