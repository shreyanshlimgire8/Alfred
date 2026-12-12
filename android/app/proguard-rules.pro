# The app is small, so keep our own code intact (serialization, intents) and let R8 shrink libraries.
-keep class com.alfred.app.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# Optional dependencies referenced by libraries but not present on Android.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
