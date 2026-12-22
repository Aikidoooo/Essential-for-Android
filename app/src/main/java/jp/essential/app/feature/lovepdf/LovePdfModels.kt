package jp.essential.app.feature.lovepdf

import android.graphics.Bitmap
import android.net.Uri

/** L❤VE PDF 内の7つの主要機能種別。 */
enum class LovePdfTool(
    val title: String,
    val subtitle: String,
) {
    Merge("PDFを結合", "複数PDFを順番指定で結合"),
    ImagesToPdf("画像からPDF", "複数画像を順番にPDF化"),
    Compress("PDF圧縮", "品質を保ち容量を最適化"),
    Rotate("PDF回転", "ページ回転・上書き保存"),
    HtmlToPdf("HTML to PDF", "HTML・WebサイトをPDF化"),
    ScanPro("PDF Scan Pro", "写真からレイアウト忠実PDF"),
    Convert("PDF変換", "Office・JPEGと相互変換"),
}

/** PDF 圧縮の最適化プリセット。 */
enum class PdfCompressionQuality(val label: String, val summary: String) {
    Lossless("ロスレス最適化", "画質・文字を劣化させず構造とストリームを圧縮"),
    Balanced("推奨バランス", "文字はベクター維持し過大画像のみ高画質最適化"),
    High("高圧縮", "画像を標準解像度へ最適化して容量を大幅削減"),
}

/** PDF の回転角度（時計回り）。 */
enum class PdfRotationAngle(val degrees: Int, val label: String) {
    Rotate90(90, "右 90°"),
    Rotate180(180, "180°"),
    Rotate270(270, "左 90°"),
}

/** PDF 回転の適用対象ページ。 */
enum class PdfRotationScope(val label: String) {
    AllPages("全ページ"),
    SelectedPage("表示中のページのみ"),
}

/** 画像から PDF へのページサイズ設定。 */
enum class ImageToPdfPageSize(val label: String) {
    A4Auto("A4 自動"),
    A4Portrait("A4 縦固定"),
    FitImage("元サイズ"),
}

/** 画像から PDF への余白設定。 */
enum class ImageToPdfMargin(val label: String, val marginPt: Float) {
    None("余白なし", 0f),
    Standard("標準余白", 28f),
}

/** PDF 変換の変換方向。 */
enum class PdfConvertDirection(val label: String) {
    PdfToOther("PDF → 他形式"),
    OtherToPdf("他形式 → PDF"),
}

/** PDF 相互変換の対象フォーマット。 */
enum class PdfConvertFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
) {
    Word(
        label = "Word (.docx)",
        extension = "docx",
        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ),
    PowerPoint(
        label = "PowerPoint (.pptx)",
        extension = "pptx",
        mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    ),
    Excel(
        label = "Excel (.xlsx)",
        extension = "xlsx",
        mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    ),
    Jpeg(
        label = "JPEG (.jpg)",
        extension = "jpg",
        mimeType = "image/jpeg",
    ),
}

/** 選択された PDF ファイルの情報。 */
data class PdfPickedItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val pageCount: Int,
    val thumbnail: Bitmap? = null,
)

/** 選択された画像ファイルの情報。 */
data class ImagePickedItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val thumbnail: Bitmap? = null,
)

/** 一時生成された PDF 処理結果。 */
data class PdfTempOutput(
    val filePath: String,
    val suggestedName: String,
    val mimeType: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val sourceUri: Uri? = null,
    val originalSizeBytes: Long? = null,
    val extraMessage: String? = null,
)

/** 複数出力（PDF → JPEG 等）の保存結果。 */
data class PdfMultiSaveSummary(
    val savedDisplayNames: List<String>,
    val totalBytes: Long,
)

