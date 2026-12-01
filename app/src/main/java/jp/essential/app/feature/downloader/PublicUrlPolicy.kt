package jp.essential.app.feature.downloader

import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL

/**
 * 外部URLの公開性とSSRF安全性を検証する共通ポリシー。
 */
internal object PublicUrlPolicy {
    private const val MAX_REDIRECTS = 5

    /** 公開HTTP/HTTPS URLとして妥当な形式かつ明白なローカルホストでないことを検証する。 */
    fun validatePublicUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: error("URLの形式が正しくありません")
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.trim()?.lowercase()
        if (scheme !in setOf("http", "https") || host.isNullOrBlank()) {
            error("httpまたはhttpsの公開URLを入力してください")
        }
        if (uri.userInfo != null) {
            error("認証情報を含むURLは使用できません")
        }
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            error("ローカルまたは内部ネットワークのURLは使用できません")
        }
        if (isObviouslyPrivateLiteral(host)) {
            error("ローカルまたは内部ネットワークのURLは使用できません")
        }
        return trimmed
    }

    /** DNS解決先がすべて公開IPアドレスであることを検証し、リダイレクト各段でも再検証して接続を開く。 */
    fun openVerifiedConnection(
        initialUrl: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 20_000,
        onResponse: (currentUrl: String, connection: HttpURLConnection) -> Unit = { _, _ -> },
        configure: HttpURLConnection.(currentUrl: String) -> Unit = {},
    ): HttpURLConnection {
        var currentUrl = validatePublicUrl(initialUrl)
        repeat(MAX_REDIRECTS + 1) { hop ->
            val parsed = URI(currentUrl)
            val host = parsed.host ?: error("接続先ホストが不正です")
            verifyResolvedAddresses(host)
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                configure(currentUrl)
            }
            val code = try {
                connection.responseCode
            } catch (error: Throwable) {
                connection.disconnect()
                throw error
            }
            onResponse(currentUrl, connection)
            if (code in 300..399 && code != HttpURLConnection.HTTP_NOT_MODIFIED) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                connection.disconnect()
                if (hop >= MAX_REDIRECTS || location.isEmpty()) {
                    error("リダイレクト先が不正または回数超過です")
                }
                currentUrl = validatePublicUrl(URL(URL(currentUrl), location).toString())
            } else {
                return connection
            }
        }
        error("リダイレクト回数が上限を超えました")
    }

    internal fun isDisallowedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        if (address is Inet6Address) {
            val bytes = address.address
            if (bytes.size == 16) {
                val first = bytes[0].toInt() and 0xFF
                // Unique Local IPv6 (fc00::/7) を遮断する。
                if ((first and 0xFE) == 0xFC) return true
            }
        }
        return false
    }

    private fun verifyResolvedAddresses(host: String) {
        val addresses = runCatching { InetAddress.getAllByName(host) }
            .getOrElse { error("ホスト名を解決できませんでした") }
        if (addresses.isEmpty() || addresses.any(::isDisallowedAddress)) {
            error("公開ネットワーク外の接続先は許可されていません")
        }
    }

    private fun isObviouslyPrivateLiteral(rawHost: String): Boolean {
        val host = rawHost.removeSurrounding("[", "]")
        if (host == "::1" || host == "::" || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) {
            return true
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val b0 = parts[0].toInt()
            val b1 = parts[1].toInt()
            return b0 == 0 ||
                b0 == 10 ||
                b0 == 127 ||
                (b0 == 169 && b1 == 254) ||
                (b0 == 172 && b1 in 16..31) ||
                (b0 == 192 && b1 == 168) ||
                (b0 == 100 && b1 in 64..127)
        }
        return false
    }
}
