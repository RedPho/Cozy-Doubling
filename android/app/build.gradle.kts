import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.secrets)
    alias(libs.plugins.google.services)
}

val localProps: Properties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// OAuth 2.0 *web* client ID used to request Google ID tokens. Empty in debug = mock Google tokens.
val googleWebClientId: String = (project.findProperty("googleWebClientId") as String?)
    ?: localProps.getProperty("GOOGLE_WEB_CLIENT_ID", "")

// Public RevenueCat SDK key (goog_...). Empty = no real purchases (debug simulates them).
val revenueCatPublicKey: String = (project.findProperty("revenueCatPublicKey") as String?)
    ?: localProps.getProperty("REVENUECAT_PUBLIC_KEY", "")

// Production API for release builds. Android Studio's "Generate Signed App Bundle" wizard cannot
// pass -P flags, so the release machine sets RELEASE_API_BASE_URL in local.properties.
val releaseApiBaseUrl: String = (project.findProperty("releaseApiBaseUrl") as String?)
    ?: localProps.getProperty("RELEASE_API_BASE_URL")
    ?: (project.findProperty("apiBaseUrl") as String?)
    ?: ""

// Fail release packaging early instead of shipping an app that points at a dev server or cannot
// sign in with Google. Debug builds are unaffected.
tasks.configureEach {
    // preReleaseBuild is the first task of every release variant (assembleRelease, bundleRelease).
    if (name == "preReleaseBuild") {
        // Plain local copies: the configuration cache cannot serialize build-script references.
        val apiUrl = releaseApiBaseUrl
        val webClientId = googleWebClientId
        val rcKey = revenueCatPublicKey
        doFirst {
            check(apiUrl.startsWith("https://")) {
                "Release builds need RELEASE_API_BASE_URL=https://... in local.properties " +
                    "(or -PreleaseApiBaseUrl=...); got '$apiUrl'."
            }
            check(webClientId.isNotBlank()) {
                "Release builds need GOOGLE_WEB_CLIENT_ID (OAuth web client ID) in local.properties or -PgoogleWebClientId=..."
            }
            check(rcKey.isNotBlank()) {
                "Release builds need REVENUECAT_PUBLIC_KEY (public goog_ SDK key) in local.properties or -PrevenueCatPublicKey=..."
            }
        }
    }
}

android {
    namespace = "com.grepho.cozydoubling"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.grepho.cozydoubling"
        minSdk = 24
        targetSdk = 36
        // Play Console: 9 = 1.1.0 (Supabase build, b949621), 10 = 2.0.0 (released 2026-11-29).
        // 11 is the first app with The Long Table: the server sends its pushes only to 11 and newer.
        versionCode = 12
        versionName = "2.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "REVENUECAT_PUBLIC_KEY", "\"$revenueCatPublicKey\"")
    }

    buildTypes {
        debug {
            // Local FastAPI backend (emulator loopback) unless overridden with -PapiBaseUrl=...
            val debugApiBaseUrl = (project.findProperty("apiBaseUrl") as String?) ?: "http://10.0.2.2:8000"
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
        }
        release {
            // Production API must be HTTPS; cleartext is only permitted in debug builds.
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // Lets JVM unit tests pass inert Android stubs (e.g. an Activity for sign-in APIs).
        unitTests.isReturnDefaultValues = true
    }

    bundle {
        language {
            enableSplit = false
        }
    }

    androidResources {
        localeFilters += listOf("en", "tr", "de", "fr", "es", "it")
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.text)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.material3)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation(libs.androidx.compose.ui.text.google.fonts)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    // Google Play purchases through RevenueCat
    implementation(libs.revenuecat.purchases)

    // Google Sign-In through Credential Manager
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.kotlinx.coroutines.play.services)
}

secrets {
    // Non-secret defaults (legal page URLs, empty client IDs) so a fresh clone and CI can build.
    // Real values go in local.properties, which overrides these and is never committed.
    defaultPropertiesFileName = "local.defaults.properties"
    // Generated explicitly above (the plugin emits invalid Java for empty values).
    ignoreList.add("GOOGLE_WEB_CLIENT_ID")
    ignoreList.add("RELEASE_API_BASE_URL")
    ignoreList.add("REVENUECAT_PUBLIC_KEY")
}
