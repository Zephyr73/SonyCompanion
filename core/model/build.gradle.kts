plugins {
    alias(libs.plugins.sonycompanion.jvm.library)
    alias(libs.plugins.kotlin.serialization)
    jacoco
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
