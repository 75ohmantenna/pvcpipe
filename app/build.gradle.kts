/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

import com.android.build.api.dsl.ApplicationExtension
import java.util.Properties

buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.ksp)
    alias(libs.plugins.jetbrains.kotlin.compose)
    alias(libs.plugins.jetbrains.kotlin.parcelize)
    alias(libs.plugins.jetbrains.kotlinx.serialization)
    alias(libs.plugins.roborazzi)
    checkstyle
}


java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}


val pvcpipeVersion = PvcVersion.name(
    providers.fileContents(rootProject.layout.projectDirectory.file("version.properties"))
        .asText.get()
)

// A separately installed, emulator-guarded runner holds restore checkpoints before App startup.
val restoreFixture = providers.gradleProperty("pvcpipe.restoreFixture")
    .map { it.toBooleanStrict() }.getOrElse(false)

// Opt-in disposable debug packages prevent instrumentation from touching an installed app.
val debugVerificationId = providers.gradleProperty("pvcpipe.debugVerificationId").orNull
require(debugVerificationId == null || debugVerificationId.matches(Regex("[a-z][a-z0-9]{1,31}"))) {
    "pvcpipe.debugVerificationId must be a lowercase disposable identifier (2-32 characters)"
}
require(debugVerificationId == null || !restoreFixture) {
    "Disposable debug verification cannot use the restore fixture runner"
}
val debugSuffix = debugVerificationId?.let { ".verification.$it.debug" } ?: ".debug"

val releaseSigningOverride = providers.environmentVariable("PVCPIPE_SIGNING_PROPERTIES")
val releaseSigningFile = layout.projectDirectory.file(
    releaseSigningOverride.orElse(
        providers.systemProperty("user.home").map { "$it/.config/pvcpipe/signing.properties" }
    ).get()
)
require(!releaseSigningOverride.isPresent || releaseSigningFile.asFile.isFile) {
    "PVCPIPE_SIGNING_PROPERTIES must point to an existing signing properties file"
}
val releaseSigningProperties = providers.fileContents(releaseSigningFile).asText.orNull?.let {
    Properties().apply { load(it.reader()) }
}

// Keep SDK jars on the verified Gradle dependency path, including when tests run offline.
// Use one configuration per API so Gradle selects each needed version of the same artifact.
val robolectricRuntimeSdks = mapOf(
    34 to "14-robolectric-10818077-i7",
    35 to "15-robolectric-13954326-i7",
    36 to "16-robolectric-13921718-i7"
).map { (api, version) ->
    val sdkArtifact = dependencies.create("org.robolectric:android-all-instrumented:$version")
    val sdkDependencies = configurations.dependencyScope("robolectricSdk${api}Dependencies") {
        dependencies.add(sdkArtifact)
    }
    configurations.resolvable("robolectricSdk$api") {
        isTransitive = false
        extendsFrom(sdkDependencies.get())
    }.map { it.incoming.files }
}
val robolectricSdkDirectory = layout.buildDirectory.dir("robolectric-sdk")
val syncRobolectricSdks by tasks.registering(Sync::class) {
    from(robolectricRuntimeSdks)
    into(robolectricSdkDirectory)
}

