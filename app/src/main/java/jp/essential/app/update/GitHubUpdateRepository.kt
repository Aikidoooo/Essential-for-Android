package jp.essential.app.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import jp.essential.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal data class AppRelease(
    val version: String,
    val notes: String,
    val url: String,
    val size: Long,
    val digest: String?,
    val isBeta: Boolean = false,
)

internal interface AppUpdateRepository {
    val apk: File
    suspend fun latest(includeBeta: Boolean = false): AppRelease?
    suspend fun installedReleaseNotes(): String
    suspend fun download(release: AppRelease, progress: (Float) -> Unit): File
}

internal class GitHubUpdateRepository(private val context: Context) : AppUpdateRepository {
    private val directory get() = File(context.noBackupFilesDir, "app-update").apply { mkdirs() }
    private val preferences get() = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    override val apk get() = File(directory, "update.apk")

    /** 更新完了通知がプロセス終了で失われても、次回起動時に古いAPKを回収する。 */
    fun cleanupAfterAppStart(nowMillis: Long = System.currentTimeMillis()): Long {
        var reclaimedBytes = 0L
        directory.listFiles().orEmpty().filter { it.name != apk.name }.forEach { file ->
            reclaimedBytes += file.sizeRecursively()
            file.deleteRecursively()
        }
        val shouldDelete = apk.exists() && UpdateStoragePolicy.shouldDeleteDownloadedApk(
            targetVersion = preferences.getString(KEY_TARGET_VERSION, null),
            sourceVersionCode = preferences.getLong(KEY_SOURCE_VERSION_CODE, -1L),
            downloadedAtMillis = preferences.getLong(KEY_DOWNLOADED_AT, -1L),
            currentVersionName = BuildConfig.VERSION_NAME.removeSuffix("-debug"),
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            nowMillis = nowMillis,
        )
        if (shouldDelete) reclaimedBytes += discardDownloadedApk()
        return reclaimedBytes
    }

    /** 外部からの更新でも、アプリを開く前に更新用コピーを回収する。 */
    fun cleanupAfterPackageReplacement(): Long {
        var reclaimed = discardDownloadedApk()
        directory.listFiles().orEmpty().forEach { file ->
            val bytes = file.sizeRecursively()
            if (file.deleteRecursively()) reclaimed += bytes
        }
        if (directory.list().isNullOrEmpty()) directory.delete()
        return reclaimed
    }

    /** PackageInstallerへコピー済みの元APKと管理情報を直ちに削除する。 */
    fun discardDownloadedApk(): Long {
        val bytes = apk.sizeRecursively()
        if (apk.exists() && !apk.delete()) return 0L
        preferences.edit()
            .remove(KEY_TARGET_VERSION)
            .remove(KEY_SOURCE_VERSION_CODE)
            .remove(KEY_DOWNLOADED_AT)
            .apply()
        if (directory.list().isNullOrEmpty()) directory.delete()
        return bytes
    }

