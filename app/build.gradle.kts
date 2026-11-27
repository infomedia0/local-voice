// Single source of truth for the app version. Bump here for every release.
val appVersionName = "1.3.3"
val appVersionCode = 10303 // major*10000 + minor*100 + patch (always increases: 1.3 was 103)

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "com.localvoice"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.localvoice.transcribe"
        minSdk = 29
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

    packaging { jniLibs.useLegacyPackaging = true }
    @Suppress("DEPRECATION")
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "LocalVoice-v$appVersionName-${buildType.name}.apk"
        }
    }
}
// Ship CHANGELOG.md inside the APK so the About screen can show it.
val changelogDir = layout.buildDirectory.dir("generated/changelog")
val copyChangelog by tasks.registering(Copy::class) {
    from(rootProject.file("CHANGELOG.md"))
    into(changelogDir)
}
android.sourceSets["main"].assets.srcDir(changelogDir)
tasks.named("preBuild") { dependsOn(copyChangelog) }

dependencies {
    implementation(project(":whisper"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Verify the latest version on Google Maven (com.google.ai.edge.litertlm) when first syncing.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
