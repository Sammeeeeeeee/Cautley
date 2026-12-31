import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/** The only number to change for a new release. */
val appVersion = "0.10.1"

val signing = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.cautley"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.cautley"
        minSdk = 33
        targetSdk = 37
        versionCode = appVersion.split(".").map(String::toInt).let { it[0] * 10_000 + it[1] * 100 + (it.getOrNull(2) ?: 0) }
        versionName = appVersion
    }

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = rootProject.file(signing.getProperty("file"))
            storePassword = signing.getProperty("password")
            keyAlias = signing.getProperty("alias")
            keyPassword = signing.getProperty("password")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures { compose = true }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
            // For machines that share the work: -Ppart=1/3 is the first of three. By 17, as then each takes about as long.
            val (part, of) = (providers.gradleProperty("part").orNull ?: "1/1").split("/").map(String::toInt)
            it.exclude { file -> !file.isDirectory && Math.floorMod(file.name.substringBefore(".").substringBefore("$").hashCode() / 17, of) != part - 1 }
            it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    packaging.resources.excludes += setOf("META-INF/androidx/**", "META-INF/*.version", "kotlin/**", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
