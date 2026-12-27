import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// A mod downloader and mod list installer for any game on Nexus Mods. See README.md.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    `maven-publish`
}

// JitPack gives its own (the repository and the tag)
group = findProperty("group")?.toString()?.takeIf { it.isNotEmpty() } ?: "com.github.Duron27"
version = findProperty("version")?.toString()?.takeIf { it.isNotEmpty() && it != "unspecified" } ?: "0.1.0"

kotlin {
    androidLibrary {
        namespace = "org.alpha3.moddownloader"
        compileSdk = 37
        minSdk = 26
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
        androidResources {
            enable = true
        }
        withHostTest {}
        optimization {
            consumerKeepRules.publish = true
            consumerKeepRules.file("consumer-rules.pro")
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.browser)
            implementation(libs.androidx.core.ktx)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sevenzip)
        }
        iosMain.dependencies {
            implementation(libs.androidx.sqlite.bundled)
            implementation(libs.ktor.client.darwin)
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.compose.icons.extended)
            implementation(libs.coil3.compose)
            implementation(libs.coil3.network.ktor)
            implementation(libs.filekit.dialogs.compose)
            implementation(libs.okio)
            // in the API: the config takes the app's preference store and the database's builder, plugins use the HTTP client
            api(libs.androidx.datastore.preferences)
            api(libs.androidx.room.runtime)
            api(libs.kotlinx.serialization.json)
            api(libs.ktor.client.core)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

dependencies {
    listOf("kspAndroid", "kspIosArm64", "kspIosSimulatorArm64").forEach { add(it, libs.androidx.room.compiler) }
}

publishing.publications.withType<MavenPublication>().configureEach {
    pom {
        name = "moddownloader"
        description = "Mod downloader and mod list installer for Compose Multiplatform"
        url = "https://github.com/Duron27/moddownloader"
        licenses {
            license {
                name = "GPL-3.0"
                url = "https://www.gnu.org/licenses/gpl-3.0.html"
            }
        }
    }
}

compose.resources {
    packageOfResClass = "org.alpha3.moddownloader.resources"
}
