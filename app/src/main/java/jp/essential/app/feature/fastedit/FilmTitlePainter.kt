package jp.essential.app.feature.fastedit

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint

/** ライブ表示と書き出しPNGに同じ改行・書体・座標を適用する。 */
internal class FilmTitlePainter(private val resolveFont:(String)->Typeface?={ null }) {
    private data class LayoutKey(val width:Int,val height:Int,val title:FilmTitle)
    private val layouts=android.util.LruCache<LayoutKey,StaticLayout>(64)
    private val backgroundPaint=Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(canvas:Canvas,width:Int,height:Int,titles:List<FilmTitle>,position:Long?=null) {
        for(title in titles) {
            if(title.text.isBlank() || (position!=null && (position<title.startMillis || position>=title.endMillis)))continue
            val family=when(title.font) { "serif","monospace" -> title.font;else -> "sans-serif" }
            val key=LayoutKey(width,height,title)
            val layout=layouts.get(key) ?: run {
                val style=if(title.bold)Typeface.BOLD else Typeface.NORMAL
                val custom=resolveFont(title.font)
                val textPaint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface=if(custom!=null)Typeface.create(custom,style) else Typeface.create(family,style)
                    textSize=width*title.size;color=title.color
                    setShadowLayer(width*.002f,0f,height*.001f,android.graphics.Color.BLACK)
                }
                val alignment=when(title.alignment) {
                    FilmTitleAlignment.Left -> Layout.Alignment.ALIGN_NORMAL
                    FilmTitleAlignment.Center -> Layout.Alignment.ALIGN_CENTER
                    FilmTitleAlignment.Right -> Layout.Alignment.ALIGN_OPPOSITE
                }
                val layoutWidth=(width*.9f*title.textWidth).toInt().coerceAtLeast(1)
                StaticLayout.Builder.obtain(title.text,0,title.text.length,textPaint,layoutWidth)
                    // 左右揃えを画面上の物理方向に保つため段落基準をLTRにし、文字列内のRTL文字はBidiで表示する。
                    .setTextDirection(TextDirectionHeuristics.LTR).setAlignment(alignment).setIncludePad(false).build().also {
                        // 未登録のカスタム書体は後から同じIDで読み込めるため、代替書体の結果を固定しない。
                        if(custom!=null || !title.font.startsWith(FILM_CUSTOM_FONT_PREFIX)) layouts.put(key,it)
                    }
            }
            val textSize=width*title.size
            val saved=canvas.save()
            canvas.clipRect(0,0,width,height)
            canvas.translate(width*title.x-layout.width/2f,height*title.y-layout.height/2f)
            if(title.background ushr 24 != 0) {
                backgroundPaint.color=title.background
                canvas.drawRoundRect(RectF(0f,-textSize*.1f,layout.width.toFloat(),layout.height+textSize*.1f),width*.01f,width*.01f,backgroundPaint)
            }
            layout.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }
}
