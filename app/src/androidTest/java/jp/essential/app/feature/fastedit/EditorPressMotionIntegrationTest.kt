package jp.essential.app.feature.fastedit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import jp.essential.app.ui.LocalSystemMotionScale

/** 押下縮小と、解放中の逆操作が現在位置から連続することを確かめる。 */
class EditorPressMotionIntegrationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sharedSpringTracksPressAndReversesWithoutJumping() {
        compose.setContent {
            MaterialTheme {
                val interaction = remember { MutableInteractionSource() }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(128.dp)
                            .editorPressMotion(interaction)
                            .background(Color.White, RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                                onClick = {},
                            )
                            .testTag("editor-press-motion-target"),
                    )
                }
            }
        }

        compose.mainClock.autoAdvance = false
        val target = compose.onNodeWithTag("editor-press-motion-target")
        val restingWidth = target.fetchSemanticsNode().boundsInRoot.width
        val restingPixels = target.captureToImage().toPixelMap()
        target.performTouchInput {
            down(Offset(width * .22f, height * .28f))
            advanceEventTime(32)
        }
        compose.mainClock.advanceTimeBy(64)
        val heldPixels = target.captureToImage().toPixelMap()
        val originX = (heldPixels.width * .22f).toInt().coerceIn(0, heldPixels.width - 1)
        val originY = (heldPixels.height * .28f).toInt().coerceIn(0, heldPixels.height - 1)
        val farX = (heldPixels.width * .82f).toInt().coerceIn(0, heldPixels.width - 1)
        val farY = (heldPixels.height * .82f).toInt().coerceIn(0, heldPixels.height - 1)
        assertTrue(
            "Rippleは押下位置から見え始める",
            heldPixels[originX, originY].red < restingPixels[originX, originY].red &&
                heldPixels[farX, farY].red >= heldPixels[originX, originY].red,
        )
        compose.mainClock.advanceTimeBy(192)
        val pressedWidth = target.fetchSemanticsNode().boundsInRoot.width
        assertTrue("押下時に共通Springで縮小する", pressedWidth < restingWidth)

        target.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(48)
        val returningWidth = target.fetchSemanticsNode().boundsInRoot.width
        assertTrue("解放後は現在値から復元する", returningWidth > pressedWidth && returningWidth < restingWidth)

        target.performTouchInput { down(Offset(width * .76f, height * .72f)) }
        compose.mainClock.advanceTimeByFrame()
        val reversedWidth = target.fetchSemanticsNode().boundsInRoot.width
        assertTrue("復元途中の再押下で位置が飛ばない", abs(reversedWidth - returningWidth) < restingWidth * .04f)

        target.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals("停止後に初期サイズへ戻る", restingWidth, target.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.mainClock.autoAdvance = true
    }

    @Test fun systemReducedMotionSkipsPressScaling() {
        compose.setContent {
            CompositionLocalProvider(LocalSystemMotionScale provides 0f) {
                MaterialTheme {
                    val interaction = remember { MutableInteractionSource() }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(128.dp)
                                .editorPressMotion(interaction)
                                .background(Color.White, RoundedCornerShape(20.dp))
                                .clickable(interactionSource = interaction, indication = null, onClick = {})
                                .testTag("editor-press-motion-reduced-target"),
                        )
                    }
                }
            }
        }

        compose.mainClock.autoAdvance = false
        val target = compose.onNodeWithTag("editor-press-motion-reduced-target")
        val restingWidth = target.fetchSemanticsNode().boundsInRoot.width
        target.performTouchInput { down(center); advanceEventTime(64) }
        compose.mainClock.advanceTimeByFrame()
        assertEquals("軽減設定中は押下縮小を行わない", restingWidth, target.fetchSemanticsNode().boundsInRoot.width, 1f)
        target.performTouchInput { advanceEventTime(32); up() }
        compose.mainClock.advanceTimeBy(96)
        assertEquals("軽減設定中は解放アニメーションを行わない", restingWidth, target.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.mainClock.autoAdvance = true
    }
}
