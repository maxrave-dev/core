@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import com.android.build.gradle.internal.tasks.CompileArtProfileTask
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

val isFullBuild: Boolean =
    try {
        extra["isFullBuild"] == "true"
    } catch (e: Exception) {
        false
    }

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.room)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        freeCompilerArgs.add("-Xmulti-dollar-interpolation")
        freeCompilerArgs.add("-Xwhen-guards")
    }
    // Target declarations - add or remove as needed below. These define
    // which platforms this KMP module supports.
    // See: https://kotlinlang.org/docs/multiplatform-discover-project.html#targets
    android {
        namespace = "com.maxrave.data"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 26
    }

    room {
        schemaDirectory("$projectDir/schemas")
    }

    // For iOS targets, this is also where you should
    // configure native binary output. For more information, see:
    // https://kotlinlang.org/docs/multiplatform-build-native-binaries.html#build-xcframeworks

    // A step-by-step guide on how to include this library in an XCode
    // project can be found here:
    // https://developer.android.com/kotlin/multiplatform/migrate
    val xcfName = "dataKit"

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = xcfName
            isStatic = true
            // Required when using NativeSQLiteDriver
            linkerOpts.add("-lsqlite3")
        }
    }

    jvm {
    }

    dependencies {
        implementation(platform(libs.koin.bom))
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(projects.common)
                implementation(projects.domain)
                implementation(projects.ktorExt)
                implementation(projects.aiService)
                implementation(projects.autoEqService)
                implementation(projects.lyricsService)
                implementation(projects.spotify)
                implementation(projects.kotlinYtmusicScraper)
                implementation(projects.kizzy)
                // Rich Presence over OAuth, used instead of kizzy when the build carries a Discord
                // application id (only Full builds do).
                implementation(projects.discord)
                implementation(projects.listenTogether)
                // SimpMusic Connect's relay client and keys live beside the other paired transports.
                implementation(projects.loginSync)
                // ListenBrainz needs no app secret, so every build carries it.
                implementation(projects.listenbrainz)
                // Libre.fm and teal.fm need no app secret either, so every build carries them.
                implementation(projects.librefm)
                implementation(projects.teal)
                // DLNA, Sonos and FCast casting: plain Kotlin, no GMS, so every build carries it.
                implementation(projects.lanCast)

                // Last.fm (gated: real scrobbler for full builds, no-op stub for FOSS builds)
                if (isFullBuild) {
                    implementation(projects.lastfm)
                } else {
                    implementation(projects.lastfmEmpty)
                }

                implementation(libs.kotlin.stdlib)
                // Add KMP dependencies here
                // Kotlinx serialization
                implementation(libs.kotlinx.serialization.json)

                // DataStore
                implementation(libs.datastore.preferences)

                // Room
                implementation(libs.room.runtime)
                implementation(libs.androidx.sqlite.bundled)
                implementation(libs.androidx.room.migration)

                // Koin
                implementation(libs.koin.core)
            }
        }

        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        androidMain {
            dependencies {
                // Add Android-specific dependencies here. Note that this source set depends on
                // commonMain by default and will correctly pull the Android artifacts of any KMP
                // dependencies declared in commonMain.
                implementation(libs.koin.android)
                implementation(projects.media3)
                implementation(libs.room.ktx)
                // Login sync: the phone sends sign-ins to the Desktop
                implementation(projects.loginSync)
            }
        }

        iosMain {
            dependencies {
                // SharedMediaPlayerHandler (iOS only) uses atomicfu in place of java.util.concurrent.
                implementation(libs.atomicfu)
                // Login sync and library sync: the iPhone pairs with the Desktop as an Android phone does
                implementation(projects.loginSync)
                // IosStreamRelay: a 127.0.0.1-only relay so AVPlayer's streams follow the proxy and Secure DNS
                implementation(libs.ktor.server.core)
                implementation(libs.ktor.server.cio)
                // Add iOS-specific dependencies here. This a source set created by Kotlin Gradle
                // Plugin (KGP) that each specific iOS target (e.g., iosX64) depends on as
                // part of KMP’s default source set hierarchy. Note that this source set depends
                // on common by default and will correctly pull the iOS artifacts of any
                // KMP dependencies declared in commonMain.
            }
        }

        jvmMain {
            dependencies {
                implementation(projects.mediaJvm)
                implementation(libs.nowplaying)
                implementation(libs.jna)
                implementation(libs.jna.platform)
                // Login sync: the Desktop receives sign-ins from the phone
                implementation(projects.loginSync)
            }
        }
    }
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspIosSimulatorArm64", libs.room.compiler)
    add("kspIosArm64", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
}

tasks.withType<CompileArtProfileTask> {
    enabled = false
}