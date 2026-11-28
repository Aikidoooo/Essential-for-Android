# 計測ランナーがアプリ側に含まれるTraceを起動時に参照する。
-keep class androidx.tracing.Trace { *; }
# テストAPKと共有されるKotlin標準ライブラリは、別APKの計測コードからも参照される。
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