    override suspend fun latest(includeBeta: Boolean): AppRelease? = withContext(Dispatchers.IO) {
        val repository = BuildConfig.UPDATE_REPOSITORY
        require(repository.isNotBlank()) { "配信リポジトリが未設定です" }
        val currentVersion = BuildConfig.VERSION_NAME.removeSuffix("-debug")

        if (includeBeta) {
            // ベータ検知オン時は、正式版とベータ版の両方を含めて最も新しいバージョンを対象にする。
            // （旧実装では prerelease / β 以外を除外していたため、β版利用者が次の正式版を受け取れなかった。）
            val connection = connection("https://api.github.com/repos/$repository/releases?per_page=25")
            val array = try {
                require(connection.responseCode == 200) { "ベータ版の更新確認に失敗しました（HTTP ${connection.responseCode}）" }
                val bytes = connection.inputStream.use { it.readBytesLimited(4 * 1024 * 1024) }
                JSONArray(String(bytes, Charsets.UTF_8))
            } finally { connection.disconnect() }

            val bestRelease = (0 until array.length())
                .map { array.getJSONObject(it) }
                .filter { !it.optBoolean("draft") }
                .mapNotNull { json ->
                    val tag = json.optString("tag_name")
                    val parsed = runCatching { UpdatePolicy.parseVersion(tag, allowBeta = true) }.getOrNull()
                        ?: return@mapNotNull null
                    parsed to json
                }
                .maxByOrNull { it.first }
                ?: return@withContext null

            val (parsedVersion, json) = bestRelease
            val currentParsed = runCatching { UpdatePolicy.parseVersion(currentVersion, allowBeta = true) }.getOrNull()
            if (currentParsed != null && parsedVersion <= currentParsed) return@withContext null
            val releaseIsBeta = parsedVersion.isBeta || json.optBoolean("prerelease")
            return@withContext releaseFromJson(
                json = json,
                repository = repository,
                displayVersion = parsedVersion.toDisplayString(),
                isBeta = releaseIsBeta,
            )
        }

        // 通常チャンネルはこれまで通り安定版（/releases/latest）のみを対象にする。
        val connection = connection("https://api.github.com/repos/$repository/releases/latest")
        val json = try {
            require(connection.responseCode == 200) { "更新確認に失敗しました（HTTP ${connection.responseCode}）。公開Releaseと通信状態を確認してください" }
            val bytes = connection.inputStream.use { it.readBytesLimited(2 * 1024 * 1024) }
            JSONObject(String(bytes, Charsets.UTF_8))
        } finally { connection.disconnect() }
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return@withContext null
        val version = json.getString("tag_name").removePrefix("v")
        if (!UpdatePolicy.isNewer(version, currentVersion, allowBeta = false)) return@withContext null
        releaseFromJson(json = json, repository = repository, displayVersion = version, isBeta = false)
    }

    private fun releaseFromJson(
        json: JSONObject,
        repository: String,
        displayVersion: String,
        isBeta: Boolean,
    ): AppRelease {
        val assets = json.getJSONArray("assets")
        val entries = (0 until assets.length()).map { assets.getJSONObject(it) }
        val selected = UpdatePolicy.chooseAsset(
            names = entries.map { it.getString("name") },
            abis = Build.SUPPORTED_ABIS.toList(),
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
        )
            ?: error("この端末に対応するrelease APKがありません")
        val asset = entries.single { it.getString("name") == selected }
        val url = asset.getString("browser_download_url")
        UpdatePolicy.validateAssetUrl(url, repository)
        val size = asset.getLong("size")
        require(size in 1..1_073_741_824L) { "APKのサイズが不正です" }
        val digest = asset.optString("digest").takeIf { it.isNotBlank() && it != "null" }
        require(digest == null || digest.matches(Regex("sha256:[a-fA-F0-9]{64}"))) { "ハッシュ形式が不正です" }
        return AppRelease(displayVersion, json.optString("body").take(40_000), url, size, digest?.substringAfter(':'), isBeta = isBeta)
    }

    /** 使用中のバージョンに対応する公開Releaseの詳細を取得する。 */
    override suspend fun installedReleaseNotes(): String = withContext(Dispatchers.IO) {
        val version = BuildConfig.VERSION_NAME.removeSuffix("-debug")
        val candidates = buildList {
            add("v$version")
            val parsed = runCatching { UpdatePolicy.parseVersion(version, allowBeta = true) }.getOrNull()
            if (parsed?.isBeta == true) {
                add("v${parsed.major}.${parsed.minor}.${parsed.patch}.beta${parsed.beta}")
                add("v${parsed.major}.${parsed.minor}.${parsed.patch}-beta.${parsed.beta}")
                add("v${parsed.major}.${parsed.minor}.${parsed.patch}.β${parsed.beta}")
            }
        }.distinct()
        var lastStatus = 404
        for (tag in candidates) {
            val connection = connection("https://api.github.com/repos/${BuildConfig.UPDATE_REPOSITORY}/releases/tags/$tag")
            try {
                lastStatus = connection.responseCode
                if (lastStatus == 200) {
                    val bytes = connection.inputStream.use { it.readBytesLimited(2 * 1024 * 1024) }
                    return@withContext JSONObject(String(bytes, Charsets.UTF_8)).optString("body").take(40_000)
                }
            } finally { connection.disconnect() }
        }
        error("使用中バージョンの更新詳細を取得できませんでした（HTTP $lastStatus）")
    }

