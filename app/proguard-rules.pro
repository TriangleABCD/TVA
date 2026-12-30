# TVA Android TV ProGuard / R8 keep rules
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# kotlinx.serialization
-keep,includedescriptorclasses class com.tva.core.model.**$$serializer { *; }
-keepclassmembers class com.tva.core.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.tva.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# QuickJS JNI bindings
-keep class com.dokar.quickjs.** { *; }

# NanoHTTPD
-keep class fi.iki.elonen.** { *; }

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**
