package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.EssentialTheme

/** 編集ツールのパネルを共通化し、文字をぼかさずエッジツーエッジの安全余白を確保して描く。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorToolSheet(onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    EssentialTheme(darkTheme = true) {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.padding(horizontal = 8.dp),
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.Transparent,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            scrimColor = Color.Black.copy(alpha = .48f),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            dragHandle = null,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .editorGlass(28)
                    .editorBottomSafeInsets()
                    .padding(bottom = 8.dp)
                    .testTag("editor-tool-sheet"),
            ) {
                BottomSheetDefaults.DragHandle(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    color = Color.White.copy(alpha = 0.34f),
                )
                content()
            }
        }
    }
}
