# youtubedl-android + its reflection-based JSON mapping
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontwarn com.fasterxml.jackson.**
-dontwarn java.beans.**
-dontwarn org.apache.commons.io.**
-dontwarn javax.annotation.**

# youtubedl-android unpacks its libs with commons-compress, which builds zip extra fields reflectively
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# readable release stack traces
-keepattributes SourceFile,LineNumberTable

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
