# ADS — règles R8/ProGuard.
# Le code ne fait aucun usage de réflexion sur nos propres classes ; on garde
# seulement ce qui est atteint par le système (composants déclarés au manifest)
# et les classes OkHttp éventuellement touchées par la sérialisation JSON.

# Composants Android : conservés car instanciés par le système.
-keep class com.jaivu.ads.guardian.AdsAdminReceiver { *; }
-keep class com.jaivu.ads.guardian.BootReceiver { *; }
-keep class com.jaivu.ads.guardian.PackageChangeReceiver { *; }
-keep class com.jaivu.ads.guardian.AliveReceiver { *; }
-keep class com.jaivu.ads.guardian.GuardianService { *; }
-keep class com.jaivu.ads.ui.MainActivity { *; }
-keep class com.jaivu.ads.provision.ProvisioningActivity { *; }

# DeviceAdminReceiver / Service / Activity : points d'entrée du framework.
-keepclassmembers class * extends android.app.admin.DeviceAdminReceiver { *; }
-keepclassmembers class * extends android.app.Service { *; }
-keepclassmembers class * extends android.app.Activity { *; }
-keepclassmembers class * extends android.content.BroadcastReceiver { *; }

# WorkManager instancie les Workers par leur nom de classe.
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# OkHttp : évite les avertissements sur les plateformes optionnelles.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ZXing core (génération QR locale).
-keep class com.google.zxing.** { *; }

# Pas de journaux sensibles : on retire les appels Log.v/Log.d en release.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}