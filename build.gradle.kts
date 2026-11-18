/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
    dependencies {
        // The Roborazzi reporting classpath resolves JUnit after plugin discovery.
        add("classpath", "junit:junit:4.13.2")
        // Security fixes for transitive dependencies of the Android Gradle plugin.
        constraints {
            add("classpath", "com.google.guava:guava:33.7.2-jre")
            add("classpath", "org.apache.commons:commons-lang3:3.20.0")
            add("classpath", "org.bitbucket.b_c:jose4j:0.9.6")
            add("classpath", "org.bouncycastle:bcpkix-jdk18on:1.86")
            add("classpath", "org.bouncycastle:bcprov-jdk18on:1.86")
            add("classpath", "org.bouncycastle:bcutil-jdk18on:1.86")
            add("classpath", "org.jdom:jdom2:2.0.6.1")
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.google.ksp) apply false
    alias(libs.plugins.jetbrains.kotlin.compose) apply false
    alias(libs.plugins.jetbrains.kotlin.jvm) apply false
    alias(libs.plugins.jetbrains.kotlin.parcelize) apply false
    alias(libs.plugins.jetbrains.kotlinx.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
}

allprojects {
    dependencyLocking {
        lockAllConfigurations()
        lockMode.set(LockMode.STRICT)
    }
}

val extractorBuild = gradle.includedBuild("pvcpipe-extractor")

tasks.register("ciStaticChecks") {
    group = "verification"
    description = "Runs static checks for the application, feature modules, and extractor."
    dependsOn(
        ":app:runCheckstyle",
        ":app:runKtlint",
        ":app:checkDependenciesOrder",
        extractorBuild.task(":extractor:checkstyleMain")
    )
}

tasks.register("ciJvmTests") {
    group = "verification"
    description = "Runs application, feature-module, and offline extractor JVM tests and builds the timeago generator."
    dependsOn(
        ":app:testDebugUnitTest",
        ":domain:test",
        ":data:testDebugUnitTest",
        ":ui:testDebugUnitTest",
        extractorBuild.task(":extractor:forkCiTest"),
        extractorBuild.task(":timeago-generator:build")
    )
}

tasks.register("ciLint") {
    group = "verification"
    description = "Runs Android lint on the debug application and Android libraries."
    dependsOn(":app:lintDebug", ":data:lintDebug", ":design:lintDebug", ":ui:lintDebug")
}

tasks.register("ciAssembleDebug") {
    group = "verification"
    description = "Assembles the debug application for host verification."
    dependsOn(":app:assembleDebug")
}

tasks.register("ciAssembleRelease") {
    group = "verification"
    description = "Assembles the shrunk release application for host verification."
    dependsOn(":app:assembleRelease")
}

val screenshotProjects = listOf(project(":app"), project(":ui"))
val screenshotReports = screenshotProjects.map {
    it.layout.buildDirectory.file("test-results/roborazzi/debug/results-summary.json")
}
val screenshotValidator = layout.projectDirectory.file("tools/verify_screenshot_inventory.py")

configure(screenshotProjects) {
    tasks.matching {
        it.name.startsWith("restoreOutputDirRoborazzi") || it.name.startsWith("finalizeTestRoborazzi")
    }.configureEach {
        // Goldens live in source control and must never be restored from build outputs.
        enabled = false
    }
    val screenshotProjectPath = layout.projectDirectory.asFile.absolutePath
    tasks.withType<Test>().configureEach {
        // Roborazzi 1.79.0 serializes absolute golden paths in its report.
        inputs.property("roborazziProjectPath", screenshotProjectPath)
    }
}

tasks.register<Exec>("ciScreenshots") {
    group = "verification"
    description = "Compares host screenshots and checks the complete golden inventory."
    dependsOn(screenshotProjects.map { "${it.path}:verifyRoborazziDebug" })
    inputs.file(screenshotValidator)
    inputs.files(screenshotReports)
    val goldenDirectories = screenshotProjects.map { it.layout.projectDirectory.dir("src/test/screenshots") }
    inputs.files(goldenDirectories)
    commandLine("python3", screenshotValidator.asFile)
    args(goldenDirectories.zip(screenshotReports).flatMap { (goldens, report) ->
        listOf(goldens.asFile, report.get().asFile)
    })
}
