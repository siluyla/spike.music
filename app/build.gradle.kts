plugins {
    id("com.google.devtools.ksp")
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeyPath = providers.environmentVariable("SPIKE_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("SPIKE_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("SPIKE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("SPIKE_KEY_PASSWORD").orNull
val versionTag = providers.environmentVariable("SPIKE_VERSION_NAME").orNull
val releaseVersionName = versionTag?.removePrefix("v") ?: "0.8.2"
val releaseVersionCode = versionTag?.let { tag ->
    val parts = Regex("""^v(\d{1,4})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(tag)?.groupValues
        ?: throw GradleException("Release tag must use the vMAJOR.MINOR.PATCH format.")
    val (major, minor, patch) = parts.drop(1).map(String::toLong)
    if (minor > 999 || patch > 999) {
        throw GradleException("Release tag minor and patch values must be between 0 and 999.")
    }
    val code = major * 1_000_000L + minor * 1_000L + patch
    if (code !in 1..2_100_000_000L) {
        throw GradleException("Release tag version is outside Android's supported versionCode range.")
    }
    code.toInt()
} ?: 10
val releaseSigningRequired = providers.gradleProperty("releaseSigningRequired")
    .map { it.toBoolean() }.getOrElse(false)
val releaseSigningConfigured = listOf(
    releaseKeyPath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

if (releaseSigningRequired && !releaseSigningConfigured) {
    throw GradleException(
        "Release signing is required, but SPIKE_KEYSTORE_PATH, SPIKE_KEYSTORE_PASSWORD, " +
            "SPIKE_KEY_ALIAS, or SPIKE_KEY_PASSWORD is missing."
    )
}

android {
    namespace = "dev.lsm.spike"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.lsm.spike"
        minSdk = 26
        targetSdk = 37
        versionCode = releaseVersionCode
        versionName = releaseVersionName
    }
    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseKeyPath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                storeType = "PKCS12"
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.activity:activity-compose:1.12.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    testImplementation("junit:junit:4.13.2")
}