configure<ApplicationExtension> {
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }
    namespace = "org.schabi.newpipe"

    defaultConfig {
        applicationId = "org.seventyfiveohmantenna.pvcpipe"
        resValue("string", "app_name", "PVCPipe")
        minSdk = 34
        targetSdk = 37

        // PVCPipe's own version: change it in version.properties, the code follows from it
        versionName = pvcpipeVersion
        versionCode = PvcVersion.code(pvcpipeVersion)
        System.getProperty("versionNameSuffix")?.let { versionNameSuffix = it }

        testInstrumentationRunner = if (restoreFixture) {
            "org.schabi.newpipe.settings.RestoreFixtureRunner"
        } else {
            "androidx.test.runner.AndroidJUnitRunner"
        }
        val testPackageSuffix = if (restoreFixture) "restorefixture" else "test"
        manifestPlaceholders["downloadTestAuthority"] =
            "org.seventyfiveohmantenna.pvcpipe$debugSuffix.$testPackageSuffix.download-delete"
        if (restoreFixture) {
            testApplicationId = "org.seventyfiveohmantenna.pvcpipe.debug.restorefixture"
        }
    }

    val releaseSigningConfig = releaseSigningProperties?.let { properties ->
        signingConfigs.create("release") {
            fun requiredProperty(name: String): String =
                requireNotNull(properties.getProperty(name)?.takeIf { it.isNotBlank() }) {
                    "Missing $name in release signing properties"
                }

            storeFile = file(requiredProperty("storeFile"))
            storeType = "PKCS12"
            storePassword = requiredProperty("storePassword")
            keyAlias = requiredProperty("keyAlias")
            keyPassword = requiredProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true

            applicationIdSuffix = debugSuffix
            resValue(
                "string", "app_name",
                if (debugVerificationId == null) "PVCPipe Debug" else "PVCPipe Verification"
            )
        }

        release {
            releaseSigningConfig?.let { signingConfig = it }
            System.getProperty("packageSuffix")?.let { suffix ->
                applicationIdSuffix = suffix
                resValue("string", "app_name", "PVCPipe $suffix")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }


    lint {
        lintConfig = file("lint.xml")
        abortOnError = true
    }

    compileOptions {
        // Flag to enable support for the new language APIs
        isCoreLibraryDesugaringEnabled = true
        encoding = "utf-8"
    }

    sourceSets {
        getByName("test") {
            java.directories += "$projectDir/src/testShared/java"
            resources.directories += "$projectDir/schemas"
        }
        getByName("androidTest") {
            java.directories += "$projectDir/src/testShared/java"
            assets.directories += "$projectDir/schemas"
            assets.directories += "$projectDir/src/test/resources/legacy"
        }
    }

    androidResources {
        generateLocaleConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Release Robolectric sandboxes and native graphics between serial test batches.
            it.forkEvery = 50
            it.dependsOn(syncRobolectricSdks)
            it.inputs.dir(robolectricSdkDirectory)
            it.systemProperty("robolectric.dependency.dir", robolectricSdkDirectory.get().asFile.absolutePath)
            it.systemProperty("robolectric.offline", "true")
            // Robolectric API 36 intercepts FileDescriptor through the JDK SharedSecrets API.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
        }
    }

    buildFeatures {
        compose = true
        viewBinding = true
        buildConfig = true
        resValues = true
    }

    packaging {
        jniLibs {
            // PvcFromHlsRemuxer executes libffmpeg.so from nativeLibraryDir rather than a
            // writable app-data directory. Legacy packaging requests an extracted library;
            // the remuxer cannot execute the binary directly from inside the APK.
            useLegacyPackaging = true
        }
        resources {
            // Exclude dependency metadata that is not needed in the APK.
            excludes += setOf(
                "META-INF/README.md",
                "META-INF/CHANGES",
                "META-INF/COPYRIGHT" // "COPYRIGHT" belongs to RxJava...
            )
        }
    }
}

roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/screenshots"))
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}


// Custom dependency configuration for ktlint
val ktlint = configurations.create("ktlint")

