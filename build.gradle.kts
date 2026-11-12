buildscript {
    dependencies {
        // AGP 9 compiles Kotlin itself but needs the Kotlin Gradle plugin on the classpath.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.5.0" apply false
}
