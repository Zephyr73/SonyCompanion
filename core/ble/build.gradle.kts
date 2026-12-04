plugins {
    alias(libs.plugins.sonycompanion.android.library)
}

android {
    namespace = "com.sonycompanion.core.ble"
}

dependencies {
    implementation(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
