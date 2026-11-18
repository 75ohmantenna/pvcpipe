/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven(url = "https://jitpack.io")
            }
            filter {
                includeModule("com.github.evermind-zz", "hlsdownloader")
                includeModule("com.github.TeamNewPipe", "nanojson")
            }
        }
    }
}
include("extractor", "timeago-generator")
rootProject.name = "NewPipeExtractor"
