package jp.essential.app.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** ヒットテストを前面で受け、子のジェスチャーを消費せず背面への入力だけを遮る。 */
internal fun Modifier.modalInputBarrier(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial) }
}
