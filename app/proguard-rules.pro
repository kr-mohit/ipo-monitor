-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.ipomonitor.app.data.database.entities.** { *; }
-keep class com.ipomonitor.app.workers.** { *; }

-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-dontwarn kotlinx.serialization.**
-dontwarn org.jsoup.nodes.**
