/* SPDX-License-Identifier: GPL-3.0-or-later */

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.jetbrains.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

android {
    namespace = "org.seventyfiveohmantenna.pvcpipe.ui"
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }
    defaultConfig {
        minSdk = 34
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            val sdkTask = project(":app").tasks.named("syncRobolectricSdks")
            val sdkDirectory = project(":app").layout.buildDirectory.dir("robolectric-sdk")
            it.dependsOn(sdkTask)
            it.inputs.dir(sdkDirectory)
            it.systemProperty("robolectric.dependency.dir", sdkDirectory.get().asFile.absolutePath)
            it.systemProperty("robolectric.offline", "true")
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
        }
    }
}

roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/screenshots"))
}

dependencies {
    implementation(project(":design"))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.kotlinx.coroutines.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi.compose)
    constraints {
        testImplementation(libs.guava.android) {
            because("CVE-2026-102554")
        }
    }
}
