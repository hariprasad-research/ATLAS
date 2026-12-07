import groovy.json.JsonSlurper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.inject.Inject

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

    buildConfigField("int", "ATLAS_MANIFEST_VERSION", manifestInt("manifestVersion"))
    val buildCommitSha = providers.gradleProperty("atlasGitSha")
      .orElse(providers.environmentVariable("GITHUB_SHA"))
      .orElse("local-workspace")
      .get()
      .trim()
      .ifEmpty { "local-workspace" }
    buildConfigField(
      "String",
      "ATLAS_BUILD_COMMIT_SHA",
      "\"" + buildCommitSha.take(40).replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    )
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
        val llamaLibPath = System.getProperty("net.ladenthin.llama.lib.path")
          ?.takeIf { it.isNotBlank() }
          ?: file("/tmp/atlas-smoke/native").takeIf { File(it, "libjllama.so").exists() }?.absolutePath
        if (llamaLibPath != null) {
          test.systemProperty("net.ladenthin.llama.lib.path", llamaLibPath)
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

abstract class ProvisionSmolLm2ModelAssetTask : DefaultTask() {
  @get:InputFile
  abstract val manifestFile: RegularFileProperty

  @get:InputFile
  abstract val scriptFile: RegularFileProperty

  @get:Input
  abstract val repoRootPath: Property<String>

  @get:Input
  abstract val cacheDirPath: Property<String>

  @get:Input
  abstract val stageTarget: Property<String>

  @get:Input
  abstract val expectedSizeBytes: Property<Long>

  @get:Input
  abstract val expectedSha256: Property<String>

  @get:Input
  abstract val expectedGgufVersion: Property<Int>

  @get:Input
  abstract val oppositeStagedPath: Property<String>

  @get:OutputFile
  abstract val stagedOutputFile: RegularFileProperty

  @get:Inject
  abstract val execOperations: ExecOperations

  @TaskAction
  fun provisionAndVerify() {
    val script = scriptFile.get().asFile
    if (!script.exists()) {
      throw GradleException("Missing ATLAS model provisioning script: ${script.absolutePath}")
    }
    val oppositeFile = File(oppositeStagedPath.get())
    if (oppositeFile.exists()) {
      oppositeFile.delete()
    }
    val pythonBin = listOf("python3", "python").firstOrNull { candidate ->
      runCatching {
        execOperations.exec {
          commandLine(candidate, "--version")
          standardOutput = ByteArrayOutputStream()
          errorOutput = ByteArrayOutputStream()
          isIgnoreExitValue = true
        }.exitValue == 0
      }.getOrDefault(false)
    } ?: throw GradleException("python3 or python is required to provision and verify ATLAS SmolLM2 GGUF assets.")

    val stageFlag = if (stageTarget.get() == "pad") "--stage-pad" else "--stage-assets"
    val execRes = execOperations.exec {
      commandLine(
        pythonBin,
        script.absolutePath,
        "--repo-root", repoRootPath.get(),
        "--cache-dir", cacheDirPath.get(),
        "--extra-cache-dir", "/tmp/atlas-smoke",
        stageFlag
      )
      isIgnoreExitValue = true
    }
    if (execRes.exitValue != 0) {
      throw GradleException(
        "ATLAS SmolLM2 GGUF provisioning/verification failed (exit=${execRes.exitValue}). " +
          "Refusing to build an incomplete APK."
      )
    }

    val outFile = stagedOutputFile.get().asFile
    val expSize = expectedSizeBytes.get()
    if (!outFile.exists() || !outFile.isFile || outFile.length() != expSize) {
      outFile.delete()
      throw GradleException(
        "Staged GGUF missing or size mismatch at ${outFile.absolutePath}: " +
          "actual=${if (outFile.exists()) outFile.length() else -1L} != expected=$expSize"
      )
    }

    val headerBytes = ByteArray(24)
    outFile.inputStream().use { input ->
      var offset = 0
      while (offset < headerBytes.size) {
        val n = input.read(headerBytes, offset, headerBytes.size - offset)
        if (n <= 0) break
        offset += n
      }
      if (offset < 24) {
        outFile.delete()
        throw GradleException("Truncated GGUF header ($offset bytes) at ${outFile.absolutePath}")
      }
    }
    val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
    val magic = ByteArray(4)
    buf.get(magic)
    val version = buf.int
    val tensorCount = buf.long
    if (String(magic, Charsets.US_ASCII) != "GGUF" || version != expectedGgufVersion.get() || tensorCount <= 0L) {
      outFile.delete()
      throw GradleException(
        "Invalid GGUF header at ${outFile.absolutePath}: magic=${String(magic, Charsets.US_ASCII)}, " +
          "version=$version (expected=${expectedGgufVersion.get()}), tensors=$tensorCount"
      )
    }

    val actualSha = outFile.inputStream().use { input ->
      val digest = MessageDigest.getInstance("SHA-256")
      val buffer = ByteArray(1024 * 1024)
      var read: Int
      while (input.read(buffer).also { read = it } != -1) {
        digest.update(buffer, 0, read)
      }
      digest.digest().joinToString("") { "%02x".format(it) }
    }
    if (!actualSha.equals(expectedSha256.get(), ignoreCase = true)) {
      outFile.delete()
      throw GradleException(
        "Staged GGUF SHA-256 mismatch at ${outFile.absolutePath}: got $actualSha != expected ${expectedSha256.get()}"
      )
    }
  }
}

val atlasManifestFileForProvision = rootProject.file("config/atlas-model-manifest.json")
@Suppress("UNCHECKED_CAST")
val atlasManifestForProvision = JsonSlurper().parse(atlasManifestFileForProvision) as Map<String, Any?>
val usePadDelivery = providers.gradleProperty("enablePlayAssetDelivery")
  .map { it.equals("true", ignoreCase = true) }
  .orElse(false)
  .get()
val atlasAssetRelPath = atlasManifestForProvision["assetPath"].toString()
val atlasPadPackName = atlasManifestForProvision["playAssetPackName"].toString()
val atlasExpectedSizeBytes = (atlasManifestForProvision["fileSizeBytes"] as Number).toLong()
val atlasExpectedSha256 = atlasManifestForProvision["sha256"].toString()
val atlasExpectedGgufVer = (atlasManifestForProvision["ggufVersion"] as Number).toInt()
val atlasDefaultCacheDir = File(System.getProperty("user.home"), ".cache/atlas/models").absolutePath
val atlasModelCacheDir = providers.gradleProperty("atlasModelCacheDir")
  .map { it.trim() }
  .filter { it.isNotEmpty() }
  .orElse(atlasDefaultCacheDir)
val apkStagedModelFile = layout.projectDirectory.file("src/main/assets/$atlasAssetRelPath").asFile
val padStagedModelFile = rootProject.file("$atlasPadPackName/src/main/assets/$atlasAssetRelPath")

val provisionSmolLm2ModelAsset = tasks.register<ProvisionSmolLm2ModelAssetTask>("provisionSmolLm2ModelAsset") {
  group = "atlas"
  description = "Provisions, SHA-256 verifies, and stages the pinned SmolLM2 360M GGUF asset before APK packaging."
  manifestFile.set(atlasManifestFileForProvision)
  scriptFile.set(rootProject.file("scripts/provision_smollm2_model.py"))
  repoRootPath.set(rootProject.projectDir.absolutePath)
  cacheDirPath.set(atlasModelCacheDir)
  stageTarget.set(if (usePadDelivery) "pad" else "apk")
  expectedSizeBytes.set(atlasExpectedSizeBytes)
  expectedSha256.set(atlasExpectedSha256)
  expectedGgufVersion.set(atlasExpectedGgufVer)
  oppositeStagedPath.set(
    if (usePadDelivery) apkStagedModelFile.absolutePath else padStagedModelFile.absolutePath
  )
  stagedOutputFile.set(
    if (usePadDelivery) padStagedModelFile else apkStagedModelFile
  )
}

tasks.configureEach {
  if (
    name == "generateDebugAssets" ||
    name == "generateReleaseAssets" ||
    name == "mergeDebugAssets" ||
    name == "mergeReleaseAssets" ||
    name == "packageDebug" ||
    name == "packageRelease" ||
    name == "packageDebugBundle" ||
    name == "packageReleaseBundle" ||
    (usePadDelivery && name == "preBuild")
  ) {
    dependsOn(provisionSmolLm2ModelAsset)
  }
}

