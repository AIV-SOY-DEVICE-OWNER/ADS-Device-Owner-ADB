plugins { id("com.android.library") }
android { namespace = "com.jaivu.design"; compileSdk = 35
  defaultConfig { minSdk = 26 } }
// Thème de base : parent Theme.AppCompat (Apache-2.0).
dependencies { implementation("androidx.appcompat:appcompat:1.7.1") }
