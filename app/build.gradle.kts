import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val updateRepository = providers.gradleProperty("UPDATE_REPOSITORY").orElse("").get()
// 共通アカウントの固定HTTPS origin（末尾スラッシュなし）。
val accountOrigin = providers.gradleProperty("ACCOUNT_ORIGIN")
    .orElse("https://essential-chat.abokadoon.workers.dev")
    .get()
    .trimEnd('/')
val accountUri = runCatching { URI(accountOrigin) }.getOrNull()
    ?: error("ACCOUNT_ORIGIN の URL 形式が不正です。")
require(
    accountUri.scheme?.equals("https", ignoreCase = true) == true &&
        !accountOrigin.contains(" ") &&
        accountUri.rawUserInfo == null &&
        !accountUri.host.isNullOrBlank() &&
        (accountUri.port == -1 || accountUri.port == 443) &&
        accountUri.rawPath.isNullOrEmpty() &&
        accountUri.rawQuery == null &&
        accountUri.rawFragment == null,
) {
    "ACCOUNT_ORIGIN はパス・クエリ・フラグメント・認証情報・独自ポートを含まない HTTPS オリジン（末尾 / なし）を指定してください。"
}
val accountHost: String = accountUri.host
    ?: error("ACCOUNT_ORIGIN からホスト名を抽出できません。")
// HyperOS向けの検証・配布はarm64に限定する。開発時に -PDEV_ABI=x86_64 等を指定すれば単一ABIのみ高速ビルド可能。
val hyperOsPackage = providers.gradleProperty("HYPEROS_PACKAGE").orElse("false").get().toBooleanStrict()
val devAbi = providers.gradleProperty("DEV_ABI").orNull?.trim()?.takeIf { it.isNotEmpty() }
val supportedAbis = when {
    hyperOsPackage -> listOf("arm64-v8a")
    devAbi != null -> listOf(devAbi)
    else -> listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
}
val singleAbiBuild = hyperOsPackage || devAbi != null
val filmSherpaRelease = providers.gradleProperty("filmSherpaRelease").orNull == "true"
val filmSherpaReleaseAcceptance = providers.gradleProperty("filmSherpaReleaseAcceptance").orNull == "true"
require(!filmSherpaReleaseAcceptance || filmSherpaRelease) { "字幕のRelease受入には filmSherpaRelease=true が必要です。" }
require(updateRepository.isEmpty() || updateRepository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))

