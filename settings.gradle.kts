pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Optional, checksum-verified recovery cache; clean checkouts use Maven Central.
        val recoveryRepo = file(".tools/verified-maven")
        if (recoveryRepo.isDirectory) {
            maven { url = uri(recoveryRepo); content { includeModule("org.robolectric", "nativeruntime-dist-compat") } }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "VoucherAndroid"
include(":app")
