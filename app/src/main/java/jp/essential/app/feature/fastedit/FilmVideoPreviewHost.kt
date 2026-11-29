package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class FilmVideoPreviewIdentity(val clipId:String,val uri:android.net.Uri,val direct:Boolean)

/**
 * クリップの並び順変更（例：2/2 から 1/2 への移動）でも選択中クリップの
 * プレビュースロットを維持し、MediaPlayer と Surface の不要な再生成を防ぐ。
 */
internal fun resolveStableSequenceSlots(
    previousSlots: Map<String, Int>,
    selectedClipId: String,
    partnerClipId: String?,
): Map<String, Int> {
    val primarySlot = previousSlots[selectedClipId] ?: 0
    return buildMap {
        put(selectedClipId, primarySlot)
        partnerClipId?.takeIf { it != selectedClipId }?.let { put(it, 1 - primarySlot) }
    }
}

/** 同じクリップの動画表示を、接続相手と主映像の間で作り直さず移す。 */
internal class FilmVideoPreviewHost(private val scope:CoroutineScope) {
    private data class SequenceResourceIdentity(val slot:Int,val uri:android.net.Uri,val direct:Boolean)
    private class Entry {
        val content=movableContentOf<@Composable ()->Unit> { it() }
        var users=0
        val visibility=FilmPreviewVisibility()
    }
    private val entries=mutableMapOf<Any,Entry>()
    private var pruneJob:Job?=null
    private var sequenceSlots:Map<String,Int> = emptyMap()
    private var primaryTexture: FilmColorTextureView? = null
    private var primaryClipId: String? = null
    private var primaryHasFrame: Boolean = false
    private var lastValidPrimaryFrame: Bitmap? = null
    private val clipTextures = mutableMapOf<String, FilmColorTextureView>()
    private val clipHasFrame = mutableMapOf<String, Boolean>()
    private val lastValidClipFrames = mutableMapOf<String, Bitmap>()
    private var holdTarget: String? = null
    private var heldFrame by mutableStateOf<Bitmap?>(null)

    private fun captureTextureFrame(view: FilmColorTextureView): Bitmap? {
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        val ratio = (480f / maxOf(view.width, view.height)).coerceAtMost(1f)
        return runCatching {
            view.getBitmap((view.width * ratio).toInt().coerceAtLeast(1), (view.height * ratio).toInt().coerceAtLeast(1))
        }.getOrNull()
    }

    /** クリップ単位と主映像の描画済みビューを記録し、並び替えや再配置時に実フレームを退避できるようにする。 */
    fun registerClipTexture(clipId: String?, view: FilmColorTextureView, hasFrame: Boolean, primary: Boolean) {
        if (clipId != null) {
            val previousClipView = clipTextures[clipId]
            if (previousClipView !== view) {
                if (previousClipView != null && clipHasFrame[clipId] == true) {
                    captureTextureFrame(previousClipView)?.let { lastValidClipFrames[clipId] = it }
                }
                clipTextures[clipId] = view
                clipHasFrame[clipId] = hasFrame
            } else if (hasFrame) {
                clipHasFrame[clipId] = true
            }
        }
        if (primary) {
            setPrimaryTexture(view, hasFrame, clipId)
        }
    }

    /** Surface 破棄やデタッチ前に最新フレームをキャッシュし、再接続時の黒穴を防ぐ。 */
    fun snapshotBeforeSurfaceDetach(clipId: String?, view: FilmColorTextureView, hasFrame: Boolean) {
        if (!hasFrame) return
        val captured = captureTextureFrame(view) ?: return
        if (clipId != null) lastValidClipFrames[clipId] = captured
        if (primaryTexture === view) lastValidPrimaryFrame = captured
    }

    /** クリップ単位のテクスチャ破棄時に退避フレームを保存して登録を外す。 */
    fun onClipTextureDestroyed(clipId: String?, view: FilmColorTextureView, primary: Boolean) {
        if (clipId != null && clipTextures[clipId] === view) {
            if (clipHasFrame[clipId] == true) {
                captureTextureFrame(view)?.let { lastValidClipFrames[clipId] = it }
            }
            clipTextures.remove(clipId)
            clipHasFrame.remove(clipId)
        }
        if (primary) {
            onPrimaryTextureDestroyed(view)
        }
    }

    /** 描画済みフレームが存在する主映像ビューのみを有効ソースとして記録する。 */
    fun setPrimaryTexture(view: FilmColorTextureView, hasFrame: Boolean = true, clipId: String? = primaryClipId) {
        val previous = primaryTexture
        if (previous !== view) {
            // 別のビューへ移る直前だけ、直前ビューが描画済みなら最終フレームを退避する。
            if (previous != null && primaryHasFrame) {
                captureTextureFrame(previous)?.let { captured ->
                    lastValidPrimaryFrame = captured
                    primaryClipId?.let { lastValidClipFrames[it] = captured }
                }
            }
            primaryTexture = view
            primaryClipId = clipId
            primaryHasFrame = hasFrame
        } else {
            if (clipId != null) primaryClipId = clipId
            if (hasFrame) primaryHasFrame = true
        }
    }

