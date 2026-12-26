# LiteRT-LM native JNI & runtime reflection
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.signalengine.core.model.** { *; }
-keep,includedescriptorclasses class dev.signalengine.**$$serializer { *; }
-keepclassmembers class dev.signalengine.** {
    *** Companion;
}
-keepclasseswithmembers class dev.signalengine.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class kotlin.Metadata { *; }

# Room Database, Entities, DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class dev.signalengine.core.database.** { *; }

# Glance AppWidget Receiver & ActionCallbacks
-keep class dev.signalengine.feature.widget.** { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }
-keep class * extends androidx.glance.appwidget.action.ActionCallback { *; }

# WorkManager Workers
-keep class dev.signalengine.feature.ingestion.SyncCoroutineWorker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends androidx.work.ListenableWorker { *; }

# BroadcastReceivers
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class dev.signalengine.app.WidgetSyncTriggerReceiver { *; }
-keep class dev.signalengine.feature.ingestion.DigestNotificationActionReceiver { *; }

# Suppress warnings for optional reflective references in Jsoup, OkHttp, LiteRT, and Coroutines
-dontwarn org.jsoup.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
-dontwarn sun.misc.Unsafe
