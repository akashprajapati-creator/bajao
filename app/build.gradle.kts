import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
}

// Every build gets a higher version (minutes since 2026-01-01 IST), so a phone always treats a
// new APK as an update. Some phone installers refuse a same-version update with
// "App not installed" and keep the old app.
val buildTime: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
val buildMinute = Duration.between(
    ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, buildTime.zone), buildTime,
).toMinutes().toInt()

kotlin {
    jvmToolchain(17)
}

android {
    namespace = "com.bajao.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bajao.app"
        minSdk = 26
        targetSdk = 36
        versionCode = buildMinute
        versionName = buildTime.format(DateTimeFormatter.ofPattern("yyyy.MM.dd-HHmm"))
    }

    buildTypes {
        release {
            // Personal sideloaded app: no shrinking (the extractor needs reflection-heavy libs),
            // signed with the local debug key so the APK installs directly.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses Java 17 library APIs that older Android versions lack.
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/README.md",
                "META-INF/CHANGES",
                "META-INF/COPYRIGHT",
                "META-INF/DEPENDENCIES",
            )
        }
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    testImplementation("junit:junit:4.13.2")
}
