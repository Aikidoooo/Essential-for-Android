package jp.essential.app.feature.fastedit

import android.net.Uri
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val FILM_TRANSITION_MINIMUM_MILLIS=34L
internal const val FILM_BLANK_CLIP_MIME_TYPE="video/x-essential-blank"

internal enum class FilmTransition {
    Cut,
    Dissolve,
    FadeBlack,
    SlideLeft,
    SlideRight,
    SlideUp,
    SlideDown,
    WipeLeft,
    WipeRight,
    WipeUp,
    WipeDown,
    CrossZoom,
    ZoomIn,
    ZoomOut,
    Spin,
    ClockWipe,
    Blinds,
    FlashWhite,
    BlurDissolve,
    Glitch,
    LightLeak,
}

internal data class FilmFreeze(val frameMillis:Long,val durationMillis:Long=2000,val gain:Float=1f) {
    init { require(frameMillis>=0 && durationMillis in 100..30000 && gain.isFinite() && gain in 0f..1f) }
}
internal data class FilmClip(val file: ReferencedFile, val settings: FastEditSettings = FastEditSettings(), val id: String = UUID.randomUUID().toString(),
    val transition: FilmTransition = FilmTransition.Cut, val transitionMillis: Long = 300L,val freeze:FilmFreeze?=null,
    val audioKeyframes:List<FilmAudioKeyframe> = emptyList(),val fades:FilmClipFades=FilmClipFades(),val mainVisualLayerId:String?=null,
    val replacementRemainder:Boolean=false,val sourcePhoto:ReferencedFile?=null,val reverse:Boolean=false) {
    init { require(settings.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM && settings.start>=0f && settings.end<=1f && settings.end>settings.start && transitionMillis>=0) }
    init { require(freeze==null || freeze.frameMillis<file.durationMillis) }
    init { require(audioKeyframes.size<=32 && audioKeyframes.all { it.timeMillis<=file.durationMillis } && audioKeyframes.zipWithNext().all { (a,b)->a.timeMillis<b.timeMillis });require(freeze==null || audioKeyframes.isEmpty()) }
    init { require(mainVisualLayerId==null || mainVisualLayerId.isNotBlank()) }
    init { require(sourcePhoto==null || sourcePhoto.type==ReferencedMediaType.Image) }
    // 逆再生は通常の動画クリップだけに適用し、音声エンハンスとは併用しない（参照版の競合文言と同じ規則）。
    init { require(!reverse || (freeze==null && sourcePhoto==null && mainVisualLayerId==null && file.type==ReferencedMediaType.Video && !settings.audioEnhancement.enabled)) }
    // 速度カーブは通常の動画クリップだけに適用し、逆再生・フリーズ・写真・レイヤー映像とは併用しない。
    init { require(settings.speedKeyframes.isEmpty() || (freeze==null && sourcePhoto==null && mainVisualLayerId==null && file.type==ReferencedMediaType.Video && !reverse)) }
    init { require(settings.speedKeyframes.all { it.sourceMillis<=file.durationMillis }) }
    val speedCurve get()=settings.speedKeyframes.isNotEmpty()
    val sourceDurationMillis get()=freeze?.durationMillis ?: file.durationMillis
    val sourceStartMillis get()=(settings.start*sourceDurationMillis).toLong()
    val sourceEndMillis get()=(settings.end*sourceDurationMillis).toLong()
    /** 出力内の時刻から素材時刻を返し、逆再生では窓の末尾から先頭へ進む。 */
    fun sourceAtLocal(localMillis:Long):Long {
        val local=localMillis.coerceIn(0,durationMillis)
        if(speedCurve)return filmSpeedSourceAtLocal(sourceStartMillis,sourceEndMillis,settings.speedKeyframes,settings.speed,local)
        val delta=(local*settings.speed.toDouble()).roundToLong()
        return if(reverse) (sourceEndMillis-delta).coerceIn(sourceStartMillis,sourceEndMillis)
        else (sourceStartMillis+delta).coerceIn(sourceStartMillis,sourceEndMillis)
    }
    /** 素材時刻から出力内の時刻を返す。 */
    fun localAtSource(sourceMillis:Long):Long {
        val source=sourceMillis.coerceIn(sourceStartMillis,sourceEndMillis)
        if(speedCurve)return filmSpeedLocalAtSource(sourceStartMillis,sourceEndMillis,settings.speedKeyframes,settings.speed,source)
        val delta=if(reverse) sourceEndMillis-source else source-sourceStartMillis
        return (delta/settings.speed.toDouble()).roundToLong().coerceIn(0,durationMillis)
    }
    // 共通の境界時刻を差し引き、分割による丸め誤差の累積を防ぐ。
    val durationMillis get() = if(speedCurve)
        filmSpeedOutputDuration(sourceStartMillis,sourceEndMillis,settings.speedKeyframes,settings.speed)
    else (((settings.end * sourceDurationMillis).toLong() - (settings.start * sourceDurationMillis).toLong()) / settings.speed.toDouble()).roundToLong().coerceAtLeast(1L)
}
internal data class FilmAudioTrack(val file: ReferencedFile, val offsetMillis: Long = 0L, val startMillis: Long = 0L,
    val endMillis: Long = file.durationMillis, val volume: Float = 1f, val id: String = UUID.randomUUID().toString(), val speed: Float = 1f,
    val fadeInMillis:Long=0,val fadeOutMillis:Long=0,val keyframes:List<FilmAudioKeyframe> = emptyList(),val sourceFade:FilmSourceFade?=null,
    val audioEnhancement:FilmAudioEnhancement=FilmAudioEnhancement()) {
    init { require(fadeInMillis>=0 && fadeOutMillis>=0) }
    init { require(speed.isFinite() && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM) }
    init { require(keyframes.size<=32 && keyframes.all { it.timeMillis<=file.durationMillis } && keyframes.zipWithNext().all { (a,b)->a.timeMillis<b.timeMillis }) }
}
internal enum class FilmTitleAlignment { Left, Center, Right }
internal const val FILM_TITLE_TEXT_WIDTH_MINIMUM=0.2f

