# https://developer.android.com/build/shrink-code

## Annotations stay readable at runtime, for libraries that look them up reflectively
-keepattributes *Annotation*

## Helps debug release versions
-dontobfuscate

# PlayerUiList uses Class.isInstance/Class.cast to select and retire UI components.
# Preserve subtype identity: merging MediaSessionPlayerUi into BackgroundPlayerUi
# otherwise removes the persistent session publisher when switching to video mode.
-keep,allowshrinking,allowobfuscation class * extends org.schabi.newpipe.player.ui.PlayerUi

## Rules for NewPipeExtractor
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
## Rules for Rhino's direct JavaScript API
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**
# Rules for jsoup
# Ignore intended-to-be-optional re2j classes - only needed if using re2j for jsoup regex
# jsoup safely falls back to JDK regex if re2j not on classpath, but has concrete re2j refs
# See https://github.com/jhy/jsoup/issues/2459 - may be resolved in future, then this may be removed
-dontwarn com.google.re2j.**

# ResourceBundle constructs PrettyTime locale bundles reflectively.
# PrettyTime's consumer rules keep the classes, but R8 also needs their constructors.
-keep class org.ocpsoft.prettytime.i18n.** extends java.util.ResourceBundle {
    public <init>();
}

# FCast sender-sdk bundles the JNA and UniFFI keep rules in its AAR consumer rules.

## See https://github.com/TeamNewPipe/NewPipe/pull/1441
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

# Checkpoints persist concrete postprocessing types. Keep their identities and
# the exact legacy wire shim; horizontal merging made old downloads unreadable.
-keep class us.shandian.giga.postprocessing.Postprocessing
-keep class * extends us.shandian.giga.postprocessing.Postprocessing
-keepclassmembers class us.shandian.giga.postprocessing.PendingDownloadCheckpoint$LegacyMerged {
    private java.lang.Object readResolve();
}

## For some reason NotificationModeConfigFragment wasn't kept (only referenced in a preference xml)
-keep class org.schabi.newpipe.settings.notifications.** { *; }

# Prevent R8 from stripping or renaming Protobuf internal fields
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

## Keep Kotlinx Serialization classes
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.schabi.newpipe.**$$serializer { *; }
-keepclassmembers class org.schabi.newpipe.** {
    *** Companion;
}
-keepclasseswithmembers class org.schabi.newpipe.** {
    kotlinx.serialization.KSerializer serializer(...);
}