/** PDF Scan Pro で検出・再構築される 1 ページの構造化データ。 */
data class ScannedDocumentPage(
    val id: String,
    val pageWidthPt: Float,
    val pageHeightPt: Float,
    val sourceWidthPx: Int,
    val sourceHeightPx: Int,
    val correctedPreview: Bitmap,
    val blocks: List<ScannedTextBlock>,
    val tables: List<ScannedTable>,
    val lines: List<ScannedLineSegment>,
    val fills: List<ScannedRectFill>,
    val graphics: List<ScannedGraphicRegion>,
    val shapes: List<ScannedVectorShape> = emptyList(),
    val reconstructedByAi: Boolean = false,
    val engineLabel: String = "",
)

/** 打ち直し対象のテキストブロック（段落と行のまとまり）。 */
data class ScannedTextBlock(
    val id: String,
    val lines: List<ScannedTextLine>,
)

/** 選択・コピー可能テキストとして打ち直す 1 行分の情報。 */
data class ScannedTextLine(
    val id: String,
    val text: String,
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val fontSizePt: Float,
    val isBold: Boolean,
    val colorArgb: Int,
    val align: ScannedTextAlign = ScannedTextAlign.Left,
)

/** テキスト揃え方向。 */
enum class ScannedTextAlign {
    Left,
    Center,
    Right,
}

/** ベクター再現する表構造。 */
data class ScannedTable(
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val columnXsPt: List<Float>,
    val rowYsPt: List<Float>,
    val cells: List<ScannedTableCell>,
    val segments: List<ScannedLineSegment>,
)

/** 表内の個別セル情報（結合状態を含む）。 */
data class ScannedTableCell(
    val row: Int,
    val col: Int,
    val rowSpan: Int,
    val colSpan: Int,
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val fillColorArgb: Int?,
)

/** ベクター描画する線分（罫線・下線・枠・グラフ軸）。 */
data class ScannedLineSegment(
    val startXPt: Float,
    val startYPt: Float,
    val endXPt: Float,
    val endYPt: Float,
    val strokeWidthPt: Float,
    val colorArgb: Int,
)

/** ベクター描画する塗りつぶし矩形（網掛け・棒グラフ・見出し帯）。 */
data class ScannedRectFill(
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val colorArgb: Int,
)

/** 元画像から切り抜いて配置するイラスト・地図等の領域。 */
data class ScannedGraphicRegion(
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val bitmap: Bitmap,
)

/** ベクター描画する幾何図形・グラフ要素（枠・円・楕円・折れ線・多角形）。 */
sealed interface ScannedVectorShape {
    val strokeWidthPt: Float
    val strokeColorArgb: Int?
    val fillColorArgb: Int?

    data class RectBox(
        val leftPt: Float,
        val topPt: Float,
        val widthPt: Float,
        val heightPt: Float,
        val cornerRadiusPt: Float = 0f,
        override val strokeWidthPt: Float = 0.8f,
        override val strokeColorArgb: Int? = null,
        override val fillColorArgb: Int? = null,
    ) : ScannedVectorShape

    data class Oval(
        val leftPt: Float,
        val topPt: Float,
        val widthPt: Float,
        val heightPt: Float,
        override val strokeWidthPt: Float = 0.9f,
        override val strokeColorArgb: Int? = null,
        override val fillColorArgb: Int? = null,
    ) : ScannedVectorShape

    data class Poly(
        val pointsPt: List<Pair<Float, Float>>,
        val closed: Boolean,
        override val strokeWidthPt: Float = 0.9f,
        override val strokeColorArgb: Int? = null,
        override val fillColorArgb: Int? = null,
    ) : ScannedVectorShape
}

/** PDF Scan Pro の撮影後の四隅クロップ座標（0..1 の正規化座標）。 */
data class NormalizedQuad(
    val topLeftX: Float = 0.05f,
    val topLeftY: Float = 0.05f,
    val topRightX: Float = 0.95f,
    val topRightY: Float = 0.05f,
    val bottomRightX: Float = 0.95f,
    val bottomRightY: Float = 0.95f,
    val bottomLeftX: Float = 0.05f,
    val bottomLeftY: Float = 0.95f,
)
