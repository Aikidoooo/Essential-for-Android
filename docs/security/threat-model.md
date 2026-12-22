# 脅威モデル（Essential for Android）

> 注記: 想定事項には `[推定]` を付与しています。実際の運用環境（Firebase Security Rules・配布署名環境）はリポジトリ外で管理されています。

## 保護対象資産
1. ユーザーが任意で入力する Gemini API キー（`scan_pro_ai_prefs.xml` / Android Keystore）。
2. Health Connect から同期した健康記録（歩数・距離・消費カロリー、`run_records.xml`）。
3. 通知ログ DB・サブスクリプション・プロフィール情報。
4. 配布用署名鍵およびローカル発行用秘密鍵。

## 主要な脅威と緩和策
| 脅威 | 影響範囲 | 実装済み対策 |
| --- | --- | --- |
| API キーのログ／プロキシ漏洩 | PDF Scan Pro（Gemini API） | `x-goog-api-key` ヘッダー送信（URL クエリ除去）、Keystore AES-GCM 暗号化保存 |
| バックアップ／端末移行による機密・健康データ流出 | Android Auto Backup | `data_extraction_rules.xml` と `backup_rules.xml` で除外指定 |
| Zip Slip / Zip Bomb によるファイル上書き・DoS | Office ⇄ PDF 変換 | パス正規化・`..`/先頭`/`拒否・エントリ数 1,000・単体 32 MB・合計 96 MB 上限 |
| SSRF / 内部ネットワーク到達 | HTML to PDF | HTTPS 限定、`localhost`・`127.*`・`10.*`・`172.16-31.*`・`192.168.*`・`169.254.*`・`::1`・`*.local` 拒否 |
| WebView 経由のローカルファイルアクセス／混在コンテンツ | 全 WebView 画面 | `allowFileAccess = false`、`allowContentAccess = false`、`MIXED_CONTENT_NEVER_ALLOW` |
| 秘密鍵・大容量バイナリの誤公開 | GitHub リポジトリ | `.gitignore` で `*.jks`, `*.keystore`, `*.xapk`, `**/秘密鍵/`, `**/配布QR/` 等を除外 |
| Firebase DB 不正アクセス `[推定]` | どすこいオンライン対戦 | クライアント識別子は公開前提。Realtime Database Security Rules による制限が必要 |

## 今回未検証の範囲
- 外部依存ライブラリ（`youtubedl-android`, `ffmpeg-kit`, `onnxruntime` 等）の全 CVE 動的スキャン。
- Firebase Realtime Database Security Rules の実サーバー設定監査。
