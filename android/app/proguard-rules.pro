# The app is small, so keep our own code intact (serialization, intents) and let R8 shrink libraries.
-keep class com.alfred.app.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# Keep line numbers so crash reports point at real lines.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# sherpa-onnx is called from native code by name, so its classes and fields must not be renamed or removed.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Optional dependencies referenced by libraries but not present on Android.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# commons-compress supports many archive formats through optional libraries; only bzip2 and tar are used.
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.tukaani.xz.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.naming.**
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
