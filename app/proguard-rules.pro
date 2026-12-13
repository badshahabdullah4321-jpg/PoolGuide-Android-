# Keep the application's public entry points and service components stable.
-keep class com.poolguide.app.** { *; }
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
