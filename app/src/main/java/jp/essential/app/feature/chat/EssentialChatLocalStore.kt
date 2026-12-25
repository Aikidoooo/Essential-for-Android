package jp.essential.app.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import jp.essential.app.feature.account.EssentialAccountJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

/**
 * 端末内専用の Essential Chat ローカル状態（ピン留め・14日削除後の端末保存履歴）。
 * - 保存先: `essential_chat_local`（`MODE_PRIVATE`、クラウドバックアップ／端末移行除外済み）
 * - 平文の会話履歴やピン留め情報はサーバーへ一切送信しない。
 */
internal class EssentialChatLocalStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class PinnedMessage(val id: Long, val text: String)

    data class LastPreview(
        val messageId: Int,
        val text: String,
        val timestampMs: Long,
    )

    data class ArchivedMessage(
        val id: Int,
        val senderName: String,
        val text: String,
        val timestampMs: Long,
        val isFile: Boolean,
    )

    data class ArchivedThread(
        val peerId: Int,
        val peerName: String,
        val messages: List<ArchivedMessage>,
    )

    fun getPinnedPeerIds(): Set<Int> {
        val raw = prefs.getStringSet(KEY_PINNED_PEERS, emptySet()).orEmpty()
        return raw.mapNotNull { it.toIntOrNull() }.toSet()
    }

    fun togglePinPeer(peerId: Int): Set<Int> {
        val current = getPinnedPeerIds().toMutableSet()
        if (!current.add(peerId)) current.remove(peerId)
        prefs.edit().putStringSet(KEY_PINNED_PEERS, current.map { it.toString() }.toSet()).commit()
        return current
    }

    fun getMutedPeerIds(): Set<Int> {
        val raw = prefs.getStringSet(KEY_MUTED_PEERS, emptySet()).orEmpty()
        return raw.mapNotNull { it.toIntOrNull() }.toSet()
    }

    fun isPeerMuted(peerId: Int): Boolean = peerId in getMutedPeerIds()

    fun toggleMutePeer(peerId: Int): Pair<Set<Int>, Boolean> {
        val current = getMutedPeerIds().toMutableSet()
        val nowMuted = current.add(peerId)
        if (!nowMuted) current.remove(peerId)
        prefs.edit().putStringSet(KEY_MUTED_PEERS, current.map { it.toString() }.toSet()).commit()
        return current to nowMuted
    }

    fun getPeerAliases(): Map<Int, String> {
        val raw = prefs.getString(KEY_PEER_ALIASES, null) ?: return emptyMap()
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return emptyMap()
        return obj.mapNotNull { (k, v) ->
            val id = k.toIntOrNull() ?: return@mapNotNull null
            val name = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            id to name
        }.toMap()
    }

    fun getPeerAlias(peerId: Int): String? = getPeerAliases()[peerId]

    fun setPeerAlias(peerId: Int, alias: String?): Map<Int, String> {
        val map = getPeerAliases().toMutableMap()
        val trimmed = alias?.trim().orEmpty().take(20)
        if (trimmed.isNotEmpty()) map[peerId] = trimmed else map.remove(peerId)
        val encoded = EssentialAccountJson.stringify(map.mapKeys { it.key.toString() })
        prefs.edit().putString(KEY_PEER_ALIASES, encoded).commit()
        return map
    }

    fun getLastNotifiedUnreadId(peerId: Int): Int =
        prefs.getInt("$KEY_LAST_NOTIFIED_PREFIX$peerId", 0)

    fun setLastNotifiedUnreadId(peerId: Int, unreadLastId: Int) {
        prefs.edit().putInt("$KEY_LAST_NOTIFIED_PREFIX$peerId", unreadLastId).commit()
    }

    fun isNotificationSeeded(): Boolean = prefs.getBoolean(KEY_NOTIF_SEEDED, false)

    fun markNotificationSeeded() {
        prefs.edit().putBoolean(KEY_NOTIF_SEEDED, true).commit()
    }

    fun saveLastPreview(peerId: Int, messageId: Int, text: String, timestampMs: Long) {
        val current = getLastPreview(peerId)
        if (current != null && messageId < current.messageId) return
        val sanitized = text.replace('\n', ' ').trim().take(80)
        val payload = EssentialAccountJson.stringify(
            mapOf("id" to messageId, "text" to sanitized, "t" to timestampMs),
        )
        val ids = prefs.getStringSet(KEY_PREVIEW_PEERS, emptySet()).orEmpty().toMutableSet()
        ids.add(peerId.toString())
        prefs.edit()
            .putString("$KEY_PREVIEW_PREFIX$peerId", payload)
            .putStringSet(KEY_PREVIEW_PEERS, ids)
            .commit()
    }

    fun getLastPreview(peerId: Int): LastPreview? {
        val raw = prefs.getString("$KEY_PREVIEW_PREFIX$peerId", null) ?: return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        return LastPreview(
            messageId = (obj["id"] as? Number)?.toInt() ?: return null,
            text = obj["text"] as? String ?: return null,
            timestampMs = (obj["t"] as? Number)?.toLong() ?: 0L,
        )
    }

    fun getAllLastPreviews(): Map<Int, LastPreview> {
        val ids = prefs.getStringSet(KEY_PREVIEW_PEERS, emptySet()).orEmpty()
        val result = LinkedHashMap<Int, LastPreview>()
        for (rawId in ids) {
            val id = rawId.toIntOrNull() ?: continue
            getLastPreview(id)?.let { result[id] = it }
        }
        return result
    }

    fun getPinnedMessage(peerId: Int): PinnedMessage? {
        val raw = prefs.getString("$KEY_PINNED_MSG_PREFIX$peerId", null) ?: return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        val id = (obj["id"] as? Number)?.toLong() ?: return null
        val text = obj["text"] as? String ?: return null
        return PinnedMessage(id, text)
    }

    fun setPinnedMessage(peerId: Int, message: PinnedMessage?) {
        val editor = prefs.edit()
        if (message == null) {
            editor.remove("$KEY_PINNED_MSG_PREFIX$peerId")
        } else {
            val json = EssentialAccountJson.stringify(mapOf("id" to message.id, "text" to message.text.take(120)))
            editor.putString("$KEY_PINNED_MSG_PREFIX$peerId", json)
        }
        editor.apply()
    }

    fun saveArchivedMessages(peerId: Int, peerName: String, incoming: List<ArchivedMessage>): Int {
        val existing = loadArchivedThread(peerId)?.messages.orEmpty()
        val merged = LinkedHashMap<Int, ArchivedMessage>()
        for (m in existing) merged[m.id] = m
        for (m in incoming) merged[m.id] = m
        val sorted = merged.values.sortedBy { it.id }
        val payload = mapOf(
            "peerId" to peerId,
            "peerName" to peerName,
            "messages" to sorted.map { m ->
                mapOf(
                    "id" to m.id,
                    "senderName" to m.senderName,
                    "text" to m.text,
                    "t" to m.timestampMs,
                    "isFile" to m.isFile,
                )
            },
        )
        val ids = prefs.getStringSet(KEY_ARCHIVE_PEERS, emptySet()).orEmpty().toMutableSet()
        ids.add(peerId.toString())
        prefs.edit()
            .putString("$KEY_ARCHIVE_PREFIX$peerId", EssentialAccountJson.stringify(payload))
            .putStringSet(KEY_ARCHIVE_PEERS, ids)
            .apply()
        return sorted.size
    }

    fun loadAllArchivedThreads(): List<ArchivedThread> {
        val ids = prefs.getStringSet(KEY_ARCHIVE_PEERS, emptySet()).orEmpty()
        return ids.mapNotNull { it.toIntOrNull() }.sorted().mapNotNull { loadArchivedThread(it) }
    }

    fun loadArchivedThread(peerId: Int): ArchivedThread? {
        val raw = prefs.getString("$KEY_ARCHIVE_PREFIX$peerId", null) ?: return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        val name = obj["peerName"] as? String ?: "相手 #$peerId"
        val items = (obj["messages"] as? List<*>)?.mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            ArchivedMessage(
                id = (m["id"] as? Number)?.toInt() ?: return@mapNotNull null,
                senderName = m["senderName"] as? String ?: "",
                text = m["text"] as? String ?: "",
                timestampMs = (m["t"] as? Number)?.toLong() ?: 0L,
                isFile = m["isFile"] as? Boolean ?: false,
            )
        }.orEmpty()
        return ArchivedThread(peerId, name, items)
    }

    fun deleteArchivedThread(peerId: Int) {
        val ids = prefs.getStringSet(KEY_ARCHIVE_PEERS, emptySet()).orEmpty().toMutableSet()
        ids.remove(peerId.toString())
        prefs.edit()
            .remove("$KEY_ARCHIVE_PREFIX$peerId")
            .putStringSet(KEY_ARCHIVE_PEERS, ids)
            .apply()
    }

    /** トーク画面カスタム背景画像のファイルパスを取得（未設定・ファイルなし時は null＝真っ黒）。 */
    fun getChatBackgroundPath(): String? {
        val path = prefs.getString(KEY_CHAT_BG_PATH, null) ?: return null
        return path.takeIf { File(it).isFile }
    }

    /** 選択された画像を長辺最大 1920px の JPEG へ圧縮保存し、トーク背景として適用する。 */
    fun saveChatBackgroundFromUri(uri: Uri): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1920) {
            sample *= 2
        }
        val decoded = appContext.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        try {
            val outFile = File(appContext.filesDir, CHAT_BG_FILENAME)
            FileOutputStream(outFile).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            prefs.edit().putString(KEY_CHAT_BG_PATH, outFile.absolutePath).commit()
            _chatBgRevision.value++
            outFile.absolutePath
        } finally {
            decoded.recycle()
        }
    }.getOrNull()

    /** トーク背景画像を削除し、デフォルトの真っ黒背景へ戻す。 */
    fun clearChatBackground() {
        val outFile = File(appContext.filesDir, CHAT_BG_FILENAME)
        runCatching { if (outFile.exists()) outFile.delete() }
        prefs.edit().remove(KEY_CHAT_BG_PATH).commit()
        _chatBgRevision.value++
    }

    companion object {
        private val _chatBgRevision = MutableStateFlow(0)
        val chatBgRevision: StateFlow<Int> = _chatBgRevision.asStateFlow()

        const val PREFS_NAME = "essential_chat_local"
        const val CHAT_BG_FILENAME = "essential_chat_bg.jpg"
        private const val KEY_CHAT_BG_PATH = "chat_bg_path"
        private const val KEY_PINNED_PEERS = "pinned_peers"
        private const val KEY_MUTED_PEERS = "muted_peers"
        private const val KEY_PEER_ALIASES = "peer_aliases"
        private const val KEY_LAST_NOTIFIED_PREFIX = "last_notified_"
        private const val KEY_NOTIF_SEEDED = "notif_seeded"
        private const val KEY_PREVIEW_PEERS = "preview_peers"
        private const val KEY_PREVIEW_PREFIX = "preview_"
        private const val KEY_PINNED_MSG_PREFIX = "pinned_msg_"
        private const val KEY_ARCHIVE_PEERS = "archive_peers"
        private const val KEY_ARCHIVE_PREFIX = "archive_"
    }
}
