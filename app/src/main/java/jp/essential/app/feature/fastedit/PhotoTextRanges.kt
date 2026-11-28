package jp.essential.app.feature.fastedit

/** 範囲ごとに解決した文字書式。nullの項目はレイヤー既定を継承する。 */
internal data class PhotoTextSpan(
    val start: Int,
    val end: Int,
    val color: Int? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strikethrough: Boolean? = null
) {
    init { require(start>=0 && start<end && end<=10000) }
    val hasOverride get() = color!=null || bold!=null || italic!=null || underline!=null || strikethrough!=null
}

internal data class PhotoTextStyle(
    val color: Int,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strikethrough: Boolean
)

internal data class PhotoTextSegment(val start: Int, val end: Int, val style: PhotoTextStyle)

/** 文字数を超える範囲を落とし、重なりは先の範囲を残して隣接する同じ書式をまとめる。 */
internal fun normalizePhotoTextSpans(spans:List<PhotoTextSpan>,textLength:Int):List<PhotoTextSpan> {
    val clamped=spans.mapNotNull { span ->
        val start=span.start.coerceIn(0,textLength)
        val end=span.end.coerceIn(0,textLength)
        if(start>=end)null else span.copy(start=start,end=end)
    }.sortedWith(compareBy({ it.start },{ it.end }))
    val merged=mutableListOf<PhotoTextSpan>()
    for(span in clamped) {
        val last=merged.lastOrNull()
        if(last!=null && span.start<last.end)continue
        if(last!=null && span.start==last.end && last.color==span.color && last.bold==span.bold && last.italic==span.italic &&
            last.underline==span.underline && last.strikethrough==span.strikethrough) {
            merged[merged.lastIndex]=last.copy(end=span.end)
        } else merged+=span
    }
    return merged.filter { it.hasOverride }
}

internal fun PhotoText.styleAt(index:Int):PhotoTextStyle {
    val span=spans.lastOrNull { index>=it.start && index<it.end }
    return PhotoTextStyle(span?.color ?: color,span?.bold ?: bold,span?.italic ?: italic,span?.underline ?: underline,span?.strikethrough ?: strikethrough)
}

/** 描画・計測用に、連続する同じ書式をまとめた範囲を返す。 */
internal fun PhotoText.resolvedTextSegments():List<PhotoTextSegment> {
    if(text.isEmpty())return emptyList()
    val cuts=sortedSetOf(0,text.length)
    spans.forEach { cuts+=it.start;cuts+=it.end }
    val segments=mutableListOf<PhotoTextSegment>()
    cuts.zipWithNext().forEach { (start,end) ->
        if(start>=end)return@forEach
        val style=styleAt(start)
        val last=segments.lastOrNull()
        if(last!=null && last.end==start && last.style==style)segments[segments.lastIndex]=last.copy(end=end)
        else segments+=PhotoTextSegment(start,end,style)
    }
    return segments
}

/** 文字を差し替えても範囲書式が文字数を超えないようにする。 */
internal fun PhotoText.withText(value:String):PhotoText {
    val limited=value.take(10000)
    return copy(text=limited,spans=normalizePhotoTextSpans(spans,limited.length))
}

/**
 * [start]以上[end]未満の文字へ書式を適用する。既存の範囲は境界で分割し、
 * 対象外の範囲と、対象内でも指定していない書式は保持する。
 */
internal fun PhotoText.withSpansIn(start:Int,end:Int,transform:(PhotoTextSpan)->PhotoTextSpan):PhotoText {
    val from=start.coerceIn(0,text.length)
    val to=end.coerceIn(0,text.length)
    if(from>=to)return this
    val preserved=mutableListOf<PhotoTextSpan>()
    spans.forEach { span ->
        if(span.end<=from || span.start>=to)preserved+=span
        else {
            if(span.start<from)preserved+=span.copy(end=from)
            if(span.end>to)preserved+=span.copy(start=to)
        }
    }
    val pieces=mutableListOf<PhotoTextSpan>()
    var cursor=from
    spans.filter { it.end>from && it.start<to }.forEach { span ->
        val pieceStart=maxOf(span.start,cursor)
        val pieceEnd=minOf(span.end,to)
        if(pieceStart>cursor)pieces+=PhotoTextSpan(cursor,pieceStart)
        if(pieceStart<pieceEnd) {
            pieces+=transform(span.copy(start=pieceStart,end=pieceEnd))
            cursor=pieceEnd
        }
    }
    if(cursor<to)pieces+=transform(PhotoTextSpan(cursor,to))
    return copy(spans=normalizePhotoTextSpans(preserved+pieces,text.length))
}

/** 大文字化しても文字位置が変わらないよう1文字ずつ変換する。 */
internal fun PhotoText.rangedDisplayText():String =
    if(!allCaps)text else buildString(text.length) { text.forEach { append(it.uppercaseChar()) } }
