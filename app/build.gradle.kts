import java.io.File
import java.net.URL
import java.security.MessageDigest

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
  namespace = "com.bchess"; compileSdk = 34
  defaultConfig {
    applicationId = "com.bchess"; minSdk = 26; targetSdk = 34; versionCode = 6; versionName = "6.0"
    ndk { abiFilters += "arm64-v8a" }
  }
  signingConfigs { getByName("debug") { storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
  androidResources { noCompress += "tflite" }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
  packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
}
dependencies {
  implementation("com.google.ai.edge.litert:litert:1.4.2")
  implementation("androidx.core:core-ktx:1.13.1")
  implementation("com.google.mlkit:text-recognition:16.0.1")
  implementation("androidx.activity:activity-ktx:1.9.1")
  implementation("com.github.bhlangonijr:chesslib:1.3.4")
}

// The board recognition model (MIT, see its LICENSE and NOTICE) is fetched once, at a fixed version, when the app is built.
val fetchModel by tasks.registering {
  val folder = file("src/main/assets")
  doLast {
    val base = "https://huggingface.co/PBatch23888/chesscam-mobilenetv4/resolve/e9527605d29524e0189413d609fb4646e123c9f6"
    val model = folder.resolve("pieces.tflite")
    val expected = "3cff3a3fb69d2143551b17987d9cfbed1716346e3dc3cbd4973644010e9adf3d"
    fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    folder.mkdirs()
    fun get(name: String, to: File) = URL("$base/$name").openStream().use { i -> to.outputStream().use { i.copyTo(it) } }
    if (!model.exists()) get("chesscam-mobilenetv4-320-v5-cal-fp16.tflite", model)
    if (sha(model) != expected) { model.delete(); error("The downloaded model does not match its checksum") }
    for (name in listOf("LICENSE", "NOTICE")) runCatching { get(name, folder.resolve("MODEL_$name.txt")) }
  }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchModel) }
