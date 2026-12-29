plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
  namespace = "com.bchess"; compileSdk = 34
  defaultConfig {
    applicationId = "com.bchess"; minSdk = 26; targetSdk = 34; versionCode = 4; versionName = "4.0"
    ndk { abiFilters += "arm64-v8a" }
  }
  signingConfigs { getByName("debug") { storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
  packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
}
dependencies {
  implementation("androidx.activity:activity-ktx:1.9.1")
  implementation("com.github.bhlangonijr:chesslib:1.3.4")
}