    override suspend fun download(release: AppRelease, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val part = File(directory, "update.part")
        try {
            discardDownloadedApk()
            require(directory.usableSpace > release.size + 32L * 1024 * 1024) { "保存領域が不足しています" }
            val connection = connection(release.url)
            try {
                require(connection.responseCode == 200) { "ダウンロードに失敗しました（HTTP ${connection.responseCode}）" }
                val hash = MessageDigest.getInstance("SHA-256")
                var count = 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            count += read
                            require(count <= release.size) { "APKのサイズが一致しません" }
                            output.write(buffer, 0, read)
                            hash.update(buffer, 0, read)
                            val percent = (count * 100 / release.size).toInt()
                            if (percent != lastPercent) { progress(count.toFloat() / release.size); lastPercent = percent }
                        }
                    }
                }
                require(count == release.size) { "ダウンロードが途中で終了しました" }
                val actual = hash.digest().joinToString("") { "%02x".format(it) }
                UpdatePolicy.verifyDigest(actual, release.digest)
                validateApk(part, release.version)
                apk.delete()
                check(part.renameTo(apk)) { "APKを保存できませんでした" }
                preferences.edit()
                    .putString(KEY_TARGET_VERSION, release.version)
                    .putLong(KEY_SOURCE_VERSION_CODE, BuildConfig.VERSION_CODE.toLong())
                    .putLong(KEY_DOWNLOADED_AT, System.currentTimeMillis())
                    .apply()
                apk
            } finally { connection.disconnect() }
        } finally { part.delete() }
    }

    @Suppress("DEPRECATION")
    fun validateApk(file: File, version: String? = null) {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val incoming = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("APKを解析できません")
        val installed = manager.getPackageInfo(context.packageName, flags)
        require(incoming.packageName == context.packageName) { "applicationIdが一致しません" }
        require(PackageInfoCompat.getLongVersionCode(incoming) > PackageInfoCompat.getLongVersionCode(installed)) { "versionCodeが新しくありません" }
        if (version != null) {
            val expectedDisplay = UpdatePolicy.displayVersion(version)
            val incomingDisplay = UpdatePolicy.displayVersion(incoming.versionName.orEmpty())
            require(incomingDisplay == expectedDisplay) { "ReleaseとAPKのバージョンが一致しません" }
        }
        require((incoming.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) <= Build.VERSION.SDK_INT) { "このAndroidバージョンには対応していません" }
        fun certificates(info: android.content.pm.PackageInfo): Set<String> =
            (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
                .orEmpty().map { signature -> MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
        val current = certificates(installed)
        require(current.isNotEmpty() && current == certificates(incoming)) { "署名が一致しません。現在のアプリと同じ署名鍵が必要です" }
    }

    private fun connection(initial: String): HttpURLConnection {
        var url = URL(initial)
        repeat(6) {
            require(url.protocol == "https" && url.host in setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")) { "許可されていない配信ホストです" }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Essential/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", if (url.host == "api.github.com") "application/vnd.github+json" else "application/octet-stream")
            }
            val status = try { connection.responseCode } catch (error: Exception) { connection.disconnect(); throw error }
            if (status !in listOf(301, 302, 303, 307, 308)) return connection
            val next = connection.getHeaderField("Location")
            connection.disconnect()
            require(next != null) { "配信先への転送が不正です" }
            url = URL(url, next)
        }
        error("配信先への転送回数が多すぎます")
    }

    private fun File.sizeRecursively(): Long = when {
        !exists() -> 0L
        isFile -> length()
        else -> listFiles().orEmpty().sumOf { it.sizeRecursively() }
    }

    private companion object {
        const val KEY_TARGET_VERSION = "download_target_version"
        const val KEY_SOURCE_VERSION_CODE = "download_source_version_code"
        const val KEY_DOWNLOADED_AT = "downloaded_at"
    }
}

private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        require(output.size() + read <= limit) { "更新情報が大きすぎます" }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
