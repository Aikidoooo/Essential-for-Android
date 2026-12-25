package jp.essential.app.feature.account

import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * `CRYPTO_SPEC.md` 1.0.0 に完全準拠した Essential Chat E2EE 暗号ユーティリティ。
 * - 曲線: `secp256r1` / `P-256`
 * - `pub`: 非圧縮点 `04 || x32 || y32` の標準 Base64（改行なし・パディング付き）
 * - 暗号化: すべて `AES/GCM/NoPadding`、ランダム 12 バイト IV、128 ビットタグ、格納順 `IV || ciphertext || tag`
 * - DM 鍵: ECDH 共有秘密の x 座標 32 バイト（Big-Endian、先頭 0 保持）を直接 AES-256 鍵とする（HKDF 不使用）
 * - 秘密鍵・復旧コード・復号文をサーバー送信・ログ出力しない
 */
object AccountCrypto {
    private const val CURVE_NAME = "secp256r1"
    private const val COORDINATE_BYTES = 32
    private const val UNCOMPRESSED_PUB_BYTES = 65
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BYTES = 16
    private const val GCM_TAG_BITS = 128
    const val ATTACHMENT_CHUNK_PLAIN_BYTES = 2_000_000

    private val secureRandom = SecureRandom()
    private val p256Params: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec(CURVE_NAME))
        }.getParameterSpec(ECParameterSpec::class.java)
    }

    /** 通常の Base64（標準アルファベット、パディング付き、改行なし）。 */
    fun encodeBase64Standard(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    /** 通常の Base64 デコード（改行なしを厳格に要求）。 */
    fun decodeBase64Standard(value: String): ByteArray {
        require(!value.contains('\n') && !value.contains('\r')) { "Base64 に改行は許可されません。" }
        return Base64.getDecoder().decode(value)
    }

    /** JWK 各座標・PKCE 用の Base64URL（パディングなし）。 */
    fun encodeBase64UrlNoPad(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Base64URL デコード（パディングなし）。 */
    fun decodeBase64UrlNoPad(value: String): ByteArray {
        require(!value.contains('=')) { "Base64URL にパディングは許可されません。" }
        return Base64.getUrlDecoder().decode(value)
    }

    /** `04 || x32 || y32` の標準 Base64 文字列から P-256 `ECPublicKey` を復元する。 */
    fun decodeUncompressedP256PublicKey(pubBase64: String): ECPublicKey {
        val raw = decodeBase64Standard(pubBase64)
        require(raw.size == UNCOMPRESSED_PUB_BYTES && raw[0] == 0x04.toByte()) {
            "公開鍵形式が不正です。"
        }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        val spec = ECPublicKeySpec(ECPoint(x, y), p256Params)
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }

    /** P-256 `ECPublicKey` を非圧縮点 `04 || x32 || y32` の標準 Base64 へ変換する。 */
    fun encodeUncompressedP256PublicKey(publicKey: ECPublicKey): String {
        val x = toFixed32Bytes(publicKey.w.affineX)
        val y = toFixed32Bytes(publicKey.w.affineY)
        val out = ByteArray(UNCOMPRESSED_PUB_BYTES)
        out[0] = 0x04
        System.arraycopy(x, 0, out, 1, COORDINATE_BYTES)
        System.arraycopy(y, 0, out, 33, COORDINATE_BYTES)
        return encodeBase64Standard(out)
    }

    /** 復元した P-256 鍵ペア（秘密情報は `toString()` でマスク）。 */
    data class RestoredChatKeyPair(
        val privateKey: ECPrivateKey,
        val publicKey: ECPublicKey,
        val pubBase64: String,
    ) {
        override fun toString(): String = "RestoredChatKeyPair(pub=$pubBase64, privateKey=<redacted>)"
    }

    /**
     * `CRYPTO_SPEC.md` 準拠のバックアップ復元。
     * - 復旧コード: ランダム 32 バイトの標準 Base64
     * - `AAD`: `pubBase64` の UTF-8 バイト列
     * - 平文: 秘密 JWK JSON（`kty=EC, crv=P-256, x, y, d`）
     * - GCM タグ、曲線、座標 `(x, y)` と `pubBase64` の一致を厳格検証する。
     */
    fun restoreKeyPairFromBackup(
        pubBase64: String,
        backupBase64: String,
        recoveryCodeBase64: String,
    ): RestoredChatKeyPair {
        val recoveryKeyBytes = decodeBase64Standard(recoveryCodeBase64.trim())
        require(recoveryKeyBytes.size == COORDINATE_BYTES) { "復旧コードは32バイトである必要があります。" }

        val backupBytes = decodeBase64Standard(backupBase64.trim())
        val aadBytes = pubBase64.toByteArray(StandardCharsets.UTF_8)
        val plaintext = decryptAesGcm(recoveryKeyBytes, backupBytes, aadBytes)
        val jwkText = String(plaintext, StandardCharsets.UTF_8)
        val jwk = EssentialAccountJson.parseObjectOrNull(jwkText)
            ?: error("バックアップ JWK の解析に失敗しました。")

        require(jwk["kty"] == "EC" && jwk["crv"] == "P-256") { "曲線が P-256 ではありません。" }
        val xBytes = decodeBase64UrlNoPad(jwk["x"] as? String ?: error("x 座標が不足しています。"))
        val yBytes = decodeBase64UrlNoPad(jwk["y"] as? String ?: error("y 座標が不足しています。"))
        val dBytes = decodeBase64UrlNoPad(jwk["d"] as? String ?: error("d が不足しています。"))
        require(xBytes.size == COORDINATE_BYTES && yBytes.size == COORDINATE_BYTES && dBytes.size == COORDINATE_BYTES) {
            "JWK 座標長が不正です。"
        }

        // JWK の座標から生成した公開鍵がサーバーの `pub` と完全一致することを検証する。
        val expectedPub = decodeUncompressedP256PublicKey(pubBase64)
        val jwkX = BigInteger(1, xBytes)
        val jwkY = BigInteger(1, yBytes)
        val jwkD = BigInteger(1, dBytes)
        require(expectedPub.w.affineX == jwkX && expectedPub.w.affineY == jwkY) {
            "公開鍵とバックアップの座標が一致しません。"
        }

        val kf = KeyFactory.getInstance("EC")
        val privateKey = kf.generatePrivate(ECPrivateKeySpec(jwkD, p256Params)) as ECPrivateKey
        val publicKey = kf.generatePublic(ECPublicKeySpec(ECPoint(jwkX, jwkY), p256Params)) as ECPublicKey
        return RestoredChatKeyPair(privateKey, publicKey, pubBase64)
    }

    /**
     * テスト・互換検証用バックアップ生成（本番 Android では通常 Web 側が作成する）。
     */
    internal fun createBackupFromJwk(
        pubBase64: String,
        jwkJson: String,
        recoveryCodeBase64: String,
    ): String {
        val keyBytes = decodeBase64Standard(recoveryCodeBase64)
        require(keyBytes.size == COORDINATE_BYTES)
        val encrypted = encryptAesGcm(
            key32 = keyBytes,
            plaintext = jwkJson.toByteArray(StandardCharsets.UTF_8),
            aad = pubBase64.toByteArray(StandardCharsets.UTF_8),
        )
        return encodeBase64Standard(encrypted)
    }

    /**
     * ECDH 共有秘密の x 座標 32 バイト（Big-Endian、先頭 0 保持）を直接 AES-256 鍵として返す。
     */
    fun deriveDmAesKey(privateKey: ECPrivateKey, peerPublicKey: ECPublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerPublicKey, true)
        val secret = agreement.generateSecret()
        return when {
            secret.size == COORDINATE_BYTES -> secret
            secret.size > COORDINATE_BYTES -> secret.copyOfRange(secret.size - COORDINATE_BYTES, secret.size)
            else -> ByteArray(COORDINATE_BYTES).also { out ->
                System.arraycopy(secret, 0, out, COORDINATE_BYTES - secret.size, secret.size)
            }
        }
    }

    /** メッセージ AAD（`s-d-` または `s-d-<file>`。数値 ID を使用）。 */
    fun messageAad(senderNumericId: Int, receiverNumericId: Int, fileId: String?): ByteArray =
        "$senderNumericId-$receiverNumericId-${fileId.orEmpty()}".toByteArray(StandardCharsets.UTF_8)

    /** テキスト DM を `CRYPTO_SPEC.md` 1.3.0 形式で暗号化し、標準 Base64 文字列を返す（`reply` は内側 JSON のみ）。 */
    fun encryptDmText(
        dmAesKey32: ByteArray,
        senderNumericId: Int,
        receiverNumericId: Int,
        text: String,
        reply: ChatReplyReference? = null,
    ): String {
        val payload = LinkedHashMap<String, Any?>().apply {
            put("text", text)
            if (reply != null && reply.id > 0L) {
                put("reply", mapOf("id" to reply.id, "text" to formatReplyExcerpt(reply.text)))
            }
        }
        val json = EssentialAccountJson.stringify(payload)
        val aad = messageAad(senderNumericId, receiverNumericId, null)
        return encodeBase64Standard(encryptAesGcm(dmAesKey32, json.toByteArray(StandardCharsets.UTF_8), aad))
    }

    /** `CRYPTO_SPEC.md` 1.3.0: 連続空白を半角空白1つにまとめ、先頭 80 コードポイントへ制限する。 */
    fun formatReplyExcerpt(rawText: String): String {
        val collapsed = rawText.replace(Regex("\\s+"), " ").trim()
        val codePointCount = collapsed.codePointCount(0, collapsed.length)
        if (codePointCount <= 80) return collapsed
        val endIndex = collapsed.offsetByCodePoints(0, 80)
        return collapsed.substring(0, endIndex)
    }

    /** DM `body` を復号・タグ検証し、テキストまたは添付メタデータへ変換する（不正な `reply` は無視）。 */
    fun decryptDmMessage(
        dmAesKey32: ByteArray,
        senderNumericId: Int,
        receiverNumericId: Int,
        fileId: String?,
        bodyBase64: String,
    ): DecryptedChatPayload {
        val raw = decodeBase64Standard(bodyBase64)
        val aad = messageAad(senderNumericId, receiverNumericId, fileId)
        val plainBytes = decryptAesGcm(dmAesKey32, raw, aad)
        val obj = EssentialAccountJson.parseObjectOrNull(String(plainBytes, StandardCharsets.UTF_8))
            ?: error("復号メッセージ JSON の形式が不正です。")
        val reply = parseOptionalReply(obj["reply"])
        return if (!fileId.isNullOrEmpty()) {
            val name = sanitizeFileName(obj["name"] as? String ?: "attachment.bin")
            val size = (obj["size"] as? Number)?.toLong() ?: 0L
            val secret = obj["secret"] as? String ?: error("添付鍵が不足しています。")
            DecryptedChatPayload.AttachmentMeta(name, size, secret, reply)
        } else {
            val text = obj["text"] as? String ?: error("メッセージ本文が不足しています。")
            DecryptedChatPayload.Text(text, reply)
        }
    }

    private fun parseOptionalReply(raw: Any?): ChatReplyReference? {
        val map = raw as? Map<*, *> ?: return null
        val id = (map["id"] as? Number)?.toLong() ?: return null
        if (id < 1L || id > MAX_SAFE_JSON_INT) return null
        val text = map["text"] as? String ?: return null
        return ChatReplyReference(id = id, text = formatReplyExcerpt(text))
    }

    /** 添付プレビュー用のサイズ上限（`ANTIGRAVITY_HANDOFF.md` 1.3.0）。 */
    const val MAX_PREVIEW_FILE_BYTES = 64_000_000L
    const val MAX_PREVIEW_JPEG_PIXELS = 48_000_000L
    const val MAX_PREVIEW_OTHER_PIXELS = 24_000_000L
    const val MAX_PREVIEW_EDGE_PX = 12_000
    const val MAX_PREVIEW_RENDER_EDGE_PX = 1_600
    const val MAX_SAFE_JSON_INT = 9_007_199_254_740_991L

    /** 添付チャンクを復号・タグ検証する（AAD = `<file>:<chunkIndex>`）。 */
    fun decryptAttachmentChunk(
        secretBase64: String,
        fileId: String,
        chunkIndex: Int,
        encryptedChunk: ByteArray,
    ): ByteArray {
        val keyBytes = decodeBase64Standard(secretBase64)
        require(keyBytes.size == COORDINATE_BYTES) { "添付鍵が32バイトではありません。" }
        val aad = "$fileId:$chunkIndex".toByteArray(StandardCharsets.UTF_8)
        return decryptAesGcm(keyBytes, encryptedChunk, aad)
    }

    /** 添付ファイル用のランダム 32 バイト鍵（標準 Base64）を生成する。 */
    fun generateAttachmentSecretBase64(): String {
        val bytes = ByteArray(COORDINATE_BYTES)
        secureRandom.nextBytes(bytes)
        return encodeBase64Standard(bytes)
    }

    /** 添付チャンクを AES-256-GCM で暗号化する（AAD = `<file>:<chunkIndex>`）。 */
    fun encryptAttachmentChunk(
        secretBase64: String,
        fileId: String,
        chunkIndex: Int,
        plainChunk: ByteArray,
    ): ByteArray {
        val keyBytes = decodeBase64Standard(secretBase64)
        require(keyBytes.size == COORDINATE_BYTES) { "添付鍵が32バイトではありません。" }
        val aad = "$fileId:$chunkIndex".toByteArray(StandardCharsets.UTF_8)
        return encryptAesGcm(keyBytes, plainChunk, aad)
    }

    /** 添付メタデータメッセージを DM 鍵で暗号化する。 */
    fun encryptAttachmentMessage(
        dmKey32: ByteArray,
        senderNumericId: Int,
        receiverNumericId: Int,
        fileId: String,
        fileName: String,
        sizeBytes: Long,
        secretBase64: String,
        reply: ChatReplyReference? = null,
    ): String {
        val map = LinkedHashMap<String, Any?>()
        map["name"] = sanitizeFileName(fileName)
        map["size"] = sizeBytes
        map["secret"] = secretBase64
        if (reply != null && reply.id >= 1L && reply.id <= MAX_SAFE_JSON_INT) {
            map["reply"] = mapOf("id" to reply.id, "text" to formatReplyExcerpt(reply.text))
        }
        val plain = EssentialAccountJson.stringify(map).toByteArray(StandardCharsets.UTF_8)
        val aad = "$senderNumericId-$receiverNumericId-$fileId".toByteArray(StandardCharsets.UTF_8)
        return encodeBase64Standard(encryptAesGcm(dmKey32, plain, aad))
    }

    /** 検索照合用の正規化（`ANTIGRAVITY_HANDOFF.md` 1.3.0: NFKC + 小文字化）。 */
    fun normalizeForSearch(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC).lowercase()

    /** 添付プレビュー用の寸法検証（PNG/JPEG/GIF/WebP 静止表示上限）。 */
    fun isPreviewImageAllowed(mimeType: String, width: Int, height: Int, fileBytes: Long): Boolean {
        if (fileBytes <= 0L || fileBytes > MAX_PREVIEW_FILE_BYTES) return false
        if (width <= 0 || height <= 0 || width > MAX_PREVIEW_EDGE_PX || height > MAX_PREVIEW_EDGE_PX) return false
        val pixels = width.toLong() * height.toLong()
        return when (mimeType.lowercase()) {
            "image/jpeg" -> pixels <= MAX_PREVIEW_JPEG_PIXELS
            "image/png", "image/gif", "image/webp" -> pixels <= MAX_PREVIEW_OTHER_PIXELS
            else -> false
        }
    }

    /** 添付保存名からパス区切り・相対パス・制御文字を除去する。 */
    fun sanitizeFileName(rawName: String): String {
        val stripped = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .filter { it.code >= 0x20 && it !in ":*?\"<>|" }
            .trim()
            .replace("..", "")
        return stripped.ifBlank { "attachment.bin" }.take(120)
    }

    /**
     * 手動照合値（安全番号）。
     * 両者の `pub` 文字列を ASCII 昇順で並べ、`bird-v1:<first>:<second>` の UTF-8 SHA-256 小文字 hex を 8 文字×8 組で返す。
     */
    fun computeSafetyNumber(pubA: String, pubB: String): String {
        val (first, second) = if (pubA <= pubB) pubA to pubB else pubB to pubA
        val input = "bird-v1:$first:$second".toByteArray(StandardCharsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        val hex = digest.joinToString("") { "%02x".format(it) }
        return hex.chunked(8).joinToString(" ")
    }

    /** AES-256/GCM 暗号化（ランダム 12B IV、`IV || ciphertext || tag`）。 */
    fun encryptAesGcm(key32: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        require(key32.size == COORDINATE_BYTES) { "AES-256 鍵は32バイトである必要があります。" }
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertextAndTag = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ciphertextAndTag.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ciphertextAndTag, 0, out, iv.size, ciphertextAndTag.size)
        }
    }

    /** AES-256/GCM 復号（タグ不一致時は例外送出）。 */
    fun decryptAesGcm(key32: ByteArray, packed: ByteArray, aad: ByteArray): ByteArray {
        require(key32.size == COORDINATE_BYTES) { "AES-256 鍵は32バイトである必要があります。" }
        require(packed.size >= GCM_IV_BYTES + GCM_TAG_BYTES) { "暗号データが短すぎます。" }
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertextAndTag = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertextAndTag)
    }

    /** `BigInteger` を符号なし固定 32 バイト（Big-Endian、先頭 0 保持）へ変換する。 */
    internal fun toFixed32Bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == COORDINATE_BYTES -> raw
            raw.size > COORDINATE_BYTES -> raw.copyOfRange(raw.size - COORDINATE_BYTES, raw.size)
            else -> ByteArray(COORDINATE_BYTES).also { out ->
                System.arraycopy(raw, 0, out, COORDINATE_BYTES - raw.size, raw.size)
            }
        }
    }

    /** `ECPrivateKey` を契約準拠の秘密 JWK JSON へ変換する（テスト用）。 */
    internal fun exportPrivateJwkJson(privateKey: ECPrivateKey, publicKey: ECPublicKey): String =
        EssentialAccountJson.stringify(
            mapOf(
                "kty" to "EC",
                "crv" to "P-256",
                "x" to encodeBase64UrlNoPad(toFixed32Bytes(publicKey.w.affineX)),
                "y" to encodeBase64UrlNoPad(toFixed32Bytes(publicKey.w.affineY)),
                "d" to encodeBase64UrlNoPad(toFixed32Bytes(privateKey.s)),
            ),
        )
}
