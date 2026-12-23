package jp.essential.app.update

import android.content.SharedPreferences
import jp.essential.app.BuildConfig
import org.json.JSONObject

/** 「後で」の後や再起動後にも、検出済みの更新への入口を残す。 */
internal object PendingAppRelease {
    private const val KEY = "pending_release"

    fun load(preferences: SharedPreferences): AppRelease? = runCatching {
        val data = JSONObject(preferences.getString(KEY, null) ?: return null)
        val version = data.getString("version")
        val isBeta = data.optBoolean("is_beta", UpdatePolicy.isBetaVersion(version))
        val betaEnabled = preferences.getBoolean(KEY_BETA_ENABLED, false)
        if (isBeta && !betaEnabled) return null
        if (!UpdatePolicy.isNewer(version, BuildConfig.VERSION_NAME.removeSuffix("-debug"), allowBeta = betaEnabled)) {
            return null
        }
        val url = data.getString("url")
        UpdatePolicy.validateAssetUrl(url, BuildConfig.UPDATE_REPOSITORY)
        val size = data.getLong("size")
        require(size in 1..1_073_741_824L)
        val digest = data.optString("digest").takeIf { it.isNotBlank() }
        require(digest == null || digest.matches(Regex("[a-fA-F0-9]{64}")))
        AppRelease(version, data.optString("notes").take(40_000), url, size, digest, isBeta = isBeta)
    }.getOrNull()

    fun save(preferences: SharedPreferences, release: AppRelease?) {
        val edit = preferences.edit()
        if (release == null) edit.remove(KEY) else edit.putString(KEY, JSONObject().apply {
            put("version", release.version)
            put("url", release.url)
            put("notes", release.notes)
            put("size", release.size)
            put("digest", release.digest.orEmpty())
            put("is_beta", release.isBeta)
        }.toString())
        edit.apply()
    }

    internal const val KEY_BETA_ENABLED = "beta_updates_enabled"
}
