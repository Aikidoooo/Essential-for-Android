package jp.essential.app.feature.run

import androidx.compose.runtime.Composable

/**
 * 既存の `RunScreen` 呼び出し口を、iOSヘルスケア風に刷新した `HealthScreen` へ委譲する。
 * 内部ルート名と保存データ（`run_records`）は互換性のため維持する。
 */
@Composable
fun RunScreen(onBack: () -> Unit) {
    HealthScreen(onBack = onBack)
}
