/* SPDX-License-Identifier: GPL-3.0-or-later */

plugins {
    `java-library`
    alias(libs.plugins.jetbrains.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(libs.junit)
}
