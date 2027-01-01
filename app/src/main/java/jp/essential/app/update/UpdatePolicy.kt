package jp.essential.app.update

import java.net.URI

/** 解析済みのバージョン（安定版とベータ版 `0.9.0.beta1` / `0.9.0-beta.1` / `0.9.0.β1` に対応）。 */
internal data class ParsedAppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val beta: Int? = null,
) : Comparable<ParsedAppVersion> {
    val isBeta: Boolean get() = beta != null

    /** 表示用の正規化文字列（ベータ版は常に `X.Y.Z.betaN` 表記）。 */
    fun toDisplayString(): String = if (beta != null) {
        "$major.$minor.$patch.beta$beta"
    } else {
        "$major.$minor.$patch"
    }

    override fun compareTo(other: ParsedAppVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        // 要件: 0.9.4 → 0.9.5 → 0.9.6.beta1 → 0.9.6.beta2 → 0.9.6.beta3 → 0.9.7 の順（旧 0.9.0 → 0.9.0.beta1 も互換維持）で新旧を判定する。
        return (beta ?: 0).compareTo(other.beta ?: 0)
    }
}

/** 配信バージョンの検証・比較・APK選定ポリシー。 */
internal object UpdatePolicy {
    private val stableRegex = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$")
    private val betaRegex = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.beta|\\.β|-beta\\.?)(\\d+)$", RegexOption.IGNORE_CASE)

    /** 安定版のみを厳密に解析する（不正な形式・プレリリースを拒否）。 */
    fun version(value: String): List<Int> {
        val match = stableRegex.matchEntire(value)
            ?: throw IllegalArgumentException("安定版のバージョン形式ではありません")
        return listOf(
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
            match.groupValues[3].toInt(),
        )
    }

    /** 安定版・ベータ版の両方を解析する。 */
    fun parseVersion(value: String, allowBeta: Boolean = true): ParsedAppVersion {
        val cleaned = value.trim().removeSuffix("-debug")
        stableRegex.matchEntire(cleaned)?.let { match ->
            return ParsedAppVersion(
                major = match.groupValues[1].toInt(),
                minor = match.groupValues[2].toInt(),
                patch = match.groupValues[3].toInt(),
                beta = null,
            )
        }
        if (allowBeta) {
            betaRegex.matchEntire(cleaned)?.let { match ->
                val betaNum = match.groupValues[4].toInt()
                require(betaNum >= 1) { "ベータ番号は1以上である必要があります" }
                return ParsedAppVersion(
                    major = match.groupValues[1].toInt(),
                    minor = match.groupValues[2].toInt(),
                    patch = match.groupValues[3].toInt(),
                    beta = betaNum,
                )
            }
        }
        throw IllegalArgumentException("対応していないバージョン形式です: $value")
    }

    /** バージョン文字列がベータ版表記かどうかを返す。 */
    fun isBetaVersion(value: String): Boolean =
        runCatching { parseVersion(value, allowBeta = true).isBeta }.getOrDefault(false)

    /** 表示用バージョン文字列（ベータ版は `0.9.0.beta1` 形式）へ整形する。 */
    fun displayVersion(value: String): String =
        runCatching { parseVersion(value, allowBeta = true).toDisplayString() }
            .getOrElse { value.removePrefix("v").removeSuffix("-debug") }

    /** `remote` が `current` より新しいか判定する（`allowBeta=false` のときは安定版限定）。 */
    fun isNewer(remote: String, current: String, allowBeta: Boolean = false): Boolean {
        val a = if (allowBeta) parseVersion(remote, allowBeta = true) else {
            val parts = version(remote)
            ParsedAppVersion(parts[0], parts[1], parts[2], null)
        }
        val b = parseVersion(current, allowBeta = true)
        return a > b
    }

    fun chooseAsset(
        names: List<String>,
        abis: List<String>,
        manufacturer: String = "",
        brand: String = "",
    ): String? {
        val apks = names.filter { it.endsWith(".apk") && !it.contains("debug", true) }
        val updateApks = apks.filter { it.contains("-UPDATE-", ignoreCase = true) }
        if (updateApks.isNotEmpty()) {
            val xiaomiOptimized = isXiaomiFamily(manufacturer, brand) && "arm64-v8a" in abis
            if (xiaomiOptimized) {
                updateApks.singleOrNull { it.endsWith("-UPDATE-XIAOMI-arm64-v8a.apk", ignoreCase = true) }
                    ?.let { return it }
            }
            // 端末の優先ABIに合わせ、他CPU向けライブラリを含まない更新を選ぶ。
            for (abi in abis) {
                updateApks.singleOrNull { it.endsWith("-UPDATE-ANDROID-$abi.apk", ignoreCase = true) }
                    ?.let { return it }
                // XIAOMI版も同じパッケージ・機能のarm64で、他のarm64端末でも更新可能。
                if (abi == "arm64-v8a") updateApks.singleOrNull {
                    it.endsWith("-UPDATE-XIAOMI-arm64-v8a.apk", ignoreCase = true)
                }?.let { return it }
            }
            return updateApks.singleOrNull { it.endsWith("-UPDATE-ANDROID-universal.apk", ignoreCase = true) }
        }

        // 新しい4モデル構成より前のReleaseも引き続き選択できるようにする。
        for (abi in abis) apks.singleOrNull { it.endsWith("-$abi.apk") }?.let { return it }
        return apks.singleOrNull { it.endsWith("-universal.apk") }
    }

    internal fun isXiaomiFamily(manufacturer: String, brand: String): Boolean =
        listOf(manufacturer, brand).any { value ->
            val deviceNames = value
                .trim()
                .lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter(String::isNotBlank)
            deviceNames.any { it == "xiaomi" || it == "redmi" || it == "poco" }
        }

    fun validateAssetUrl(url: String, repository: String) {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com" && uri.userInfo == null &&
            uri.path.startsWith("/$repository/releases/download/")) { "配信元と異なるAPK URLです" }
    }

    fun verifyDigest(actual: String, expected: String?) {
        require(expected == null || actual.equals(expected, true)) { "SHA-256が一致しません" }
    }
}
