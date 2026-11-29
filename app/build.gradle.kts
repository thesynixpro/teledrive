import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    kotlin("kapt")
}

/**
 * Telegram API credentials are *credentials*, not build output: they are never
 * committed. They are resolved from (in order):
 *
 *   1. `-PTELEGRAM_API_ID=...` (or `-PTELEGRAM_API_HASH=...`) on the Gradle command line
 *   2. `local.properties`
 *   3. the environment (GitHub Actions secrets)
 *
 * Gradle does NOT expose `local.properties` entries as project properties, so the
 * file is read explicitly here. Without that, a user following the README would
 * silently get empty credentials and the app would refuse to connect.
 */
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun secret(name: String): String =
    (project.findProperty(name) as String?)?.trim().orEmpty()
        .ifBlank { localProperties.getProperty(name)?.trim().orEmpty() }
        .ifBlank { System.getenv(name)?.trim().orEmpty() }

/** Escapes a value so it can be embedded in a Java string literal. */
fun kotlinStringLiteral(value: String): String {
    val escaped = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("$", "\\$")
        .replace("\n", "\\n")
        .replace("\r", "")
    return "\"$escaped\""
}

val telegramApiId = secret("TELEGRAM_API_ID")
val telegramApiHash = secret("TELEGRAM_API_HASH")

/**
 * Build number of the APK.
 *
 * Android only installs an update over an existing app when the signature matches,
 * so the signature must be stable too (see the workflow's keystore cache). The
 * version code must still increase monotonically for store-style updates and for
 * the "update available" check, hence it is injected per build instead of frozen.
 */
val buildVersionCode = secret("TELEDRIVE_VERSION_CODE").toIntOrNull()?.takeIf { it > 0 } ?: 1
val buildVersionName = secret("TELEDRIVE_VERSION_NAME").ifBlank { "0.1.$buildVersionCode" }

/**
 * Signing for debug builds.
 *
 * A freshly generated debug keystore on every CI run produces a *different*
 * signature each time, which forces a full uninstall before installing the next
 * APK. Pointing Gradle at a keystore that is reused between runs fixes that.
 * When no keystore is supplied the platform default is used, so local builds keep
 * working unchanged.
 */
val keystorePath: String = secret("TELEDRIVE_KEYSTORE_PATH")
val keystorePassword: String = secret("TELEDRIVE_KEYSTORE_PASSWORD")
// These two deliberately do NOT reuse the names `keyAlias` / `keyPassword`.
// Inside the `signingConfigs { create(...) { ... } }` block the receiver's own
// nullable `keyAlias` / `keyPassword` properties would shadow a top-level val of
// the same name, so the later `.ifBlank` would then be called on a `String?`.
val signingKeyAlias: String = secret("TELEDRIVE_KEY_ALIAS")
val signingKeyPassword: String = secret("TELEDRIVE_KEY_PASSWORD")
val hasCustomKeystore = keystorePath.isNotBlank() && File(keystorePath).exists()

android {
    namespace = "com.aprax.teledrive"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aprax.teledrive"
        minSdk = 26
        targetSdk = 35
        versionCode = buildVersionCode
        versionName = buildVersionName

        // Empty is a valid build: the app then reports "credentials missing" at
        // runtime instead of crashing, and the build stays reproducible.
        buildConfigField("String", "TELEGRAM_API_ID", kotlinStringLiteral(telegramApiId))
        buildConfigField("String", "TELEGRAM_API_HASH", kotlinStringLiteral(telegramApiHash))

        /**
         * The bundled TDLib AAR ships prebuilt `libtdjni.so` for exactly these four
         * ABIs. Listing them keeps the APK from carrying an unwanted universal
         * payload and guarantees the native library is packaged for every target.
         */
        ndk {
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"))
        }
    }

    signingConfigs {
        if (hasCustomKeystore) {
            create("stable") {
                storeFile = File(keystorePath)
                storePassword = keystorePassword.ifBlank { "android" }
                this.keyAlias = signingKeyAlias.ifBlank { "androiddebugkey" }
                this.keyPassword = signingKeyPassword.ifBlank { keystorePassword.ifBlank { "android" } }
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        debug {
            isMinifyEnabled = false
            // Reuse the same keystore across CI runs so a newer APK installs as an
            // update instead of demanding an uninstall first.
            if (hasCustomKeystore) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasCustomKeystore) {
                signingConfig = signingConfigs.getByName("stable")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // TDLib is loaded by System.loadLibrary("tdjni") from the static
        // initialiser of org.drinkless.tdlib.Client, so the .so files must stay
        // uncompressed in the APK.
        jniLibs.useLegacyPackaging = false
    }

    // Room cannot verify a schema it was not asked to export; exportSchema is
    // false in TeleDriveDatabase, so no schema directory is required here.
}

kapt {
    correctErrorTypes = true
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    /**
     * Precompiled TDLib (raw `org.drinkless.tdlib.Client` + native `libtdjni.so`
     * for all four ABIs, TDLib 1.8.71). Only `:core` is used — the `:ktx` wrapper
     * is intentionally not pulled in because its `TdClient.init()` also sends
     * `SetTdlibParameters`, which would fight with the explicit initialization in
     * `TelegramSession`.
     */
    implementation("io.github.tdlib-android:core:0.1.3")

    debugImplementation("androidx.compose.ui:ui-tooling")
}