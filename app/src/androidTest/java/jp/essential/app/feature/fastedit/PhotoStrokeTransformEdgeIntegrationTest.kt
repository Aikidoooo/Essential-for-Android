package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class PhotoStrokeTransformEdgeIntegrationTest {
    @Test fun cloneCrossingOriginalCanvasEdgeKeepsOffscreenPartAfterMoving()=runBlocking<Unit> {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val source=PhotoEditFixture.bitmap();val engine=PhotoEditEngine(context)
        val original=PhotoStroke(listOf(PhotoPoint(.99f,.5f)),.2f,Color.WHITE,opacity=.8f,cloneSource=PhotoPoint(.45f,.5f),cloneHardness=.4f)
        val geometry=PhotoStrokeGeometry(original,source.width.toFloat()/source.height)
        val changed=geometry.withPose(geometry.initial.copy(x=geometry.initial.x-.3f))
        val expected=source.copy(Bitmap.Config.ARGB_8888,true)
        // 平行移動では採取元を保持し、移動先に直接描く同じ筆を独立した参照にする。
        drawPhotoClone(Canvas(expected),source,original.copy(points=original.points.map { PhotoPoint(it.x-.3f,it.y) }),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val actual=engine.render(source,PhotoDocument(strokes=listOf(changed)))
        try {
            val x=(source.width*.74f).roundToInt();val y=source.height/2
            assertNotEquals("元の画面外にあった筆跡を比較に含める",source.getPixel(x,y),expected.getPixel(x,y))
            for(row in 0 until source.height)for(column in 0 until source.width) {
                val first=expected.getPixel(column,row);val second=actual.getPixel(column,row)
                assertTrue("端のalpha ($column,$row)",abs(Color.alpha(first)-Color.alpha(second))<=2)
                for(shift in listOf(16,8,0)) {
                    val a=((first ushr shift and 255)*Color.alpha(first)/255f).roundToInt();val b=((second ushr shift and 255)*Color.alpha(second)/255f).roundToInt()
                    assertTrue("端の色 ($column,$row) 成分=$shift 期待=$a 実際=$b",abs(a-b)<=2)
                }
            }
            assertEquals(original.points,changed.points);assertEquals(original.cloneSource,changed.cloneSource)
        } finally { source.recycle();expected.recycle();actual.recycle();engine.releaseLayerCache() }
    }
}
