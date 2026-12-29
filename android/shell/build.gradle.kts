plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.novaos.shell"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(21); compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

dependencies {
    api(project(":core"))
    implementation(project(":runtime"))
    implementation(project(":graphics"))
    implementation(project(":files"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    testImplementation(libs.junit)
}
