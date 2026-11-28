package jp.essential.app.feature.fastedit

import java.util.Locale
import java.util.UUID
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class FilmCaption(val text:String,val startMillis:Long,val endMillis:Long,val id:String=UUID.randomUUID().toString()) {
    init { require(text.length<=500 && startMillis>=0 && endMillis>startMillis && id.isNotEmpty() && id.length<=128) }
}

/** 時刻はトリム済みPCMの先頭からのミリ秒。 */
internal data class FilmSpeechSegment(val text: String, val startMillis: Long, val endMillis: Long)

/** PCMの完全な無音だけを省き、発話の前後に80ms分の余白を残す。 */
internal fun filmSpeechWindow(samples: FloatArray, sampleRate: Int): IntRange? {
    val first = samples.indexOfFirst { it != 0f }
    if (first < 0) return null
    val last = samples.indexOfLast { it != 0f }
    val margin = sampleRate * 80 / 1000
    return (first - margin).coerceAtLeast(0)..(last + margin).coerceAtMost(samples.lastIndex)
}

/** 10秒付近に160ms以上の低音量区間があれば、その内側で窓を分ける。 */
internal fun filmSpeechWindowBoundary(samples: FloatArray, sampleRate: Int): Int {
    val preferred = sampleRate * 10
    if (samples.size <= preferred) return samples.size
    val minimumSilence = sampleRate * 160 / 1000
    val frameSize = (sampleRate / 100).coerceAtLeast(1)
    val peak = samples.maxOf { kotlin.math.abs(it) }
    // AACの微小な残留音は許容し、全体が小さい発話では閾値も下げる。
    val quietRms = minOf(0.01f, peak * 0.03f)
    val quietEnergy = quietRms * quietRms * frameSize
    var silenceLength = 0
    var nearest = preferred
    var distance = Int.MAX_VALUE
    for (start in sampleRate * 8..samples.size - frameSize step frameSize) {
        val end = start + frameSize
        var energy = 0f
        for (index in start until end) energy += samples[index] * samples[index]
        silenceLength = if (energy <= quietEnergy) silenceLength + frameSize else 0
        if (silenceLength < minimumSilence) continue
        val split = end - minimumSilence / 2
        val candidateDistance = kotlin.math.abs(split - preferred)
        if (candidateDistance < distance) {
            nearest = split
            distance = candidateDistance
        }
    }
    return nearest
}

/** 16bit PCMを順に読み、無音境界より後の先読み分を次の窓へ残す。 */
internal class FilmSpeechPcmWindows(private val input: InputStream, private val sampleRate: Int) {
    private val bytes = ByteArray(sampleRate * 2 * 12)
    private var buffered = 0

    fun read(): FloatArray? {
        var count = buffered
        while (count < bytes.size) {
            val read = input.read(bytes, count, bytes.size - count)
            if (read < 0) break
            count += read
        }
        if (count == 0) return null
        require(count % 2 == 0) { "PCMの末尾が欠けています" }
        val source = ByteBuffer.wrap(bytes, 0, count).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val candidate = FloatArray(source.remaining()) { source.get() / 32768f }
        val boundary = if (count == bytes.size) filmSpeechWindowBoundary(candidate, sampleRate) else candidate.size
        buffered = count - boundary * 2
        if (buffered > 0) bytes.copyInto(bytes, endIndex = count, startIndex = boundary * 2)
        return if (boundary == candidate.size) candidate else candidate.copyOf(boundary)
    }
}

internal fun filmSpeechCaptions(
    segments: List<FilmSpeechSegment>, clip: FilmClip, timelineOffset: Long, availableCues: Int,
): List<FilmCaption> {
    require(!clip.reverse)
    val sourceStart = clip.sourceStartMillis
    val sourceEnd = clip.sourceEndMillis
    val speedCurve = if (clip.speedCurve && sourceEnd > sourceStart) {
        filmSpeedSegments(sourceStart, sourceEnd, clip.settings.speedKeyframes, clip.settings.speed)
    } else null
    return filmSpeechCaptions(segments, sourceEnd - sourceStart, timelineOffset, availableCues) {
        if (speedCurve == null) clip.localAtSource(sourceStart + it)
        else filmSpeedLocalAtSource(speedCurve, sourceStart + it)
    }
}

