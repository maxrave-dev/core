import com.android.build.gradle.internal.tasks.CompileArtProfileTask

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
}

kotlin {
    android {
        namespace = "org.simpmusic.lancast"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 26
    }

    // Casting to DLNA, Sonos and FCast receivers on the home network, in every build: plain Kotlin,
    // no GMS. Discovery, the three control protocols and the per-session audio proxy.
    iosArm64()
    iosSimulatorArm64()
    jvm()

    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                implementation(projects.common)
                // RemoteRenderer, RemoteStatus and RemoteMedia.
                implementation(projects.domain)
                // ktor-client-core, getEngine() and lanHttpEngine().
                implementation(projects.ktorExt)
                implementation(libs.kotlinx.serialization.json)
                // The proxy a receiver fetches the audio from; ktor-network (UDP, TCP) comes with it.
                implementation(libs.ktor.server.core)
                implementation(libs.ktor.server.cio)
            }
        }

        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }
    }
}

tasks.withType<CompileArtProfileTask> {
    enabled = false
}
