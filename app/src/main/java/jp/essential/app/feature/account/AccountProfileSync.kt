package jp.essential.app.feature.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import jp.essential.app.profile.ProfileStore
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Essential Android のローカル `ProfileStore`（名前・アイコン画像）と
 * Essential Account `/v1/me`（`display_name`, `avatar` PNG data URL）を双方向同期するヘルパー。
 * - `avatar` 上限: `data:image/png;base64,...` 全体で `32,768` 文字以内（`FREE_PLAN.md` / `account.mjs` 準拠）。
 * - 秘密情報・トークンは一切扱わない。
 */
internal object AccountProfileSync {
    private const val PNG_PREFIX = "data:image/png;base64,"
    private const val MAX_AVATAR_DATA_URL_LENGTH = 32_768

    @Volatile
    private var lastAppliedAvatarHash: Int = 0

    @Volatile
    private var lastAppliedSub: String? = null

    @Volatile
    private var lastAutoPushedSignature: String? = null

    /**
     * サーバーから取得した名前・アイコン画像をローカル `ProfileStore` へ反映する（未変更時は再デコードしない）。
     * サーバー側の `avatar` が未設定でローカルにアイコン画像がある場合は自動アップロード対象であることを `true` で返す。
     */
    fun applyRemoteProfileToLocal(context: Context, me: AccountMe): Boolean {
        val store = ProfileStore(context)
        val remoteName = me.displayName.trim()
        if (remoteName.isNotEmpty() && store.loadName() != remoteName.take(15)) {
            store.saveName(remoteName)
        }
        val avatarUrl = me.avatar
        if (avatarUrl != null && avatarUrl.startsWith(PNG_PREFIX) && avatarUrl.length <= MAX_AVATAR_DATA_URL_LENGTH) {
            val currentHash = avatarUrl.hashCode()
            if (lastAppliedSub == me.sub && lastAppliedAvatarHash == currentHash) return false
            runCatching {
                val raw = Base64.decode(avatarUrl.removePrefix(PNG_PREFIX), Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return@runCatching
                try {
                    store.saveCroppedImage(bitmap, banner = false, homeBackground = false)
                    lastAppliedSub = me.sub
                    lastAppliedAvatarHash = currentHash
                } finally {
                    bitmap.recycle()
                }
            }
            return false
        } else {
            lastAppliedSub = me.sub
            lastAppliedAvatarHash = 0
            return store.loadImagePath() != null
        }
    }

    /**
     * Essential アプリ内で設定したローカルの名前・アイコン画像を `/v1/me` へ自動送信し、Web 版へ即時反映する。
     * 未ログイン時や直前と同一内容の場合は送信を省略する。
     */
    suspend fun pushLocalProfileToServer(
        context: Context,
        force: Boolean = false,
        clearAvatarWhenMissing: Boolean = false,
    ) {
        val services = AccountServiceLocator.get(context.applicationContext)
        val auth = services.authRepository.authState.value
        if (auth !is AccountAuthState.SignedIn) return
        val localName = loadLocalName(context).ifBlank { auth.me.displayName }.trim().take(20)
        if (localName.isEmpty()) return
        val localAvatar = exportLocalAvatarDataUrl(context)
            ?: if (clearAvatarWhenMissing) null else auth.me.avatar
        val signature = "${auth.me.sub}|$localName|${localAvatar?.hashCode() ?: 0}"
        if (!force && lastAutoPushedSignature == signature) return
        val res = services.accountRepository.updateProfile(localName, localAvatar)
        if (res is AccountCallResult.Success) {
            lastAutoPushedSignature = signature
            lastAppliedSub = res.value.sub
            lastAppliedAvatarHash = res.value.avatar?.hashCode() ?: 0
        }
    }

    /** ローカル `ProfileStore` のアイコン画像をサーバー上限以内の正方形 PNG data URL へ変換する。 */
    fun exportLocalAvatarDataUrl(context: Context): String? {
        val store = ProfileStore(context)
        val path = store.loadImagePath() ?: return null
        val src = BitmapFactory.decodeFile(path) ?: return null
        return try {
            val side = min(src.width, src.height)
            val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            try {
                // サーバー上限（32,768文字）に確実に収まる最大サイズを探す
                for (edge in listOf(192, 160, 128, 96, 64)) {
                    val scaled = if (side > edge) Bitmap.createScaledBitmap(square, edge, edge, true) else square
                    val bytes = ByteArrayOutputStream().use { out ->
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                        out.toByteArray()
                    }
                    if (scaled !== square) scaled.recycle()
                    val candidate = PNG_PREFIX + Base64.encodeToString(bytes, Base64.NO_WRAP)
                    if (candidate.length <= MAX_AVATAR_DATA_URL_LENGTH) return candidate
                }
                null
            } finally {
                if (square !== src) square.recycle()
            }
        } finally {
            src.recycle()
        }
    }

    /** ローカル `ProfileStore` の名前を読み込む。 */
    fun loadLocalName(context: Context): String = ProfileStore(context).loadName().trim()

    /** ローカル `ProfileStore` へ名前を保存する。 */
    fun saveLocalName(context: Context, name: String) {
        if (name.isNotBlank()) ProfileStore(context).saveName(name)
    }
}