    /** TextureView 破棄直前に表示していたフレームを退避し、連続切替時の暗転を防ぐ。 */
    fun onPrimaryTextureDestroyed(view: FilmColorTextureView) {
        if (primaryTexture !== view) return
        if (primaryHasFrame) {
            captureTextureFrame(view)?.let { captured ->
                lastValidPrimaryFrame = captured
                primaryClipId?.let { lastValidClipFrames[it] = captured }
            }
        }
        primaryHasFrame = false
        primaryTexture = null
    }

    fun holdPrimaryFrameFor(clipId: String) {
        holdTransitionFrameFor(targetClipId = clipId, outgoingClipId = null, fallbackThumbnail = null)
    }

    /**
     * クリップ切替や再配置の前に、対象クリップ自身の有効フレーム、対象サムネイル、
     * または直前まで表示していた有効フレームのいずれかを保持し、暗転を防ぐ。
     */
    fun holdTransitionFrameFor(
        targetClipId: String,
        outgoingClipId: String? = null,
        fallbackThumbnail: Bitmap? = null,
    ) {
        val outgoingView = outgoingClipId?.let { clipTextures[it]?.takeIf { _ -> clipHasFrame[it] == true } }
            ?: primaryTexture?.takeIf { primaryHasFrame }
        val outgoingCaptured = outgoingView?.let(::captureTextureFrame)?.also { captured ->
            val ownerId = outgoingClipId ?: primaryClipId
            if (ownerId != null) lastValidClipFrames[ownerId] = captured
            lastValidPrimaryFrame = captured
        }
        val clipView = clipTextures[targetClipId]?.takeIf { clipHasFrame[targetClipId] == true }
        val targetPrimaryView = primaryTexture?.takeIf { primaryHasFrame && primaryClipId == targetClipId }
        val fresh = (clipView ?: targetPrimaryView)?.let(::captureTextureFrame)
        if (fresh != null) {
            lastValidClipFrames[targetClipId] = fresh
            if (primaryClipId == targetClipId || targetPrimaryView != null) {
                lastValidPrimaryFrame = fresh
            }
        }
        val previousTargetSame = holdTarget == targetClipId
        holdTarget = targetClipId
        val validFallback = fallbackThumbnail?.takeUnless { it.isRecycled }
        // 対象クリップの実フレームを最優先し、未描画の初見クリップ切替ではサムネまたは直前表示フレームで繋ぐ。
        heldFrame = fresh
            ?: (if (previousTargetSame) heldFrame else null)
            ?: lastValidClipFrames[targetClipId]
            ?: validFallback
            ?: outgoingCaptured
            ?: (if (outgoingClipId != null) lastValidClipFrames[outgoingClipId] else null)
            ?: lastValidPrimaryFrame
    }

    fun heldFrameFor(clipId: String?): Bitmap? =
        heldFrame.takeIf { clipId != null && clipId == holdTarget }

    fun clearHeldFrame(clipId: String?) {
        if (holdTarget != clipId) return
        heldFrame = null
        holdTarget = null
    }

    internal val cachedCount get()=entries.size

    fun configureSequence(slots:Map<String,Int>) { sequenceSlots=slots }
    private fun resourceIdentity(identity:Any):Any = if(identity is FilmVideoPreviewIdentity) {
        sequenceSlots[identity.clipId]?.let { SequenceResourceIdentity(it,identity.uri,identity.direct) } ?: identity
    } else identity
    fun visibilityFor(identity:FilmVideoPreviewIdentity):FilmPreviewVisibility?=entries[resourceIdentity(identity)]?.visibility

    private fun schedulePrune() {
        if(pruneJob!=null)return
        pruneJob=scope.launch {
            try {
                // 移動先のサブコンポジションが参加する前に、移動中の項目を捨てない。
                withFrameNanos { }
                entries.entries.removeAll { it.value.users==0 }
            } finally { pruneJob=null }
        }
    }
    @Composable fun Render(identity:Any,content:@Composable ()->Unit,visible:Boolean=false) {
        val entry=entries.getOrPut(resourceIdentity(identity)) { Entry() }
        if(visible)entry.visibility.carrierAlpha(1f)
        DisposableEffect(entry) {
            entry.users++
            onDispose { entry.users--;schedulePrune() }
        }
        entry.content(content)
    }
}

internal val LocalFilmVideoPreviewHost=staticCompositionLocalOf<FilmVideoPreviewHost?> { null }
