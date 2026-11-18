/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

pluginManagement {
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
rootProject.name = "org.seventyfiveohmantenna.pvcpipe"

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven(url = "https://jitpack.io")
            }
            filter {
                includeModule("com.github.evermind-zz", "challengeFloatsAway")
                includeModule("com.github.evermind-zz", "Cloudflare-Bypass")
                includeModule("com.github.evermind-zz", "hlsdownloader")
                includeModule("com.github.evermind-zz", "logcat-toolkit")
                includeModule("com.github.lisawray.groupie", "groupie")
                includeModule("com.github.lisawray.groupie", "groupie-viewbinding")
                includeModule("com.github.TeamNewPipe", "nanojson")
            }
        }
    }
}
include(":app", ":domain", ":data", ":design", ":ui")

includeBuild("pvcpipe-extractor") {
    dependencySubstitution {
        substitute(module("com.github.75ohmantenna:pvcpipe-extractor"))
            .using(project(":extractor"))
    }
}
