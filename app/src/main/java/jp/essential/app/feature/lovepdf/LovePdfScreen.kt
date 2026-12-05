package jp.essential.app.feature.lovepdf

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.ProgressiveWidget
import jp.essential.app.ui.glassPressHighlight
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.theme.LocalEssentialDark

/** L❤VE PDF メイン画面（7ツールへのハブおよび各ワークスペース遷移）。 */
@Composable
fun LovePdfScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember(context) { LovePdfEngine(context.applicationContext) }
    var activeTool by rememberSaveable { mutableStateOf<LovePdfTool?>(null) }

    BackHandler(enabled = activeTool != null) {
        activeTool = null
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        AnimatedContent(
            targetState = activeTool,
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.88f, stiffness = 440f))) togetherWith
                    fadeOut(tween(140))
            },
            label = "L❤VE PDF ツール遷移",
        ) { tool ->
            when (tool) {
                null -> LovePdfHubContent(
                    onSelectTool = { activeTool = it },
                    onBack = onBack,
                )
                LovePdfTool.Merge -> MergePdfWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.ImagesToPdf -> ImagesToPdfWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.Compress -> CompressPdfWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.Rotate -> RotatePdfWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.HtmlToPdf -> HtmlToPdfWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.ScanPro -> PdfScanProWorkspace(engine = engine, onBack = { activeTool = null })
                LovePdfTool.Convert -> PdfConvertWorkspace(engine = engine, onBack = { activeTool = null })
            }
        }
    }
}

@Composable
private fun LovePdfHubContent(
    onSelectTool: (LovePdfTool) -> Unit,
    onBack: () -> Unit,
) {
    val gridTools = listOf(
        LovePdfTool.Merge,
        LovePdfTool.ImagesToPdf,
        LovePdfTool.Compress,
        LovePdfTool.Rotate,
        LovePdfTool.HtmlToPdf,
        LovePdfTool.Convert,
    )

    LovePdfScaffoldList(
        title = "L❤VE PDF",
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-hub-screen"),
    ) {
        // 主役の PDF Scan Pro をワイドカードで上段配置して視覚的な強弱を付ける。
        item(key = "lovepdf-scanpro-hero") {
            ProgressiveWidget(0) {
                LovePdfHeroToolCard(
                    tool = LovePdfTool.ScanPro,
                    onClick = { onSelectTool(LovePdfTool.ScanPro) },
                )
            }
        }

        item(key = "lovepdf-tools-grid") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                gridTools.chunked(2).forEachIndexed { rowIdx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        pair.forEach { tool ->
                            ProgressiveWidget(rowIdx + 1, Modifier.weight(1f)) {
                                LovePdfGridToolCard(
                                    tool = tool,
                                    onClick = { onSelectTool(tool) },
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LovePdfHeroToolCard(
    tool: LovePdfTool,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val dark = LocalEssentialDark.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.978f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 580f),
        label = "Scan Pro カード押下",
    )
    val radius = 28.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lovepdf-tool-${tool.name}")
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .readableGlassCard(radius)
            .glassPressHighlight(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(LovePdfAccent.copy(alpha = if (dark) 0.24f else 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            LovePdfToolGlyph(
                tool = tool,
                tint = if (dark) Color(0xFFFF8AA6) else LovePdfAccent,
                modifier = Modifier.size(30.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "写真 → 選択可能テキスト・ベクター図表PDF",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LovePdfGridToolCard(
    tool: LovePdfTool,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val dark = LocalEssentialDark.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 580f),
        label = "PDFツールカード押下",
    )
    val radius = 26.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
            .testTag("lovepdf-tool-${tool.name}")
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .readableGlassCard(radius)
            .glassPressHighlight(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LovePdfAccent.copy(alpha = if (dark) 0.22f else 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            LovePdfToolGlyph(
                tool = tool,
                tint = if (dark) Color(0xFFFF8AA6) else LovePdfAccent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
