# Phase 2 Gradle dependency integrity

The November 18, 2026 Linux amd64 run used a disposable project copy and
Gradle user home with Gradle 9.9.1, a Java 25 daemon, and Java 21
compilation. Project and classpath locks cover the app, build logic, and
both extractor entry points. The composite build uses the outer
verification file. The standalone wrapper uses the extractor file.

## Resolution and provenance

- The final cold resolution covered all resolvable configurations reported
  by the app, `buildSrc`, extractor, and timeago generator. It ran
  `:app:processDebugResources`, staged Robolectric SDKs 34–36, and ran
  extractor protobuf generation. The standalone wrapper resolved its own
  graph and generated its own verification file in the same isolated cache.
- The first app scan exposed another JitPack module,
  `com.github.evermind-zz:Cloudflare-Bypass:c4264c53e3`, requested by
  `challengeFloatsAway`. The final settings route only the seven documented
  modules to JitPack, or the two needed by the standalone extractor.
  Both graphs resolved with Clojars removed. [JitPack review](2026-11-18-phase-2-jitpack.md)
- The root and extractor verification files pin 1,195 and 178 individual
  artifacts and metadata files, respectively. The source of every checksum
  is recorded in its XML entry. Matching publisher sidecars established
  most pins. The four Kotlin 1.9.20 JDK 7 and JDK 8 JARs and POMs verified
  against Kotlin Release signing subkey
  `6F538074CCEBF35F28AF9B066A0975F8B1127B83`. The matching Kotlin
  fingerprint is also recorded by AndroidX. The two emitted Groupie
  modules use the exact SHA-256 values from the documented source review.
  [AndroidX verification metadata](https://android.googlesource.com/platform/frameworks/support/+/2fffb96959cbf6dbeb0fbb7ccbf552ad9d7697fe/gradle/verification-metadata.xml)
  [JitPack review](2026-11-18-phase-2-jitpack.md)
- Gradle reused three local Maven SDK JARs after matching Central's remote
  checksums. Independent HTTPS downloads of all three JARs matched those
  bytes and the published SHA-256 values.
- The XML also pins the publisher-checked macOS and Windows AAPT2 JARs
  alongside Linux, and protoc for Linux amd64/arm64, macOS amd64/arm64
  and Windows amd64. The host tool executions recorded here ran on Linux
  amd64.

## Archive inventory

The debug and release runtime graphs contain native payloads in
`org.fcast:sender-sdk:0.6.1` and its JNA dependency
`net.java.dev.jna:jna:5.13.0`. The FCast AAR supplies
`libfcast_sender_sdk.so` for arm64-v8a, armeabi-v7a, x86, and x86_64.
The JNA AAR supplies `libjnidispatch.so` for those architectures and
contains legacy armeabi, mips, and mips64 entries. The app's license
screen includes FCast's MIT notice and JNA's Apache 2.0 and libffi notices.
The vendored converter is covered by its separate pinned checksum.
[FCast POM](https://repo.maven.apache.org/maven2/org/fcast/sender-sdk/0.6.1/sender-sdk-0.6.1.pom)
[JNA POM](https://repo.maven.apache.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.pom)
[App notices](../../app/src/main/java/org/schabi/newpipe/about/AboutActivity.kt)
[Converter recipe](../../app/libs/README.md)

The JavaScript files found in resolved dependency archives were in host
tools or Robolectric SDK inputs. The archive inspection included nested
JARs in runtime AARs. The host-test and build-tool locks also cover native
Conscrypt and Robolectric test libraries and Room's SQLite JDBC processor
dependency.

## Strict offline checks

Gradle resolved 17 external artifact configurations in strict mode
across app variants, JVM and instrumentation tests, Android lint, KSP,
desugaring, Checkstyle, ktlint, and the three staged Robolectric SDKs.
The same build succeeded for `:buildSrc:test`,
`:app:processDebugResources`, `:app:processReleaseResources`, and
`:app:mergeReleaseNativeLibs`. The release native merge produced 15
libraries matching the FCast, JNA, and converter inventory above.
The standalone wrapper passed `:extractor:forkCiTest` and
`:timeago-generator:assemble` in strict offline mode. The extractor
report lists 1,209 tests, with three skipped and zero failures or errors.

A probe replaced only the isolated cache's Checkstyle 14.4.0 JAR with a
copy containing an appended test marker. Strict offline Gradle rejected
the artifact when resolving `:app:checkstyle` and its report recorded
both digests.

| Checkstyle artifact | SHA-256 |
| --- | --- |
| Reviewed original | `a6e737092ce4e034b1cb9b975af41d7f16638dffbcc197e553b837a951ccb52c` |
| Modified copy | `d1777f1c5e05debe9dcd99f595f7a54cd3219b0a350c6fd29e35e7a9b3ce700e` |

The probe restored the original cache artifact and checked its SHA-256.
Strict offline resolution then passed for all 18 Checkstyle artifacts.

## Virgin cache and assembly follow-up

A Gradle bootstrap with empty dependency and Maven-local caches exposed
metadata read while resolving the buildscript classpaths. The additional
root pins cover the Coroutines 1.8.0 BOM POM, the Bouncy Castle 1.80.2
and JUnit 5.10.2 and 5.13.4 BOM module descriptors, and the Guava
33.7.2-jre parent POM. The Guava parent also applies to the standalone
extractor. The actual KSP task exposed its separately resolved
`symbol-processing-aa-embeddable:2.3.14` JAR and POM. The additional
pins matched their separately obtained Maven Central SHA-256 values.
The Coroutines BOM bytes fetched through the Plugin Portal matched
Central's published checksum.

With the new pins, another run starting with empty dependency and
Maven-local caches passed plugin and classpath verification, configured
the app and included extractor, and ran static tasks. Checkstyle found
two overlong lines in `NativeBrowserCallerActivity.java`. After wrapping
those lines, the repeat passed Checkstyle and reported Kotlin formatting
violations. The static checks had reached source analysis successfully.

A separate metadata-generation run completed `:app:assembleRelease`,
`:app:assembleDebugAndroidTest`, and `:app:assembleDebug`, including
release R8 and Android test compilation. Comparing the generated
coordinate, filename, and SHA-256 tuples with the reviewed root XML
produced an exact match across all 1,195 entries.
