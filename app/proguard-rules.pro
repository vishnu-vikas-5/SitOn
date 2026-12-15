# Keep StillOn serialization models & entities
-keepattributes *Annotation*,InnerClasses,Signature,Exceptions
-keep class com.stillon.app.data.** { *; }
-keep class com.stillon.app.domain.extract.** { *; }
-keep class com.stillon.app.notifications.** { *; }

# Keep kotlinx.serialization serializers
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keepclasseswithmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <methods>;
}

# Keep Room generated implementations and entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**

# Keep LiteRT-LM JNI bindings
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
