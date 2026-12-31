import com.android.build.gradle.internal.tasks.CompileArtProfileTask

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    android {
        namespace = "org.simpmusic.loginsync"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 26
    }

    // Android and iOS send, the Desktop receives. The cipher, gzip and UDP are expect/actual: JDK code
    // in androidMain and jvmMain, CommonCrypto/zlib/posix in iosMain.
    iosArm64()
    iosSimulatorArm64()
    jvm()

    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                implementation(libs.kotlinx.serialization.json)
                // Transport: ktorExt carries `api(ktor-client-core)` and the per-platform engine, the
                // same route listenTogether and kizzy take, so the engine choice stays in one place.
                // iOS is the exception: see syncHttpEngine (SyncHttpEngine.kt).
                implementation(projects.ktorExt)
                // SimpMusic Connect: the relay WebSocket and the SHA-256/HMAC behind its group key.
                implementation(libs.ktor.client.websockets)
                implementation(libs.okio)
                // Logger.
                implementation(projects.common)
            }
        }

        jvmMain {
            dependencies {
                // Only the Desktop hosts a server; the APK never ships these.
                implementation(libs.ktor.server.core)
                implementation(libs.ktor.server.cio)
            }
        }

        iosMain {
            dependencies {
                // The iOS sync engine (plain HTTP over sockets, which App Transport Security does not
                // govern). ktorExt also exports it; declared here so this transport does not rely on that.
                implementation(libs.ktor.client.cio)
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
