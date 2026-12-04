plugins {
    alias(libs.plugins.sonycompanion.android.library)
    alias(libs.plugins.sonycompanion.android.room)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.sonycompanion.core.database"
}

dependencies {
    implementation(project(":core:model"))
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
