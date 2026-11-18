# Phase 2 JitPack verification

On 2026-11-18, fresh HTTPS responses from JitPack matched the existing Gradle cache byte-for-byte for the six directly declared runtime binaries. All seven binaries, including the transitive Cloudflare-Bypass AAR, matched their separately downloaded JitPack SHA-1 sidecars. For the six Gradle publications, the binary also matched the SHA-256 in both API and runtime variants of the published Gradle module metadata. JitPack returned HTTP 404 for all seven binary `.sha256` and `.asc` sidecars. The source references below independently identify the commits that JitPack reports building. The checksums identify the binaries served by JitPack, and the nanojson check below reproduces its class contents.

| Exact coordinate | JitPack build and GitHub source | License at the source commit |
| --- | --- | --- |
| `com.github.evermind-zz:Cloudflare-Bypass:c4264c53e3` via challengeFloatsAway | [JitPack build](https://jitpack.io/api/builds/com.github.evermind-zz/Cloudflare-Bypass/c4264c53e3), [`c4264c53e34215a0ed31bf898a61f5e995426402`](https://github.com/evermind-zz/Cloudflare-Bypass/commit/c4264c53e34215a0ed31bf898a61f5e995426402), unsigned source commit | MIT |
| `com.github.evermind-zz:challengeFloatsAway:1.1.1` | [JitPack build](https://jitpack.io/api/builds/com.github.evermind-zz/challengeFloatsAway/1.1.1), [`65e719875c3ca585f21110730b700b646cc6d863`](https://github.com/evermind-zz/challengeFloatsAway/commit/65e719875c3ca585f21110730b700b646cc6d863) | GPL v3 |
| `com.github.evermind-zz:hlsdownloader:1.0.0` | [JitPack build](https://jitpack.io/api/builds/com.github.evermind-zz/hlsdownloader/1.0.0), [`f79e5e3b8c140db0958aeec6799fe768a5f0a1f1`](https://github.com/evermind-zz/HlsDownloader/commit/f79e5e3b8c140db0958aeec6799fe768a5f0a1f1) | GPL v3 |
| `com.github.evermind-zz:logcat-toolkit:1.0.0` | [JitPack build](https://jitpack.io/api/builds/com.github.evermind-zz/logcat-toolkit/1.0.0), [`ecd74a687069f39bc7a6aec116255772351c0152`](https://github.com/evermind-zz/logcat-toolkit/commit/ecd74a687069f39bc7a6aec116255772351c0152) | Apache License 2.0 |
| `com.github.lisawray.groupie:groupie:2.10.1` and `com.github.lisawray.groupie:groupie-viewbinding:2.10.1` | [JitPack build](https://jitpack.io/api/builds/com.github.lisawray/groupie/2.10.1), [`1c84c1ad76276e13de6276caa58982c24b73e026`](https://github.com/lisawray/groupie/commit/1c84c1ad76276e13de6276caa58982c24b73e026) | MIT |
| `com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996` | [JitPack build](https://jitpack.io/api/builds/com.github.TeamNewPipe/nanojson/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996), [`e9d656ddb49a412a5a0a5d5ef20ca7ef09549996`](https://github.com/TeamNewPipe/nanojson/commit/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996), GitHub verified the commit signature | Apache License 2.0 in the Java source headers |

The archives and the five AARs' nested `classes.jar` files contained no `.so` or `.js` entries. There were no other nested JARs in the seven archives.

## Binary digests

The coordinates above map to standard Maven paths under `https://jitpack.io/`. Append `.sha1` to the binary URL for the SHA-1 column, or replace the binary extension with `.module` for the published SHA-256 where available.

| File | Published and computed SHA-1 | Computed SHA-256 |
| --- | --- | --- |
| `Cloudflare-Bypass-c4264c53e3.aar` | `569fb9c461ebc9c5ee7dd046086d74ad3cdaa6f1` | `13eb3573fc895000fb9c1fc867bcf53451c7221c685b53d59dd577336b7851ef` |
| `challengeFloatsAway-1.1.1.aar` | `7cd379f75ede723226f9fd085c2f75187c9df64f` | `677ec0b9ddb688cf89c749747f4201526118cd18caa164dbb624a5acf2e51629` |
| `groupie-2.10.1.aar` | `519957283b834c8dc001e82d0702e8641492f779` | `5157fe316e3cd5613982963dc71b9e424a990c5452ada51d5a7de77eda0be4b7` |
| `groupie-viewbinding-2.10.1.aar` | `7cbd55e7d80d8e6a2bc58d1f261d337b0c9c1958` | `eed4f9ec979678c3849db1d8aa6e1ae127b8260c350142ae1840c9eb864e7a4e` |
| `hlsdownloader-1.0.0.jar` | `4819b4684d92496b09137d2968b585e2babf43d6` | `f000422b880c503a3f18a01334bf0e0880d37ff311de5fca98f7438ff0f4acbe` |
| `logcat-toolkit-1.0.0.aar` | `5c3363c264bbb1788ced6b6fa55cc7cf531e0949` | `4ca9d2f66e0939e2209c6225c03d34e83da85038090f994c3f44a224181194a6` |
| `nanojson-e9d656ddb49a412a5a0a5d5ef20ca7ef09549996.jar` | `c149dc0ba5a55ba972e1420a2b641505f71d533a` | `d495881a322b3c72e5d43284afd7d7021520028ca8b7c6ba861e3fd8d90614d5` |

## Cloudflare-Bypass transitive publication

The challengeFloatsAway 1.1.1 POM and runtime module metadata both declare this exact dependency. Cloudflare-Bypass's own POM and release variant metadata list WebKit 1.12.0, Kotlin stdlib 2.0.20 and kotlinx-coroutines-android 1.9.0. None introduces an additional JitPack coordinate. The source commit contains the MIT license. The AAR and its one nested `classes.jar` contain no separately packaged native library or JavaScript file. The AAR was checked against the published digests and inspected as an archive.

| Metadata file | Published and computed SHA-1 | Computed SHA-256 |
| --- | --- | --- |
| `Cloudflare-Bypass-c4264c53e3.module` | `9a79fb0f71d7e86a5983e2049c7f48bd8fc7b3f7` | `9f0da815fc073cf3a52cfebfb6f3b21d1ceda10d7f8a0f2bb0bbbe13f987c8d4` |
| `Cloudflare-Bypass-c4264c53e3.pom` | `dd9ebce26bf75c09901a1befd69968bd8b221c80` | `53dc320f54ed0a8202e6cc421c8a4e1523c4b20aef93faed4ddc809e688e1fb5` |

The root Gradle verification metadata pins the AAR and `.module` SHA-256 values observed above. All 14 JitPack entries in the reviewed root XML and all four in the reviewed extractor XML matched the SHA-256 of their fresh responses. The cold graph uses Cloudflare-Bypass's `.module` metadata.

## Groupie metadata exceptions
Reviewer for the three exceptions below: Codex, during the Phase 2 dependency review.

Three served metadata files consistently differed from their JitPack SHA-1 sidecars, including after repeating the requests with an independent query parameter. The review below covers these exact responses and coordinates. It relies on source review of the publication model and on the fresh download. No byte-for-byte rebuild of either Groupie AAR or publication metadata was performed.

| Coordinate and file | Published SHA-1 sidecar | Served SHA-1 | Served SHA-256 |
| --- | --- | --- | --- |
| `com.github.lisawray.groupie:groupie:2.10.1` · `groupie-2.10.1.pom` | `b13e3945be825d6c5e6278f053b488dfbbf8fe53` | `612d5d9cd49cc863849736b510b570e3a366b4de` | `bc3734aa76e2b6d90d4edf0e4e7023ba885b9a28fb33045fac039554d1821127` |
| `com.github.lisawray.groupie:groupie:2.10.1` · `groupie-2.10.1.module` | `2e4fdcc727e39e8d3a5b5ee9a1caf140fab1f51d` | `29f8e63ce37e04df0e9c62d7e05a180326556c4b` | `e131ca9279bfaff8acfdbcd50d35f4949d17de2c31c22f04f2d023373a34d3d8` |
| `com.github.lisawray.groupie:groupie-viewbinding:2.10.1` · `groupie-viewbinding-2.10.1.module` | `a965527ce8c3134ec3a86bb44b375281564c8c93` | `a88f8493da968eb88efe4ecb5b7fd61440e2e659` | `637a91217fce73afcf84447a752e8bdcbd3fd5337cd76a079651b99d41b887dc` |

- For both libraries, the source publishes `components.release` as the exact requested coordinates. The Gradle wrapper pins 7.0.2, which matches the version reported in both served module files and the JitPack build log. Both module files identify the component as `com.github.lisawray:groupie:2.10.1`, including the viewbinding file. Both POMs identify their own requested coordinates. Each module file references its own AAR with the exact size, filename and digests matching the fresh download. [Gradle wrapper](https://github.com/lisawray/groupie/blob/1c84c1ad76276e13de6276caa58982c24b73e026/gradle/wrapper/gradle-wrapper.properties), [JitPack build log](https://jitpack.io/com/github/lisawray/groupie/2.10.1/build.log)
- The release API variants list no dependencies. The base runtime variant lists only `androidx.recyclerview:recyclerview:1.2.1`, matching the source `implementation` dependency. The viewbinding runtime variant lists Groupie 2.10.1 for `project(':library')`, RecyclerView 1.2.1 and `androidx.annotation:annotation:1.3.0`, all declared as `implementation`. Its View Binding 7.1.3 dependency is `compileOnly` with transitivity disabled. [Groupie publication](https://github.com/lisawray/groupie/blob/1c84c1ad76276e13de6276caa58982c24b73e026/library/build.gradle), [viewbinding publication](https://github.com/lisawray/groupie/blob/1c84c1ad76276e13de6276caa58982c24b73e026/library-viewbinding/build.gradle)
- The POMs include the matching runtime dependencies. Both publication scripts append dependency nodes without scope using Gradle's local dependency names, which accounts for the duplicate entries and the viewbinding POM's additional `library` dependency for the same Groupie project. The viewbinding POM matched its published SHA-1. [Groupie publication](https://github.com/lisawray/groupie/blob/1c84c1ad76276e13de6276caa58982c24b73e026/library/build.gradle), [viewbinding publication](https://github.com/lisawray/groupie/blob/1c84c1ad76276e13de6276caa58982c24b73e026/library-viewbinding/build.gradle)

## nanojson class reproduction

The JAR manifest identifies Java 8u292. The reviewed source POM targets Java 8 with debug output disabled. Using the [AdoptOpenJDK 8u292-b10 release](https://github.com/AdoptOpenJDK/openjdk8-binaries/releases/tag/jdk8u292-b10) Linux x64 archive, verified against its published SHA-256 `0949505fcf42a1765558048451bb2a22e84b3635b1a31dd6191780eeccaa4ada`, compile all `src/main/java` sources at the exact source commit with `javac -source 8 -target 8 -g:none -d compiled @sources.txt`, where `sources.txt` lists those Java files. The 19 resulting class paths and bytes exactly matched all class entries in the JitPack JAR. The embedded Maven POM matched the source `pom.xml` byte-for-byte. The JAR also contained its manifest and Maven properties. ZIP packaging was not reproduced. [Source POM](https://github.com/TeamNewPipe/nanojson/blob/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996/pom.xml)
