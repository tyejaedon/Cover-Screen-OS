plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tyejaedon.coverscreenos"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.tyejaedon.coverscreenos"
        minSdk = 34
        targetSdk = 37
        versionCode = 11
        versionName = "1.0.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // Set by the release workflow. Local builds stay unsigned when these are missing.
            val keystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isShrinkResources = true
            if (System.getenv("RELEASE_KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            optimization {
                enable = true
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

val guardRemovedHomeScreen = tasks.register("guardRemovedHomeScreen") {
    group = "verification"
    description = "Fails if a removed homescreen UI directory is recreated."
    val removedDirectories = listOf("main", "test", "androidTest").map { sourceSet ->
        layout.projectDirectory.dir(
            "src/$sourceSet/java/com/tyejaedon/coverscreenos/ui/homescreen"
        ).asFile
    }
    doLast {
        removedDirectories.forEach { removedDirectory ->
            check(!removedDirectory.exists()) {
                "The removed ui/homescreen/ directory must not be recreated: $removedDirectory"
            }
        }
    }
}

tasks.named("preBuild") { dependsOn(guardRemovedHomeScreen) }
tasks.named("check") { dependsOn(guardRemovedHomeScreen) }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.animation.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.ui.unit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.window)
    implementation(libs.haze)
    implementation(libs.haze.materials)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.hiddenapibypass)
    implementation(project(":keyboard-floris"))

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Debug-only leak detector for the beta hardening pass. Never shipped in release builds.
    debugImplementation(libs.leakcanary.android)

    // Testing
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric.core)
}