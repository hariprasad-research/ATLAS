import groovy.json.JsonSlurper

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.mouse.kxqzy"
    minSdk = 28
    targetSdk = 36
    val baselineVersionCode = 1
    val baselineVersionName = "1.0"
    val resolvedVersionCode = providers.gradleProperty("atlasVersionCode")
      .map { raw ->
        val parsed = raw.trim().toIntOrNull()
        require(parsed != null && parsed >= baselineVersionCode) {
          "Invalid atlasVersionCode='$raw'; expected integer >= $baselineVersionCode"
        }
        parsed
      }
      .orElse(baselineVersionCode)
      .get()
    val resolvedVersionName = providers.gradleProperty("atlasVersionName")
      .map { raw ->
        val cleaned = raw.trim()
        require(cleaned.isNotEmpty()) { "Invalid blank atlasVersionName" }
        cleaned
      }
      .orElse(baselineVersionName)
      .get()

    versionCode = resolvedVersionCode
    versionName = resolvedVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    val atlasManifestFile = rootProject.file("config/atlas-model-manifest.json")
    @Suppress("UNCHECKED_CAST")
    val atlasManifest = JsonSlurper().parse(atlasManifestFile) as Map<String, Any?>
    fun manifestStr(key: String): String =
      "\"" + atlasManifest[key].toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    fun manifestLong(key: String): String = (atlasManifest[key] as Number).toLong().toString() + "L"
    fun manifestInt(key: String): String = (atlasManifest[key] as Number).toInt().toString()

    buildConfigField("String", "ATLAS_MODEL_ID", manifestStr("modelId"))
    buildConfigField("String", "ATLAS_MODEL_VERSION", manifestStr("modelVersion"))
    buildConfigField("String", "ATLAS_MODEL_NAME", manifestStr("name"))
    buildConfigField("String", "ATLAS_MODEL_DISPLAY_NAME", manifestStr("displayName"))
    buildConfigField("String", "ATLAS_MODEL_FAMILY", manifestStr("family"))
    buildConfigField("String", "ATLAS_MODEL_PARAMETER_COUNT", manifestStr("parameterCount"))
    buildConfigField("String", "ATLAS_MODEL_FILENAME", manifestStr("filename"))
    buildConfigField("String", "ATLAS_MODEL_ORIGINAL_FILENAME", manifestStr("originalFilename"))
    buildConfigField("String", "ATLAS_MODEL_ASSET_PATH", manifestStr("assetPath"))
    buildConfigField("String", "ATLAS_MODEL_REPO", manifestStr("sourceRepository"))
    buildConfigField("String", "ATLAS_MODEL_UPSTREAM_REPO", manifestStr("upstreamBaseRepository"))
    buildConfigField("String", "ATLAS_MODEL_COMMIT", manifestStr("immutableCommit"))
    buildConfigField("String", "ATLAS_MODEL_PINNED_URL", manifestStr("pinnedUrl"))
    buildConfigField("long", "ATLAS_MODEL_SIZE_BYTES", manifestLong("fileSizeBytes"))
    buildConfigField("String", "ATLAS_MODEL_SHA256", manifestStr("sha256"))
    buildConfigField("int", "ATLAS_MODEL_GGUF_VERSION", manifestInt("ggufVersion"))
    buildConfigField("String", "ATLAS_MODEL_ARCHITECTURE", manifestStr("architecture"))
    buildConfigField("String", "ATLAS_MODEL_QUANTIZATION", manifestStr("quantization"))
    buildConfigField("long", "ATLAS_MODEL_CONTEXT_LENGTH", manifestLong("contextLength"))
    buildConfigField("String", "ATLAS_MODEL_CHAT_TEMPLATE", manifestStr("chatTemplate"))
    buildConfigField("String", "ATLAS_MODEL_LICENSE", manifestStr("license"))
    buildConfigField("long", "ATLAS_MODEL_MIN_RAM_MB", manifestLong("minRamMb"))
    buildConfigField("long", "ATLAS_MODEL_STORAGE_MARGIN_BYTES", manifestLong("storageMarginBytes"))
    buildConfigField("String", "ATLAS_PAD_PACK_NAME", manifestStr("playAssetPackName"))
    buildConfigField("String", "ATLAS_PAD_DELIVERY_TYPE", manifestStr("playAssetPackDeliveryType"))
  }

  androidResources {
    noCompress += "gguf"
  }

  val enablePlayAssetDelivery = providers.gradleProperty("enablePlayAssetDelivery")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)
    .get()
  if (enablePlayAssetDelivery) {
    assetPacks += ":smollm2_model"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { test ->
        val candidates = listOf(
          file("${System.getProperty("user.home")}/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7"),
          file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        )
        val cachedSdkDir = candidates.firstOrNull { it.exists() }
        if (cachedSdkDir != null) {
          test.systemProperty("robolectric.offline", "true")
          test.systemProperty("robolectric.dependency.dir", cachedSdkDir.absolutePath)
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation("net.ladenthin:llama-android:5.1.0")
  implementation(libs.play.asset.delivery)
  // Unused KTX wrapper causes D8 invalid stack map warning (com.google.android.play.core.ktx.zzd)
  // implementation(libs.play.asset.delivery.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}