// https://checkstyle.org/#JRE_and_JDK
tasks.withType<Checkstyle>().configureEach {
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

checkstyle {
    configDirectory = rootProject.file("checkstyle")
    isIgnoreFailures = false
    isShowViolations = true
    toolVersion = libs.versions.checkstyle.get()
}

tasks.register<Checkstyle>("runCheckstyle") {
    source("src")
    include("**/*.java")
    exclude("**/gen/**")
    exclude("**/R.java")
    exclude("**/BuildConfig.java")

    classpath = configurations.getByName("checkstyle")

    isShowViolations = true

    reports {
        xml.required = true
        html.required = true
    }
}

val outputDir = project.layout.buildDirectory.dir("reports/ktlint/")
val kotlinSourceDirectories = listOf("src", "../data/src", "../design/src", "../domain/src", "../ui/src")
val inputFiles = files(kotlinSourceDirectories.map { fileTree(it) { include("**/*.kt") } })
val kotlinSourceGlobs = kotlinSourceDirectories.map { "$it/**/*.kt" }

tasks.register<JavaExec>("runKtlint") {
    inputs.files(inputFiles)
    outputs.dir(outputDir)
    mainClass.set("com.pinterest.ktlint.Main")
    classpath = ktlint
    args = listOf("--editorconfig=../.editorconfig") + kotlinSourceGlobs
    jvmArgs = listOf("--add-opens", "java.base/java.lang=ALL-UNNAMED")
}

tasks.register<JavaExec>("formatKtlint") {
    inputs.files(inputFiles)
    outputs.dir(outputDir)
    mainClass.set("com.pinterest.ktlint.Main")
    classpath = ktlint
    args = listOf("--editorconfig=../.editorconfig", "-F") + kotlinSourceGlobs
    jvmArgs = listOf("--add-opens", "java.base/java.lang=ALL-UNNAMED")
}

tasks.register<CheckDependenciesOrder>("checkDependenciesOrder") {
    tomlFile = layout.projectDirectory.file("../gradle/libs.versions.toml")
}


dependencies {
    implementation(project(":data"))
    implementation(project(":design"))
    implementation(project(":domain"))
    implementation(project(":ui"))
    implementation(libs.androidx.compose.ui)
    implementation(libs.kotlinx.coroutines.android)

    /** Desugaring **/
    coreLibraryDesugaring(libs.android.desugar)

    /** NewPipe libraries **/
    implementation(libs.newpipe.nanojson)
    implementation(libs.pvcpipe.extractor)

    /** Static analysis **/
    checkstyle(libs.puppycrawl.checkstyle)
    ktlint(libs.pinterest.ktlint)

    /** AndroidX **/
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.cardview)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.livedata)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.database)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.extractor)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.rxjava3)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.work.rxjava3)
    implementation(libs.google.android.material)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.window)

    // Coroutines interop
    implementation(libs.kotlinx.coroutines.rx3)

    // Kotlinx Serialization
    implementation(libs.kotlinx.serialization.json)

    /** Third-party libraries **/

    // Collections and concurrent utilities
    implementation(libs.guava.android)

    // HTML parser
    implementation(libs.jsoup)

    // HTTP client
    implementation(libs.squareup.okhttp)

    // Media player

    // FCast protocol, including authenticated v4 receivers and legacy v2/v3 receivers
    implementation(libs.fcast.sender.sdk)

    // Manager for complex RecyclerView layouts
    implementation(libs.lisawray.groupie.core)
    implementation(libs.lisawray.groupie.viewbinding)

    // Image loading
    implementation(libs.coil.core)
    implementation(libs.coil.network.okhttp)

    // Markdown library for Android
    implementation(libs.noties.markwon.core)
    implementation(libs.noties.markwon.linkify)

    // Crash reporting
    implementation(libs.acra.core)
    compileOnly(libs.google.autoservice.annotations)
    ksp(libs.zacsweers.autoservice.compiler)

    // Properly restarting
    implementation(libs.jakewharton.phoenix)

    // Reactive extensions for Java VM
    implementation(libs.reactivex.rxjava)
    implementation(libs.reactivex.rxandroid)

    // Date and time formatting
    implementation(libs.ocpsoft.prettytime)

    /** Debugging **/
    // Memory leak detection
    debugImplementation(libs.squareup.leakcanary.watcher)
    debugImplementation(libs.squareup.leakcanary.plumber)
    debugImplementation(libs.squareup.leakcanary.core)

    /** Testing **/
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi.android) {
        // View capture needs Roborazzi's Android API. Its Compose artifact supplies Espresso at test runtime.
        exclude(group = "androidx.test.espresso", module = "espresso-core")
    }
    testImplementation(libs.roborazzi.compose)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.assertj.core)

    /** PVCPipe libraries **/
    // JavaNetCookieJar adapts the Rumble-only response-cookie policy in PvcCookieManager.
    implementation(libs.squareup.okhttp.urlconnection)
    // HLS parsing, downloading and remuxing shared by supported services
    implementation(libs.evermind.hlsdownloader)
    // Pinned minimal FFmpeg with MPEG-TS and MOV/MP4 input; see libs/README.md.
    implementation(files("libs/slimhls-converter-7e7f373dbf-mov-aac.aar"))
    // Logcat toolkit
    implementation(libs.evermind.logcattoolkit)
    // Cloudflare challenge helper
    implementation(libs.evermind.challengefloatsaway)

    constraints {
        add("checkstyle", libs.guava.jre) {
            because("CVE-2026-102554")
        }
        add("ksp", libs.guava.jre) {
            because("CVE-2026-102554")
        }
        add("ktlint", "ch.qos.logback:logback-classic:1.6.7") {
            because("Logback core security fixes")
        }

        // No app API use; retain the pin for legacy-support-core-utils' transitive dependency.
        implementation(libs.androidx.localbroadcastmanager)
        // Transitive libraries the app uses. coil-compose used to raise them to these versions;
        // the pins keep them there now that it is gone.
        implementation(libs.androidx.collection)
        implementation(libs.androidx.collection.ktx)
        implementation(libs.androidx.emoji2)
        implementation(libs.androidx.emoji2.views.helper)
        implementation(libs.androidx.savedstate)
        implementation(libs.androidx.savedstate.ktx)
    }
}
