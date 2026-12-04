import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)   // @Serializable DTOs for Retrofit
    alias(libs.plugins.ksp)                    // Room annotation processing
}

/*
 * Secrets never go into git. `local.properties` (gitignored, next to settings.gradle.kts)
 * may hold the GitLab connection; each key is optional and defaults to "":
 *
 *   gitlab.host=https://gitlab.example.com
 *   gitlab.token=glpat-...            # personal access token, scope read_api (or api)
 *   gitlab.trigger_token=glptt-...    # Settings → CI/CD → Pipeline trigger tokens
 *   gitlab.default_ref=develop
 *
 * They surface as BuildConfig.GITLAB_* and are the defaults of the Settings screen.
 */
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun localProperty(key: String): String = (localProperties.getProperty(key) ?: "").trim()

/*
 * Firebase Authentication needs app/google-services.json (Firebase console → project settings →
 * Android app). The plugin is applied only when the file is there, so the project still builds
 * without it: the app then runs in guest mode and says that sign-in is not configured.
 */
val hasGoogleServices = file("google-services.json").exists()
if (hasGoogleServices) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
}

android {
    namespace = "kz.kbtu.releaseflow"
    compileSdk = 35

    defaultConfig {
        applicationId = "kz.kbtu.releaseflow"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "2.1"

        buildConfigField("String", "GITLAB_HOST", "\"${localProperty("gitlab.host")}\"")
        buildConfigField("String", "GITLAB_TOKEN", "\"${localProperty("gitlab.token")}\"")
        buildConfigField("String", "GITLAB_TRIGGER_TOKEN", "\"${localProperty("gitlab.trigger_token")}\"")
        buildConfigField("String", "GITLAB_DEFAULT_REF", "\"${localProperty("gitlab.default_ref")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true   // BuildConfig.DEBUG and the GITLAB_* defaults from local.properties
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    // The BOM pins every Compose artifact below to a matching version.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    implementation(libs.kotlinx.coroutines.android)

    // Persistent data: Room (SQLite) for the domain, DataStore for settings.
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    // Background processing.
    implementation(libs.androidx.work.runtime.ktx)

    // External APIs: Retrofit over OkHttp with kotlinx.serialization; OkHttp also does WebSockets.
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.kotlinx.serialization.json)

    // App icons from the App Store.
    implementation(libs.coil.compose)

    // Authentication: Firebase Auth; the play-services bridge turns its Tasks into suspend calls.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.kotlinx.coroutines.play.services)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