internal fun filmSpeechCaptions(
    segments: List<FilmSpeechSegment>, duration: Long, timelineOffset: Long, availableCues: Int,
    outputTime: (Long) -> Long,
): List<FilmCaption> {
    require(timelineOffset >= 0 && availableCues in 0..1000)
    if (duration <= 0 || availableCues == 0) return emptyList()
    return segments.sortedBy { it.startMillis }.asSequence().mapNotNull { segment ->
        val text = segment.text.trim()
        if (!text.codePoints().anyMatch { Character.isLetterOrDigit(it) }) return@mapNotNull null
        val start = outputTime(segment.startMillis.coerceIn(0, duration))
        val end = outputTime(segment.endMillis.coerceIn(0, duration))
        if (end <= start) return@mapNotNull null
        val shortened = text.take(500).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
        if (shortened.isEmpty()) return@mapNotNull null
        FilmCaption(shortened, timelineOffset + start, timelineOffset + end)
    }.take(availableCues).toList()
}
internal data class FilmCaptionStyle(val size:Float=.05f,val y:Float=.85f,val color:Int=-1,val background:Int=0x99000000.toInt(),
    val bold:Boolean=true,val font:String="sans-serif") {
    init { require(size.isFinite() && size in .02f.. .12f && y.isFinite() && y in 0f..1f && font in listOf("sans-serif","serif","monospace")) }
}
internal data class FilmCaptions(val cues:List<FilmCaption> = emptyList(),val style:FilmCaptionStyle=FilmCaptionStyle(),val enabled:Boolean=true) {
    init { require(cues.size<=1000 && cues.map { it.id }.distinct().size==cues.size) }
    fun activeText(position:Long)=if(!enabled)"" else cues.filter { position>=it.startMillis && position<it.endMillis && it.text.isNotBlank() }
        .sortedWith(compareBy<FilmCaption> { it.startMillis }.thenBy { it.endMillis }).joinToString("\n") { it.text }
}
internal fun filmCaptionTime(time:Long):String {
    require(time>=0)
    return String.format(Locale.ROOT,"%02d:%02d:%02d,%03d",time/3600000,time/60000%60,time/1000%60,time%1000)
}
private val captionTimePattern=Regex("^(\\d{1,4}):([0-5]\\d):([0-5]\\d)[,.](\\d{3})$")
internal fun parseFilmCaptionTime(value:String):Long? {
    val fields=captionTimePattern.matchEntire(value.trim())?.groupValues ?: return null
    return fields[1].toLong()*3600000+fields[2].toLong()*60000+fields[3].toLong()*1000+fields[4].toLong()
}
private const val srtBlankLineMarker = '\u00A0'

/** SRTをプレーンテキストとして読み、既知の装飾タグと位置指定は描画へ持ち込まない。 */
internal fun parseFilmSrt(value:String):List<FilmCaption> {
    require(value.length<=2*1024*1024) { "字幕ファイルが大きすぎます" }
    val normalized=value.removePrefix("\uFEFF").replace("\r\n","\n").replace('\r','\n').trim { it.isWhitespace() && it != srtBlankLineMarker }
    if(normalized.isEmpty())return emptyList()
    val blocks=normalized.split(Regex("\\n[\\t ]*\\n+"))
    require(blocks.size<=1000) { "字幕は1000件までです" }
    return blocks.mapIndexed { index,block ->
        val lines=block.lines();val timingIndex=if(lines.first().trim().all { it.isDigit() })1 else 0
        require(lines.size>timingIndex+1) { "字幕${index+1}の形式が不正です" }
        val timing=Regex("^\\s*(\\d{1,4}:[0-5]\\d:[0-5]\\d[,.]\\d{3})\\s*-->\\s*(\\d{1,4}:[0-5]\\d:[0-5]\\d[,.]\\d{3})(?:\\s+.*)?$").matchEntire(lines[timingIndex])
        require(timing!=null) { "字幕${index+1}の時刻が不正です" }
        val start=parseFilmCaptionTime(timing.groupValues[1])!!;val end=parseFilmCaptionTime(timing.groupValues[2])!!
        require(end>start) { "字幕${index+1}の終了時刻を確認してください" }
        val text=lines.drop(timingIndex+1).joinToString("\n") { line ->
            if (line.endsWith(srtBlankLineMarker) && line.isBlank()) line.dropLast(1) else line
        }.replace(Regex("</?(?:b|i|u|font)(?:\\s+[^>]*)?>",RegexOption.IGNORE_CASE),"")
            .replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&#39;","'").replace("&#10;","\n").replace("&amp;","&")
        require(text.isNotBlank() && text.length<=500) { "字幕${index+1}は1〜500文字にしてください" }
        FilmCaption(text,start,end)
    }.sortedWith(compareBy<FilmCaption> { it.startMillis }.thenBy { it.endMillis })
}
internal fun writeFilmSrt(cues:List<FilmCaption>):String = cues.filter { it.text.isNotBlank() }.sortedWith(compareBy<FilmCaption> { it.startMillis }.thenBy { it.endMillis })
    .mapIndexed { index,cue ->
        // 空白行に改行禁止スペースを加え、SRTの区切りとの衝突を防ぐ。
        val text=cue.text.replace("\r\n","\n").replace('\r','\n')
            .replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .split('\n').joinToString("\n") { line ->
                if (line.isBlank()) line + srtBlankLineMarker else line
            }
        "${index+1}\n${filmCaptionTime(cue.startMillis)} --> ${filmCaptionTime(cue.endMillis)}\n$text"
    }.joinToString("\n\n").let { if(it.isEmpty())it else it+"\n" }
