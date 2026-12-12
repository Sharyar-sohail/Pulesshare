# Keep WebRTC, BouncyCastle, SQLCipher, NanoHTTPD, OSMDroid, Room, and Serialization
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
-keep class kotlinx.serialization.** { *; }
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-keepclassmembers class * {
    @androidx.room.ColumnInfo *;
    @androidx.room.PrimaryKey *;
}
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-dontwarn javax.naming.**
-dontwarn java.lang.management.**
