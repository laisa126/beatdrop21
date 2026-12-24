# Readable crash reports.
-keepattributes SourceFile,LineNumberTable,*Annotation*,InnerClasses,Signature
-renamesourcefileattribute SourceFile

# Backups, the queue and settings are stored as JSON through generated serializers.
-keepclassmembers class com.laisadevstudio.beatdrop.** { *** Companion; }
-keepclasseswithmembers class com.laisadevstudio.beatdrop.** { kotlinx.serialization.KSerializer serializer(...); }

# Optional TLS providers OkHttp looks for but the app does not ship.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
