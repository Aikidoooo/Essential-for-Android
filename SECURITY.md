# Security Policy

## サポート対象バージョン
最新の `main` ブランチおよび最新リリース APK（`jp.essential.app`）。

## セキュリティ設計方針
- **通信保護**: `network_security_config.xml` により平文 HTTP 通信を原則禁止（HTTPS のみ）。
- **秘密情報の扱い**:
  - ユーザーが入力する Gemini API キー（PDF Scan Pro）は **Android Keystore（AES-256-GCM）** で暗号化して端末内にのみ保存し、URL クエリではなく `x-goog-api-key` HTTP ヘッダーで送信します。
  - `scan_pro_ai_prefs.xml`・`run_records.xml`（Health Connect 連携データ）を含む機密 SharedPreferences はクラウドバックアップ／端末間移行（`data_extraction_rules.xml` / `backup_rules.xml`）から除外しています。
  - 署名鍵（`*.jks` / `*.keystore`）、`local.properties`、ローカル発行鍵は `.gitignore` で除外し、リポジトリに一切含めません。
- **WebView / URL 保護**:
  - 全 WebView で `allowFileAccess = false`、`allowContentAccess = false`、`MIXED_CONTENT_NEVER_ALLOW` を設定しています。
  - `HtmlToPdfEngine` は HTTPS 以外のスキーム、およびループバック・プライベート IP・リンクローカルアドレス（SSRF 対象）を拒否します。
- **OOXML / ZIP 展開保護**:
  - `OoxmlDocumentEngine` の ZIP 読み込みは Zip Slip（`..`・先頭 `/`・バックスラッシュ正規化）、エントリ数上限（1,000）、単体上限（32 MB）、総展開上限（96 MB）で保護されています。
- **既知の公開クライアント設定（前提）**:
  - ミニゲーム（どすこい）の `DosukoiFirebaseClient` に含まれる Firebase Web API キーは公開クライアント識別子です。アクセス制御は Firebase Realtime Database Security Rules 側で管理される前提です。

## 脆弱性の報告
セキュリティ上の問題を発見した場合は、公開 Issue に詳細や鍵情報を書かず、リポジトリ管理者のプライベート連絡手段にてお知らせください。
