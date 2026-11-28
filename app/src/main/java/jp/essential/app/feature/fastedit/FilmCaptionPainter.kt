package jp.essential.app.feature.fastedit

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** ライブと書き出しで同じ字組みを使い、同時刻の重複字幕は改行してまとめる。 */
internal class FilmCaptionPainter {
    private data class Key(val width:Int,val text:String,val style:FilmCaptionStyle)
    private val cache=object:android.util.LruCache<Key,StaticLayout>(2*1024*1024) {
        override fun sizeOf(key:Key,value:StaticLayout)=(key.text.length*16+value.lineCount*64+512).coerceAtLeast(1)
    }
    fun draw(canvas:Canvas,width:Int,height:Int,track:FilmCaptions,position:Long) {
        val text=track.activeText(position)
        if(text.isEmpty() || width<=0 || height<=0)return
        val style=track.style;val key=Key(width,text,style)
        val layout=cache.get(key) ?: run {
            val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color=style.color;textSize=width*style.size
                typeface=Typeface.create(style.font,if(style.bold)Typeface.BOLD else Typeface.NORMAL)
                setShadowLayer(width*.002f,0f,height*.001f,Color.BLACK)
            }
            StaticLayout.Builder.obtain(text,0,text.length,paint,(width*.9f).toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build().also { cache.put(key,it) }
        }
        val saved=canvas.save()
        try {
            canvas.clipRect(0,0,width,height)
            canvas.translate((width-layout.width)/2f,height*style.y-layout.height/2f)
            if(style.background ushr 24!=0)canvas.drawRoundRect(RectF(0f,-width*style.size*.1f,layout.width.toFloat(),layout.height+width*style.size*.1f),
                width*.01f,width*.01f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=style.background })
            layout.draw(canvas)
        } finally { canvas.restoreToCount(saved) }
    }
}