android {
    namespace = "jp.essential.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "jp.essential.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 58
        versionName = "0.9.6-beta.1"
        buildConfigField("boolean", "IS_XIAOMI_PACKAGE", hyperOsPackage.toString())
        buildConfigField("String", "UPDATE_REPOSITORY", "\"$updateRepository\"")
        buildConfigField("String", "ACCOUNT_ORIGIN", "\"$accountOrigin\"")
        buildConfigField("String", "ACCOUNT_CLIENT_ID", "\"essential-android\"")
        buildConfigField("String", "ACCOUNT_REDIRECT_URI", "\"$accountOrigin/android/callback\"")
        manifestPlaceholders["accountHost"] = accountHost

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // universalなしのABI splitとndkフィルターはAGPで競合する。
            if (!singleAbiBuild) abiFilters += supportedAbis
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*supportedAbis.toTypedArray())
            isUniversalApk = !singleAbiBuild
        }
    }

    signingConfigs {
        create("distribution") {
            System.getenv("RELEASE_STORE_FILE")?.let { storeFile = file(it) }
            storePassword = System.getenv("RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug {
            val editorAcceptance = providers.gradleProperty("editorAcceptance").orNull == "true"
            // 配布署名済みアプリを消さず、Android Studioから共存実行できるようにする。
            applicationIdSuffix = if (editorAcceptance) {
                ".editoracceptance"
            } else {
                ".debug"
            }
            versionNameSuffix = "-debug"
            // 分離検証版がランチャー上で通常Debugと重複表示されないようにする。
            resValue("string", "app_name", if (editorAcceptance) "Essential Acceptance" else "Essential Debug")
        }
        release {
            if (filmSherpaReleaseAcceptance) {
                // 端末の配布版とデータを分けたまま、同じR8処理のReleaseを検証する。
                applicationIdSuffix = ".editorreleaseacceptance"
                signingConfig = signingConfigs.getByName("debug")
                proguardFiles("film-sherpa-acceptance.pro")
                testProguardFiles("film-sherpa-acceptance-test.pro")
            } else if (System.getenv("RELEASE_STORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("distribution")
            }
            // 配布版ではコードと未使用リソースの両方を縮小してAPKサイズを抑える。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    if (filmSherpaReleaseAcceptance) testBuildType = "release"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // 旧モデルのソースは保管し、APKへの同梱だけを除外する。
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:CVS:thumbs.db:picasa.ini:*~:*.onnx"
    }

    packaging {
        jniLibs {
            // Python実行環境は実ファイルを必要とするため、展開方式を維持する。
            useLegacyPackaging = true
            // 64bitではFFmpegKitを使用。未使用の旧FFmpegアーカイブだけを同梱から除く。
            excludes += setOf("**/arm64-v8a/libffmpeg.zip.so", "**/x86_64/libffmpeg.zip.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

}

providers.gradleProperty("filmCutoutModelFile").orNull?.let { path ->
    val model = rootProject.file(path)
    require(model.isFile && model.length() == 4_574_861L) { "U²-Netpの検証モデルを指定してください。" }
    val assetDirectory = layout.buildDirectory.dir("generated/filmCutoutModelAssets")
    val modelAssets = tasks.register<Sync>("prepareFilmCutoutModelAsset") {
        doFirst {
            // APKへ取り込む前に、端末で検証した重みと同一であることを確認する。
            val digest = MessageDigest.getInstance("SHA-256").digest(model.readBytes())
                .joinToString("") { "%02x".format(it) }
            require(digest == "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8") {
                "U²-Netpの検証モデルのSHA-256が一致しません。"
            }
        }
        from(model) {
            into("film-cutout-model")
            rename { "u2netp.onnx.bin" }
        }
        into(assetDirectory)
    }
    android.sourceSets.getByName("debug").assets.srcDir(assetDirectory)
    tasks.matching { it.name == "mergeDebugAssets" }.configureEach { dependsOn(modelAssets) }
}

dependencies {
    val sherpaAar = layout.buildDirectory.file("sherpa-onnx-2.0.1-private-ort.aar").get().asFile
    val jniDirectory = layout.buildDirectory.dir("film-sherpa-jni").get().asFile
    val availableAbis = supportedAbis.filter {
        jniDirectory.resolve("$it/libfilm_sherpa_segments.so").let { lib -> lib.isFile && lib.length() > 0 }
    }
    val modelDirectory = layout.buildDirectory.dir("sherpa-onnx-whisper-tiny").get().asFile
    val modelNames = setOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt")
    val modelFiles = modelDirectory.listFiles().orEmpty()
    val modelsReady = modelFiles.map { it.name }.toSet() == modelNames &&
        modelFiles.all { it.isFile && it.length() > 0 }
    val validationFlag = providers.gradleProperty("filmSherpaValidation").orNull
    // 準備済みの作業環境では通常Debugでも区間時刻付き字幕を有効にする。
    val autoDebugSpeech = validationFlag == null &&
        sherpaAar.isFile && sherpaAar.length() > 0 && availableAbis == supportedAbis && modelsReady
    val filmSherpaBuildTypes = buildList {
        if (autoDebugSpeech || validationFlag == "true") add("debug")
        if (filmSherpaRelease) add("release")
    }
    if (filmSherpaBuildTypes.isNotEmpty()) {
        require(sherpaAar.isFile && sherpaAar.length() > 0) { "先に scripts/prepare-film-sherpa-aar.ps1 を実行してください。" }
        for (buildType in filmSherpaBuildTypes) {
            add("${buildType}Implementation", files(sherpaAar))
            android.sourceSets.getByName(buildType).java.srcDir("src/filmSherpaValidation/java")
        }
        if (autoDebugSpeech || filmSherpaRelease || providers.gradleProperty("filmSherpaSegments").orNull == "true") {
            require(if (filmSherpaRelease) availableAbis == supportedAbis else availableAbis.isNotEmpty()) {
                "先に scripts/build-film-sherpa-segments.ps1 を実行してください。"
            }
            for (buildType in filmSherpaBuildTypes) {
                android.sourceSets.getByName(buildType).jniLibs.srcDir(jniDirectory)
            }
        }
        if (autoDebugSpeech || filmSherpaRelease || providers.gradleProperty("filmSherpaModelAssets").orNull == "true") {
            require(modelsReady) {
                "検証用のWhisper tinyモデル3ファイルを用意してください。"
            }
            val modelAssets = tasks.register<Sync>("prepareFilmSherpaModelAssets") {
                from(modelDirectory)
                into(layout.buildDirectory.dir("generated/filmSherpaModelAssets"))
                // ONNXの共通除外規則を維持し、字幕用モデルだけを収録する。
                rename { name -> if (name.endsWith(".onnx")) "$name.bin" else name }
            }
            for (buildType in filmSherpaBuildTypes) {
                android.sourceSets.getByName(buildType).assets.srcDir(files(modelAssets))
            }
        }
    }
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui:1.7.6")
    implementation("androidx.compose.ui:ui-tooling-preview:1.7.6")
    implementation("androidx.compose.animation:animation:1.7.6")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.camera:camera-core:1.5.3")
    implementation("androidx.camera:camera-camera2:1.5.3")
    implementation("androidx.camera:camera-lifecycle:1.5.3")
    implementation("androidx.camera:camera-view:1.5.3")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.google.mlkit:genai-prompt:1.0.0")

    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    implementation("com.arthenica:smart-exception-common:0.2.1")
    implementation("com.arthenica:smart-exception-java:0.2.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.30.0")

    debugImplementation("androidx.compose.ui:ui-tooling:1.7.6")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.7.6")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.7.6")
    // Android 17で削除されたInputManagerの内部APIを呼ばないテスト実装を使用する。
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