internal fun parseFilmTitleHexColor(value: String): Int? {
    val digits = value.trim().removePrefix("#")
    if (digits.length != 6 || digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return 0xFF000000.toInt() or digits.toInt(16)
}

internal fun filmTitleColorHex(color: Int): String =
    (color and 0x00FFFFFF).toString(16).uppercase(Locale.ROOT).padStart(6, '0')

internal data class FilmTitle(val text: String, val startMillis: Long = 0L, val endMillis: Long = 3000L,
    val x: Float = .5f, val y: Float = .5f, val size: Float = .07f, val color: Int = -1, val background: Int = 0,
    val bold: Boolean = true, val font: String = "sans-serif", val id: String = UUID.randomUUID().toString(),
    val alignment: FilmTitleAlignment = FilmTitleAlignment.Center, val textWidth:Float=1f) {
    init { require(text.length<=500 && startMillis>=0 && endMillis>startMillis && listOf(x,y,size,textWidth).all { it.isFinite() });require(x in 0f..1f && y in 0f..1f && size in .02f.. .3f && textWidth in FILM_TITLE_TEXT_WIDTH_MINIMUM..1f) }
    init { require(font.length<=80 && isFilmFontReference(font)) }

    fun withAppearanceFrom(source: FilmTitle): FilmTitle = copy(
        size=source.size,
        color=source.color,
        background=source.background,
        bold=source.bold,
        font=source.font
    )

    /** 元タイトルの直後に配置する複製を作り、プロジェクト末尾で尺を切り詰める。 */
    fun duplicateAfter(timelineDurationMillis: Long): FilmTitle? {
        val remainingMillis = timelineDurationMillis - endMillis
        if (remainingMillis <= 0L) return null
        val duplicateDurationMillis = minOf(endMillis - startMillis, remainingMillis)
        if (duplicateDurationMillis <= 0L) return null
        return copy(
            id = UUID.randomUUID().toString(),
            startMillis = endMillis,
            endMillis = endMillis + duplicateDurationMillis
        )
    }
}
internal data class FilmVisualLayer(val file: ReferencedFile, val offsetMillis: Long = 0L, val imageDurationMillis: Long = 3000L,
    val settings: FastEditSettings = FastEditSettings(), val x: Float = .5f, val y: Float = .5f,
    val scale: Float = .5f, val opacity: Float = 1f, val visible: Boolean = true, val id: String = UUID.randomUUID().toString(),
    val keyframes:List<FilmVisualKeyframe> = emptyList(),val rotation:Float=0f,val linkedMainClipId:String?=null,val mainTrackContent:Boolean=false,
    val cutoutFile:ReferencedFile?=null,val videoCutoutFile:ReferencedFile?=null) {
    init { require(file.type!=ReferencedMediaType.Audio && offsetMillis>=0 && imageDurationMillis>0);require(settings.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM && settings.start>=0 && settings.end<=1 && settings.end>settings.start);require(listOf(x,y,scale,opacity).all { it.isFinite() } && x in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX && y in FILM_VISUAL_POSITION_MIN..FILM_VISUAL_POSITION_MAX && scale in FILM_VISUAL_SCALE_MIN..FILM_VISUAL_SCALE_MAX && opacity in 0f..1f) }
    init { require(keyframes.size<=32 && keyframes.zipWithNext().all { (a,b)->a.time<b.time }) }
    init { require(rotation.isFinite() && rotation in -360f..360f) }
    init { require(linkedMainClipId==null || linkedMainClipId.isNotBlank()) }
    init { require(!mainTrackContent || linkedMainClipId!=null) }
    init { require(mainTrackContent || linkedMainClipId!=null || (x in 0f..1f && y in 0f..1f && scale in .1f..2f && keyframes.all { it.pose.x in 0f..1f && it.pose.y in 0f..1f && it.pose.scale in .1f..2f })) }
    init { require(cutoutFile==null || (file.type==ReferencedMediaType.Image && cutoutFile.type==ReferencedMediaType.Image)) }
    init { require(videoCutoutFile==null || (file.type==ReferencedMediaType.Video &&
        videoCutoutFile.type==ReferencedMediaType.Video && videoCutoutFile.mimeType=="video/webm")) }
    /** 背景除去中は透過素材（PNG／WebM）を表示し、復元時は元の素材へ戻す。 */
    val renderFile get()=videoCutoutFile ?: cutoutFile ?: file
    val durationMillis get() = if(file.type==ReferencedMediaType.Image)imageDurationMillis else
        (((settings.end * file.durationMillis).toLong() - (settings.start * file.durationMillis).toLong()) / settings.speed.toDouble()).roundToLong().coerceAtLeast(1L)
}
internal data class FilmProject(
    val clips: List<FilmClip>,
    val audio: List<FilmAudioTrack> = emptyList(),
    val selectedId: String = clips.first().id,
    val titles: List<FilmTitle> = emptyList(),
    val visuals: List<FilmVisualLayer> = emptyList(),
    val exportSettings: FilmExportSettings = FilmExportSettings(),
    val captions: FilmCaptions = FilmCaptions(),
    val introTransition: FilmTransition = FilmTransition.Cut,
    val outroTransition: FilmTransition = FilmTransition.Cut,
    val introTransitionSec: Float = 0.5f,
    val outroTransitionSec: Float = 0.5f,
) {
    init {
        require(clips.isNotEmpty() && clips.size<=64 && audio.size<=8 && titles.size<=32 && visuals.size<=8)
        require(clips.all { it.file.type == ReferencedMediaType.Video && it.file.durationMillis > 0 })
        require(introTransitionSec.isFinite() && introTransitionSec in 0f..5f)
        require(outroTransitionSec.isFinite() && outroTransitionSec in 0f..5f)
    }
    val selected get() = clips.firstOrNull { it.id == selectedId } ?: clips.first()
    val durationMillis get() = clips.sumOf { it.durationMillis } - clips.indices.sumOf(::overlapAfter)
    fun transitionMaximumAfter(index:Int):Long {
        if(index !in 0 until clips.lastIndex)return 0
        val clip=clips[index]
        // 逆再生の面は接続相手のプレビュー再生方向が一致しないため、接続を許可しない。
        if(clip.reverse || clips[index+1].reverse)return 0
        if(clip.mainVisualLayerId!=null || clips[index+1].mainVisualLayerId!=null)return 0
        val replacementBody=if(clip.replacementRemainder)clips.getOrNull(index-1)?.takeUnless { it.replacementRemainder } else null
        val previousDuration=if(replacementBody!=null)
            (replacementBody.durationMillis+clip.durationMillis-overlapAfter(index-1)).coerceAtLeast(0L)
        else clip.durationMillis
        return minOf(previousDuration/2,clips[index+1].durationMillis/2).coerceAtLeast(0L)
    }
    fun canEditTransitionAfter(index:Int):Boolean {
        if(index !in 0 until clips.lastIndex)return false
        val clip=clips[index]
        return transitionMaximumAfter(index)>=FILM_TRANSITION_MINIMUM_MILLIS || clip.transition!=FilmTransition.Cut
    }
    fun overlapAfter(index: Int):Long {
        if(index !in 0 until clips.lastIndex || clips[index].transition==FilmTransition.Cut)return 0
        return clips[index].transitionMillis.coerceIn(0,transitionMaximumAfter(index)).takeIf { it>=FILM_TRANSITION_MINIMUM_MILLIS } ?: 0
    }
    fun offsetOf(id: String):Long {
        val index=clips.indexOfFirst { it.id==id }.takeIf { it>=0 } ?: return durationMillis
        return (0 until index).sumOf { clips[it].durationMillis-overlapAfter(it) }
    }
    /** 全クリップ間の接続へ同一のトランジションを一括適用する。接続不可の境界はCutを維持する。 */
    fun applyTransitionToAll(type: FilmTransition, transitionMillis: Long = 300L): FilmProject {
        val clampedMillis = transitionMillis.coerceAtLeast(0L)
        val updated = clips.mapIndexed { index, clip ->
            if (index >= clips.lastIndex) {
                if (type == FilmTransition.Cut) clip.copy(transition = FilmTransition.Cut) else clip
            } else if (type == FilmTransition.Cut) {
                clip.copy(transition = FilmTransition.Cut)
            } else {
                val maxOverlap = transitionMaximumAfter(index)
                if (maxOverlap >= FILM_TRANSITION_MINIMUM_MILLIS) {
                    clip.copy(
                        transition = type,
                        transitionMillis = clampedMillis.coerceIn(FILM_TRANSITION_MINIMUM_MILLIS, maxOverlap),
                    )
                } else {
                    clip.copy(transition = FilmTransition.Cut)
                }
            }
        }
        return copy(clips = updated)
    }
    fun update(settings: FastEditSettings):FilmProject {
        val updatedClips=clips.map { if(it.id==selected.id)it.copy(settings=settings,reverse=if(settings.audioEnhancement.enabled)false else it.reverse) else it }
        val layerId=selected.mainVisualLayerId ?: return copy(clips=updatedClips)
        val layer=visuals.firstOrNull { it.id==layerId && it.linkedMainClipId==selected.id } ?: return copy(clips=updatedClips)
        if (!layer.mainTrackContent) {
            // 合成レイヤーの個別設定は、クリップで変更した項目だけ同期する。
            val previous = selected.settings
            val effectChanged = settings.clipEffect != previous.clipEffect ||
                settings.clipEffectIntensity != previous.clipEffectIntensity
            val visualSettings = layer.settings.copy(
                manualCrop = if (settings.manualCrop != previous.manualCrop)
                    settings.manualCrop else layer.settings.manualCrop,
                clipEffect = if (effectChanged) settings.clipEffect else layer.settings.clipEffect,
                clipEffectIntensity = if (effectChanged) settings.clipEffectIntensity else layer.settings.clipEffectIntensity,
                opacity = if (settings.opacity != previous.opacity) settings.opacity else layer.settings.opacity,
            )
            if (visualSettings == layer.settings) return copy(clips=updatedClips)
            return copy(clips=updatedClips, visuals=visuals.map {
                if (it.id == layerId) it.copy(settings=visualSettings) else it
            })
        }
        val synced=layer.copy(settings=layer.settings.copy(start=settings.start,end=settings.end,speed=settings.speed,
            rotation=settings.rotation,brightness=settings.brightness,saturation=settings.saturation,mirror=settings.mirror,flip=settings.flip,contrast=settings.contrast,
            shadows=settings.shadows,midtones=settings.midtones,highlights=settings.highlights,
            filterPreset=settings.filterPreset,filterIntensity=settings.filterIntensity,audioEnhancement=settings.audioEnhancement,vignette=settings.vignette,grain=settings.grain,scaleMode=settings.scaleMode,clipEffect=settings.clipEffect,clipEffectIntensity=settings.clipEffectIntensity,manualCrop=settings.manualCrop,opacity=settings.opacity))
        return copy(clips=updatedClips,visuals=visuals.map { if(it.id==layerId)synced else it })
    }
    fun canSplitSelected(positionInSource:Long):Boolean {
        val clip=selected
        // 逆再生の分割は前後半の再生順を入れ替える必要があり、単純な2クリップでは表せない。
        if(clip.reverse || clip.speedCurve)return false
        if(clips.size>=64 || splitFilmWindow(clip.sourceDurationMillis,clip.settings.start,clip.settings.end,positionInSource,
                filmMinimumSourceFrame(clip.settings.speed,exportSettings.frameRate))==null)return false
        val layer=clip.mainVisualLayerId?.let { id -> visuals.firstOrNull { it.id==id && it.linkedMainClipId==clip.id } } ?: return true
        if(visuals.size>=8 || layer.settings.start!=clip.settings.start || layer.settings.end!=clip.settings.end || layer.settings.speed!=clip.settings.speed)return false
        val sourceStart=(clip.settings.start*clip.sourceDurationMillis).toLong()
        val split=splitFilmWindow(clip.sourceDurationMillis,clip.settings.start,clip.settings.end,positionInSource,
            filmMinimumSourceFrame(clip.settings.speed,exportSettings.frameRate)) ?: return false
        val localTime=(((split*clip.sourceDurationMillis).toLong()-sourceStart)/clip.settings.speed.toDouble()).roundToLong()
        return layer.keyframes.count { it.time<localTime }<32
    }
    fun canMoveSelectedToOverlay():Boolean {
        val layerId=selected.mainVisualLayerId
        if(layerId!=null && visuals.any { it.id==layerId && it.linkedMainClipId==selected.id })
            return visuals.first { it.id==layerId }.mainTrackContent
        if(selected.reverse || selected.speedCurve || selected.freeze!=null || isFilmBlankClip(selected.file) || visuals.size>=8)return false
        val index=clips.indexOf(selected)
        return index>=0 && selected.transition==FilmTransition.Cut &&
            (index==0 || clips[index-1].transition==FilmTransition.Cut) &&
            overlapAfter(index)==0L && (index==0 || overlapAfter(index-1)==0L)
    }
    fun canAutoReframeSelected():Boolean {
        if(selected.reverse || selected.speedCurve || selected.freeze!=null || selected.sourcePhoto!=null || isFilmBlankClip(selected.file))return false
        val layerId=selected.mainVisualLayerId
        return if(layerId!=null)visuals.any { it.id==layerId && it.linkedMainClipId==selected.id }
        else canMoveSelectedToOverlay()
    }
    fun applyAutoReframeSelected(keyframes:List<FilmVisualKeyframe>):FilmProject {
        require(canAutoReframeSelected() && keyframes.size in 2..32)
        val base=if(selected.mainVisualLayerId==null)moveSelectedToOverlay() else this
        val layerId=base.selected.mainVisualLayerId ?: error("メイン映像レイヤーを作成できませんでした")
        val layer=base.visuals.firstOrNull { it.id==layerId && it.linkedMainClipId==base.selected.id }
            ?: error("選択クリップの映像レイヤーがありません")
        val first=keyframes.first().pose
        val updated=layer.copy(x=first.x,y=first.y,scale=first.scale,opacity=1f,rotation=0f,keyframes=keyframes)
        return base.copy(visuals=base.visuals.map { if(it.id==layerId)updated else it })
    }
    fun moveSelectedToOverlay():FilmProject {
        val clip=selected
        val current=clip.mainVisualLayerId?.let { id -> visuals.firstOrNull { it.id==id && it.linkedMainClipId==clip.id } }
        if(current!=null)return if(current.mainTrackContent)copy(visuals=visuals.map { if(it.id==current.id)it.copy(mainTrackContent=false) else it }) else this
        if(!canMoveSelectedToOverlay())return this
        val layerId=UUID.randomUUID().toString()
        val layer=FilmVisualLayer(clip.file,offsetMillis=offsetOf(clip.id),settings=clip.settings.copy(volume=0f),
            x=.5f,y=.5f,scale=1f,opacity=1f,id=layerId,linkedMainClipId=clip.id)
        return copy(clips=clips.map { if(it.id==clip.id)it.copy(mainVisualLayerId=layerId) else it },visuals=visuals+layer)
    }
    fun canMoveSelectedToMain():Boolean = selected.mainVisualLayerId?.let { layerId ->
        visuals.any { it.id==layerId && it.linkedMainClipId==selected.id && !it.mainTrackContent }
    } ?: false
    fun moveSelectedToMain():FilmProject {
        if(!canMoveSelectedToMain())return this
        val layerId=selected.mainVisualLayerId
        return copy(visuals=visuals.map { if(it.id==layerId)it.copy(mainTrackContent=true) else it })
    }
    fun isMainTrackVisual(layerId:String):Boolean = visuals.any { layer ->
        layer.id==layerId && layer.mainTrackContent && clips.any { clip -> clip.mainVisualLayerId==layerId && layer.linkedMainClipId==clip.id }
    }
    fun move(id: String, destination: Int): FilmProject {
        val from = clips.indexOfFirst { it.id == id }; if (from < 0) return this
        val reordered = clips.toMutableList(); val clip = reordered.removeAt(from)
        val target=destination.coerceIn(0,reordered.size)
        if(target==from)return this
        reordered.add(target,clip)
        val normalized=reordered.mapIndexed { index,current ->
            val touchesMainVisual=index<reordered.lastIndex &&
                (current.mainVisualLayerId!=null || reordered[index+1].mainVisualLayerId!=null)
            val touchesReversed=index<reordered.lastIndex && (current.reverse || reordered[index+1].reverse)
            if((touchesMainVisual || touchesReversed) && current.transition!=FilmTransition.Cut)current.copy(transition=FilmTransition.Cut) else current
        }
        return copy(clips = normalized)
    }
    fun replacementTargetDuration():Long {
        val index=clips.indexOf(selected)
        val existingRemainder=clips.getOrNull(index+1)?.takeIf { it.replacementRemainder }
        return selected.durationMillis+(existingRemainder?.durationMillis ?: 0L)
    }
    fun replacementRemainderDuration(file:ReferencedFile):Long? {
        if(file.type!=ReferencedMediaType.Video || file.durationMillis<=0 || selected.replacementRemainder)return null
        val targetDuration=replacementTargetDuration()
        return (targetDuration-replacementBody(selected,file,targetDuration).durationMillis).coerceAtLeast(0L)
    }
    fun canReplaceSelected(file:ReferencedFile):Boolean {
        if(selected.speedCurve)return false
        val remainder=replacementRemainderDuration(file) ?: return false
        val index=clips.indexOf(selected)
        val hasExistingRemainder=clips.getOrNull(index+1)?.replacementRemainder==true
        return remainder==0L || hasExistingRemainder || clips.size<64
    }
    fun replaceSelected(file:ReferencedFile,remainderFile:ReferencedFile?=null,sourcePhoto:ReferencedFile?=null):FilmProject {
        if(!canReplaceSelected(file))return this
        require(sourcePhoto==null || sourcePhoto.type==ReferencedMediaType.Image)
        val index=clips.indexOf(selected)
        val previous=selected
        val oldRemainder=clips.getOrNull(index+1)?.takeIf { it.replacementRemainder }
        val targetDuration=previous.durationMillis+(oldRemainder?.durationMillis ?: 0L)
        val bodyPlan=replacementBody(previous,file,targetDuration)
        val tailDuration=(targetDuration-bodyPlan.durationMillis).coerceAtLeast(0L)
        if(tailDuration>0 && (remainderFile==null || remainderFile.durationMillis<=0 || remainderFile.type!=ReferencedMediaType.Video))return this
        val outgoing=oldRemainder?.transition ?: previous.transition
        val keepReverse=previous.reverse && sourcePhoto==null
        val bodyId=previous.id
        val body=previous.copy(file=file,settings=bodyPlan.settings,transition=if(tailDuration>0 || keepReverse)FilmTransition.Cut else outgoing,
            freeze=null,audioKeyframes=remapAudioKeyframes(previous,bodyPlan.sourceDurationMillis),
            fades=remapFades(previous,bodyPlan.sourceDurationMillis),replacementRemainder=false,sourcePhoto=sourcePhoto,
            reverse=keepReverse)
        val tail=if(tailDuration>0)FilmClip(requireNotNull(remainderFile),FastEditSettings(volume=0f),transition=outgoing,
            transitionMillis=oldRemainder?.transitionMillis ?: previous.transitionMillis,replacementRemainder=true) else null
        val updatedClips=buildList {
            clips.forEachIndexed { clipIndex,clip ->
                if(clipIndex==index) { add(body);tail?.let(::add) }
                else if(clipIndex!=index+1 || oldRemainder==null)add(clip)
            }
        }
        val updatedVisuals=if(previous.mainVisualLayerId==null)visuals else visuals.map { layer ->
            if(layer.id==previous.mainVisualLayerId && layer.linkedMainClipId==previous.id)
                layer.copy(file=sourcePhoto ?: file,imageDurationMillis=if(sourcePhoto!=null)bodyPlan.durationMillis else layer.imageDurationMillis,
                    cutoutFile=null,videoCutoutFile=null,
                    settings=layer.settings.copy(start=if(sourcePhoto!=null)0f else body.settings.start,end=if(sourcePhoto!=null)1f else body.settings.end,
                        speed=if(sourcePhoto!=null)1f else body.settings.speed,scaleMode=body.settings.scaleMode))
            else layer
        }
        return copy(clips=updatedClips,visuals=updatedVisuals,selectedId=bodyId)
    }
    fun split(positionInSource: Long): FilmProject {
        if(!canSplitSelected(positionInSource))return this
        val clip = selected
        val split = splitFilmWindow(clip.sourceDurationMillis,clip.settings.start,clip.settings.end,positionInSource,
            filmMinimumSourceFrame(clip.settings.speed,exportSettings.frameRate)) ?: return this
        val left = clip.copy(settings = clip.settings.copy(end = split), transition = FilmTransition.Cut)
        val linkedLayer=clip.mainVisualLayerId?.let { id -> visuals.firstOrNull { it.id==id && it.linkedMainClipId==clip.id } }
        val rightId=UUID.randomUUID().toString()
        val rightLayerId=linkedLayer?.let { UUID.randomUUID().toString() }
        val right=clip.copy(settings = clip.settings.copy(start = split), id = rightId,mainVisualLayerId=rightLayerId)
        val updatedVisuals=if(linkedLayer==null)visuals else {
            val splitTime=left.durationMillis
            val splitPose=linkedLayer.poseAt(splitTime)
            if(linkedLayer.keyframes.count { it.time<splitTime }>=32)return this
            val endKey=FilmVisualKeyframe(splitTime,splitPose,linkedLayer.keyframes.lastOrNull { it.time<splitTime }?.curve ?: FilmKeyframeCurve.Linear)
            val leftLayer=linkedLayer.copy(settings=linkedLayer.settings.copy(end=split),keyframes=linkedLayer.keyframes.filter { it.time<splitTime }+endKey)
            val rightKeys=(linkedLayer.keyframes.filter { it.time>splitTime }.map { it.copy(time=it.time-splitTime) })
            val rightLayer=linkedLayer.copy(id=rightLayerId!!,offsetMillis=linkedLayer.offsetMillis+splitTime,
                settings=linkedLayer.settings.copy(start=split),x=splitPose.x,y=splitPose.y,scale=splitPose.scale,
                opacity=splitPose.opacity,rotation=splitPose.rotation,keyframes=rightKeys,linkedMainClipId=rightId)
            visuals.map { if(it.id==linkedLayer.id)leftLayer else it }+rightLayer
        }
        return copy(clips = clips.flatMap { if(it.id == clip.id) listOf(left,right) else listOf(it) },visuals=updatedVisuals,selectedId = right.id)
    }
    fun removeSelected(): FilmProject {
        if(clips.size == 1) return this
        val index=clips.indexOf(selected);val remaining=clips.filterNot { it.id == selected.id }
        return copy(clips=remaining,selectedId=remaining[index.coerceAtMost(remaining.lastIndex)].id)
    }
    fun duplicateSelected(): FilmProject {
        val linkedLayer=selected.mainVisualLayerId?.let { id -> visuals.firstOrNull { it.id==id && it.linkedMainClipId==selected.id } }
        if (clips.size >= 64 || linkedLayer!=null && visuals.size>=8) return this
        val duplicateId=UUID.randomUUID().toString()
        val duplicateLayerId=linkedLayer?.let { UUID.randomUUID().toString() }
        val duplicate = selected.copy(id = duplicateId,mainVisualLayerId=duplicateLayerId,transition=if(selected.reverse)FilmTransition.Cut else selected.transition)
        val index = clips.indexOf(selected)
        val duplicateLayer=linkedLayer?.copy(id=duplicateLayerId!!,offsetMillis=offsetOf(selected.id)+selected.durationMillis,
            linkedMainClipId=duplicateId)
        return copy(clips = clips.toMutableList().apply { add(index + 1, duplicate) },
            visuals=if(duplicateLayer==null)visuals else visuals+duplicateLayer,selectedId = duplicate.id)
    }
    fun extractSelectedAudio(): FilmProject {
        if (audio.size >= 8 || selected.settings.volume == 0f || selected.reverse || selected.freeze!=null || selected.sourcePhoto!=null) return this
        val clip = selected
        val index=clips.indexOf(clip)
        val track = FilmAudioTrack(clip.file.copy(type = ReferencedMediaType.Audio), offsetMillis = offsetOf(clip.id),
            startMillis = (clip.settings.start * clip.file.durationMillis).toLong(),
            endMillis = (clip.settings.end * clip.file.durationMillis).toLong(), volume = clip.settings.volume, speed = clip.settings.speed,
            fadeInMillis=if(index>0)overlapAfter(index-1) else 0,fadeOutMillis=overlapAfter(index),keyframes=clip.audioKeyframes,sourceFade=clip.fades.audio)
        return update(clip.settings.copy(volume = 0f)).copy(audio = audio + track)
    }
    fun insertFreeze(positionInSource:Long,duration:Long):FilmProject {
        val clip=selected
        if(clip.reverse || clip.speedCurve || clip.freeze!=null || clip.mainVisualLayerId!=null || clips.size>=64)return this
        val left=(clip.settings.start*clip.file.durationMillis).toLong()
        val right=(clip.settings.end*clip.file.durationMillis).toLong()
        val position=positionInSource.coerceIn(left,(right-1).coerceAtLeast(left))
        val minimum=filmMinimumSourceFrame(clip.settings.speed,exportSettings.frameRate)
        val fraction=position.toFloat()/clip.file.durationMillis
        val before=if(position-left>=minimum)clip.copy(settings=clip.settings.copy(end=fraction),transition=FilmTransition.Cut) else null
        val after=if(right-position>=minimum)clip.copy(settings=clip.settings.copy(start=if(before==null)clip.settings.start else fraction),id=if(before==null)clip.id else UUID.randomUUID().toString()) else null
        val frozen=clip.copy(settings=clip.settings.copy(start=0f,end=1f,speed=1f,volume=0f),id=UUID.randomUUID().toString(),transition=FilmTransition.Cut,freeze=FilmFreeze(position,duration,clip.fades.video?.gain(position.toDouble()) ?: 1f),audioKeyframes=emptyList(),fades=FilmClipFades())
        val replacement=if(after==null)listOf(clip.copy(transition=FilmTransition.Cut),frozen.copy(transition=clip.transition,transitionMillis=clip.transitionMillis)) else listOfNotNull(before,frozen,after)
        if(clips.size-1+replacement.size>64)return this
        return copy(clips=clips.flatMap { if(it.id==clip.id)replacement else listOf(it) },selectedId=frozen.id)
    }
    /** 逆再生の可否。音声エンハンス・フリーズ・静止画置換・分割とは併用しない。 */
    fun canReverseSelected():Boolean = selected.let { !it.speedCurve && it.freeze==null && it.sourcePhoto==null && it.mainVisualLayerId==null && !it.replacementRemainder }
    /** 逆再生を切り替え、有効にするときは競合する音声エンハンスと接続を解除する。 */
    fun withReverseSelected():FilmProject {
        val clip=selected
        if(!canReverseSelected())return this
        val turnedOn=!clip.reverse
        val settings=if(turnedOn)clip.settings.copy(audioEnhancement=FilmAudioEnhancement()) else clip.settings
        val updated=clips.mapIndexed { index,item ->
            val selectedItem=if(item.id==clip.id)item.copy(reverse=turnedOn,settings=settings) else item
            // 逆再生の面に触れる接続は、前後どちらの行でも解除する。
            val touches=item.id==clip.id || clips.getOrNull(index+1)?.id==clip.id
            if(turnedOn && touches && selectedItem.transition!=FilmTransition.Cut)selectedItem.copy(transition=FilmTransition.Cut) else selectedItem
        }
        return copy(clips=updated)
    }
    fun canInsertFreeze(positionInSource:Long):Boolean {
        val clip=selected
        if(clip.reverse || clip.speedCurve || clip.freeze!=null || clip.mainVisualLayerId!=null)return false
        val left=(clip.settings.start*clip.file.durationMillis).toLong();val right=(clip.settings.end*clip.file.durationMillis).toLong()
        val position=positionInSource.coerceIn(left,(right-1).coerceAtLeast(left))
        val minimum=filmMinimumSourceFrame(clip.settings.speed,exportSettings.frameRate)
        val added=if(position-left>=minimum && right-position>=minimum)2 else 1
        return clips.size+added<=64
    }
}

/** ブランククリップの解像度をキャンバス比率から算出する。 */
internal fun filmBlankDimensions(ratio: FilmCanvasRatio): Pair<Int, Int> = when (ratio) {
    FilmCanvasRatio.Original, FilmCanvasRatio.Landscape -> 1920 to 1080
    FilmCanvasRatio.Square -> 1080 to 1080
    FilmCanvasRatio.Portrait -> 1080 to 1920
    FilmCanvasRatio.Photo -> 1080 to 1350
}

/** 単色ブランククリップかどうかを判定する。 */
internal fun isFilmBlankClip(file: ReferencedFile): Boolean =
    file.mimeType == FILM_BLANK_CLIP_MIME_TYPE

/** 単色ブランククリップから "#RRGGBB" 形式のカラーコードを取得する。 */
internal fun filmBlankClipColor(file: ReferencedFile): String? {
    if (!isFilmBlankClip(file)) return null
    val raw = file.name.removePrefix("blank_").substringBefore("_")
    return parseFilmTitleHexColor(raw)?.let { "#${filmTitleColorHex(it)}" } ?: "#000000"
}

/**
 * 指定時間・背景色・アスペクト比を持つ単色ブランククリップを生成する。
 */
internal fun createFilmBlankClip(
    durationMs: Long = 3000L,
    colorHex: String = "#000000",
    ratio: FilmCanvasRatio = FilmCanvasRatio.Landscape,
    uri: Uri = Uri.parse("essential://blank/${colorHex.trim().removePrefix("#")}/${ratio.name}"),
): FilmClip {
    require(durationMs > 0L) { "ブランククリップの長さは1ms以上である必要があります" }
    val parsedColor = requireNotNull(parseFilmTitleHexColor(colorHex)) { "カラーコードが不正です: $colorHex" }
    val hexDigits = filmTitleColorHex(parsedColor)
    val (width, height) = filmBlankDimensions(ratio)
    val file = ReferencedFile(
        uri = uri,
        name = "blank_${hexDigits}_${ratio.name}",
        mimeType = FILM_BLANK_CLIP_MIME_TYPE,
        type = ReferencedMediaType.Video,
        sizeBytes = 0L,
        durationMillis = durationMs,
        frameRate = 30f,
        widthPixels = width,
        heightPixels = height,
    )
    return FilmClip(file = file, settings = FastEditSettings(volume = 0f))
}

internal fun FilmProject.followLinkedVisualsFrom(previous:FilmProject):FilmProject {
    val oldOffsets=previous.clipOffsetsById()
    val clipsWithMainVisualEdits=clips.map { clip ->
        val oldClip=previous.clips.firstOrNull { it.id==clip.id }
        val layer=clip.mainVisualLayerId?.let { id -> visuals.firstOrNull { it.id==id && it.linkedMainClipId==clip.id && it.mainTrackContent } }
        val oldLayer=layer?.let { value -> previous.visuals.firstOrNull { it.id==value.id } }
        if(layer!=null && layer!=oldLayer && clip==oldClip)clip.copy(settings=clip.settings.copy(
            start=layer.settings.start,end=layer.settings.end,speed=layer.settings.speed,rotation=layer.settings.rotation,
            brightness=layer.settings.brightness,saturation=layer.settings.saturation,mirror=layer.settings.mirror,
            flip=layer.settings.flip,contrast=layer.settings.contrast,shadows=layer.settings.shadows,
            midtones=layer.settings.midtones,highlights=layer.settings.highlights,clipEffect=layer.settings.clipEffect,clipEffectIntensity=layer.settings.clipEffectIntensity,manualCrop=layer.settings.manualCrop,opacity=layer.settings.opacity)) else clip
    }
    val current=if(clipsWithMainVisualEdits==clips)this else copy(clips=clipsWithMainVisualEdits)
    val newOffsets=current.clipOffsetsById()
    val updated=current.visuals.mapNotNull { layer ->
        val parentId=layer.linkedMainClipId ?: return@mapNotNull layer
        val newOffset=newOffsets[parentId] ?: return@mapNotNull null
        val oldOffset=oldOffsets[parentId] ?: return@mapNotNull layer
        val clip=current.clips.firstOrNull { it.id==parentId }
        val followsClip=clip?.mainVisualLayerId==layer.id && layer.mainTrackContent
        layer.copy(offsetMillis=(if(followsClip)newOffset else layer.offsetMillis+newOffset-oldOffset).coerceAtLeast(0L),
            settings=if(followsClip)layer.settings.copy(start=clip!!.settings.start,end=clip.settings.end,speed=clip.settings.speed,
                rotation=clip.settings.rotation,brightness=clip.settings.brightness,saturation=clip.settings.saturation,
                mirror=clip.settings.mirror,flip=clip.settings.flip,contrast=clip.settings.contrast,
                shadows=clip.settings.shadows,midtones=clip.settings.midtones,highlights=clip.settings.highlights,clipEffect=clip.settings.clipEffect,clipEffectIntensity=clip.settings.clipEffectIntensity,manualCrop=clip.settings.manualCrop,opacity=clip.settings.opacity) else layer.settings)
    }
    val survivingIds=updated.mapTo(HashSet()) { it.id }
    val updatedClips=current.clips.map { clip -> if(clip.mainVisualLayerId!=null && clip.mainVisualLayerId !in survivingIds)clip.copy(mainVisualLayerId=null) else clip }
    return if(updated==current.visuals && updatedClips==current.clips)current else current.copy(clips=updatedClips,visuals=updated)
}

private data class FilmReplacementBody(val settings:FastEditSettings,val durationMillis:Long,val sourceDurationMillis:Long)

private fun replacementBody(previous:FilmClip,file:ReferencedFile,targetDuration:Long):FilmReplacementBody {
    require(file.type==ReferencedMediaType.Video && file.durationMillis>0 && targetDuration>0)
    val sourceMillis=(targetDuration*previous.settings.speed).roundToLong().coerceIn(1L,file.durationMillis)
    var end=(sourceMillis.toDouble()/file.durationMillis).toFloat().coerceIn(Float.MIN_VALUE,1f)
    var settings=previous.settings.copy(start=0f,end=end)
    var duration=FilmClip(file,settings).durationMillis
    var attempts=0
    while(duration>targetDuration && end>0f && attempts++<8) {
        val included=(end*file.durationMillis).toLong()
        end=((included-1).coerceAtLeast(1).toFloat()/file.durationMillis).coerceIn(Float.MIN_VALUE,1f)
        settings=previous.settings.copy(start=0f,end=end)
        duration=FilmClip(file,settings).durationMillis
    }
    val sourceDuration=(settings.end*file.durationMillis).toLong().coerceAtLeast(1L)
    return FilmReplacementBody(settings,duration.coerceAtMost(targetDuration),sourceDuration)
}

private fun remapAudioKeyframes(clip:FilmClip,newSourceDuration:Long):List<FilmAudioKeyframe> {
    val oldStart=(clip.settings.start*clip.sourceDurationMillis).toLong()
    val oldEnd=(clip.settings.end*clip.sourceDurationMillis).toLong()
    val oldRange=(oldEnd-oldStart).coerceAtLeast(1L)
    return clip.audioKeyframes.filter { it.timeMillis in oldStart..oldEnd }.map {
        it.copy(timeMillis=(((it.timeMillis-oldStart).toDouble()/oldRange)*newSourceDuration).roundToLong().coerceIn(0,newSourceDuration))
    }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }.take(32)
}

private fun remapFades(clip:FilmClip,newSourceDuration:Long):FilmClipFades {
    val oldStart=(clip.settings.start*clip.sourceDurationMillis).toLong()
    val oldEnd=(clip.settings.end*clip.sourceDurationMillis).toLong()
    val oldRange=(oldEnd-oldStart).coerceAtLeast(1L)
    fun remap(fade:FilmSourceFade?):FilmSourceFade? {
        fade ?: return null
        val from=fade.startMillis.coerceIn(oldStart,oldEnd)
        val to=fade.endMillis.coerceIn(oldStart,oldEnd)
        if(to<=from)return null
        val start=(((from-oldStart).toDouble()/oldRange)*newSourceDuration).roundToLong().coerceIn(0,newSourceDuration-1)
        val end=(((to-oldStart).toDouble()/oldRange)*newSourceDuration).roundToLong().coerceIn(start+1,newSourceDuration)
        val duration=end-start
        val fadeIn=(fade.fadeInMillis.toDouble()/oldRange*newSourceDuration).roundToLong().coerceIn(0,duration)
        val fadeOut=(fade.fadeOutMillis.toDouble()/oldRange*newSourceDuration).roundToLong().coerceIn(0,duration)
        return FilmSourceFade(start,end,fadeIn,fadeOut)
    }
    val video=remap(clip.fades.video);val audio=remap(clip.fades.audio)
    return FilmClipFades(video,audio,clip.fades.linked && video==audio)
}

private fun FilmProject.clipOffsetsById():Map<String,Long> {
    val offsets=HashMap<String,Long>(clips.size)
    var position=0L
    clips.forEachIndexed { index,clip ->
        offsets[clip.id]=position
        position+=clip.durationMillis-overlapAfter(index)
    }
    return offsets
}

/** 短すぎる断片を作らず、元素材の座標で分割する。 */
internal fun splitFilmWindow(duration: Long,start:Float,end:Float,position:Long,minimumMillis:Long=100):Float? {
    if(duration<=0)return null
    val left=(duration*start).toLong();val right=(duration*end).toLong()
    if(position-left<minimumMillis || right-position<minimumMillis)return null
    return position.toFloat()/duration
}
internal data class FilmHistoryControls(val canUndo:Boolean,val canRedo:Boolean,val undo:()->Unit,val redo:()->Unit)

internal data class FilmCanvasGeometry(val width:Int,val height:Int) { val aspect get()=width.toFloat()/height }
/** プレビューのキャンバスと書き出しで同じ偶数寸法・縦横比を共有する。 */
internal fun FilmProject.canvasGeometry(
    settings: FilmExportSettings = exportSettings,
    sourceDimensions: Pair<Int, Int> = clips.first().file.let { it.widthPixels to it.heightPixels },
): FilmCanvasGeometry {
    val first=clips.first();val rotated=first.settings.rotation.mod(2)!=0
    val (sourceWidth, sourceHeight) = sourceDimensions
    val w=(if(rotated)sourceHeight else sourceWidth).takeIf { it>0 } ?: 1280
    val h=(if(rotated)sourceWidth else sourceHeight).takeIf { it>0 } ?: 720
    return filmExportGeometry(w,h,settings)
}
internal fun filmExportGeometry(w:Int,h:Int,settings:FilmExportSettings):FilmCanvasGeometry {
    require(w>0 && h>0)
    val aspect=settings.canvasRatio.widthOverHeight?.toDouble() ?: w.toDouble()/h
    // 正方形出力だけは元素材の短辺を上限にし、不要な拡大を避ける。
    val sourceEdge=if(aspect==1.0)minOf(w,h) else maxOf(w,h)
    val longEdge=if(settings.size==FilmExportSize.Automatic)minOf(sourceEdge,1920).toDouble() else settings.size.edge.toDouble()
    val targetWidth=if(aspect>=1.0)longEdge else longEdge*aspect
    val targetHeight=if(aspect>=1.0)longEdge/aspect else longEdge
    return FilmCanvasGeometry((targetWidth.roundToInt()/2*2).coerceAtLeast(2),(targetHeight.roundToInt()/2*2).coerceAtLeast(2))
}
