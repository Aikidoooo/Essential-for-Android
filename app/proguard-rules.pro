# JNIから参照するクラス名とメソッド名を保持する。
-keep class jp.essential.app.core.EssentialCore { *; }
-keep class ai.onnxruntime.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ウィジェットプロバイダーと同期ジョブサービスをR8最適化で確実に保持する。
-keep class jp.essential.app.feature.weather.*WidgetProvider { *; }
-keep class jp.essential.app.feature.weather.WeatherWidgetSyncJobService { *; }
-keep class jp.essential.app.feature.run.*WidgetProvider { *; }
-keep class jp.essential.app.feature.run.HealthWidgetSyncJobService { *; }

# yt-dlp更新ZIPの展開では、Apache Commons CompressがZipExtraField実装を
# Reflectionで生成する。Release最適化後も公開引数なしコンストラクタを保持する。
-keep,allowoptimization,allowobfuscation class org.apache.commons.compress.archivers.zip.** implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}

# WebViewから呼び出すJavaScriptインターフェースの公開メソッドを保持する。
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
