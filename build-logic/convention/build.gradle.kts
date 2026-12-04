import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

group = "com.sonycompanion.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
}

tasks {
    validatePlugins {
        enableStricterValidation = true
        failOnWarning = true
    }
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "sonycompanion.android.application"
            implementationClass = "SonyAndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "sonycompanion.android.library"
            implementationClass = "SonyAndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "sonycompanion.android.compose"
            implementationClass = "SonyAndroidComposeConventionPlugin"
        }
        register("jvmLibrary") {
            id = "sonycompanion.jvm.library"
            implementationClass = "SonyJvmLibraryConventionPlugin"
        }
        register("androidRoom") {
            id = "sonycompanion.android.room"
            implementationClass = "SonyRoomConventionPlugin"
        }
    }
}
