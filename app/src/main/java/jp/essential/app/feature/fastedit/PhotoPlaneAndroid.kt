package jp.essential.app.feature.fastedit

import android.graphics.Matrix

internal fun PhotoPlane.androidMatrix()=Matrix().apply { setValues(FloatArray(9) { values[it].toFloat() }) }

/** 正規化座標の変換を同じ出力寸法の画素座標へ写す。 */
internal fun PhotoPlane.pixelMatrix(width:Int,height:Int)=
    (PhotoPlane.scale(width.toDouble(),height.toDouble())*this*PhotoPlane.scale(1.0/width,1.0/height)).androidMatrix()
