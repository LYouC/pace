plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseSigningVariables = listOf(
    "PACE_RELEASE_KEYSTORE",
    "PACE_RELEASE_STORE_PASSWORD",
    "PACE_RELEASE_KEY_ALIAS",
    "PACE_RELEASE_KEY_PASSWORD",
)
val releaseSigning = releaseSigningVariables.associateWith { providers.environmentVariable(it).orNull }

android {
    namespace = "com.pace.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.pace.app"
        minSdk = 37
        targetSdk = 37
        versionCode = 13
        versionName = "0.15.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (releaseSigning.values.any { !it.isNullOrBlank() }) {
        val missing = releaseSigning.filterValues { it.isNullOrBlank() }.keys
        check(missing.isEmpty()) { "Missing release signing variables: ${missing.joinToString()}" }
        val releaseKeystore = rootProject.file(releaseSigning.getValue("PACE_RELEASE_KEYSTORE")!!)
        check(releaseKeystore.isFile) { "PACE_RELEASE_KEYSTORE must point to a keystore file." }

        val releaseConfig = signingConfigs.create("release") {
            storeFile = releaseKeystore
            storePassword = releaseSigning.getValue("PACE_RELEASE_STORE_PASSWORD")
            keyAlias = releaseSigning.getValue("PACE_RELEASE_KEY_ALIAS")
            keyPassword = releaseSigning.getValue("PACE_RELEASE_KEY_PASSWORD")
        }
        buildTypes.named("release") {
            signingConfig = releaseConfig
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
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.markdown.material3)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.kotlin.logging)
    implementation(libs.koog.agents.core)
    implementation(libs.koog.http.ktor)
    implementation(libs.ktor.client.okhttp)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.tls)
}
