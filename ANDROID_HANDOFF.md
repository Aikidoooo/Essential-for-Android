# ANDROID_HANDOFF.md — Essential Android × Essential Account（Essential Chat 共通アカウント）

> 作成日: 2026-12-25  
> 担当: Antigravity（Essential Android 側）  
> 共有先: Codex（共通アカウントサーバー・認証API・DB・チャットサーバー・Essential Chat Web 版・共通 API 仕様書）

本ドキュメントは、共通アカウント基盤「Essential Account」を Essential Android へ統合するための公開情報・設計前提・サーバー側への要望をまとめたものです。  
**秘密鍵・署名パスワード・APIキー・トークン等の機密情報は一切記載していません。**

---

## 1. Android `applicationId`

| ビルドバリアント | `applicationId` | 用途 |
|---|---|---|
| Release（配布版） | `jp.essential.app` | 通常配布（App Links 本番対象） |
| Debug（通常開発） | `jp.essential.app.debug` | ローカル検証・Android Studio 実行 |
| Editor Acceptance（分離検証） | `jp.essential.app.editoracceptance` | 編集機能受入検証用（`editorAcceptance=true`） |
| Film Sherpa Release Acceptance | `jp.essential.app.editorreleaseacceptance` | R8 適用下検証用（`filmSherpaReleaseAcceptance=true`） |

- `namespace`: `jp.essential.app`
- 現在のバージョン: `versionName = "0.9.1.β1"` / `versionCode = 47`

---

## 2. 使用言語とライブラリ

| 区分 | 技術 / バージョン |
|---|---|
| 言語 | Kotlin `2.2.10`（JVM target `17`）、Java `17` |
| ビルドシステム | AGP `8.9.1`（Gradle Kotlin DSL） |
| UI | Jetpack Compose (`ui` / `animation` / `ui-tooling-preview`: `1.7.6`), Material 3 (`1.4.0`), `activity-compose` (`1.10.0`) |
| ライフサイクル / 非同期 | `lifecycle-runtime-compose` (`2.8.7`), `lifecycle-viewmodel-compose` (`2.8.7`), `kotlinx-coroutines-android` (`1.9.0`) |
| コア | `androidx.core:core-ktx` (`1.15.0`) |
| 暗号・保存（標準API） | Android Keystore (`AES/GCM/NoPadding`, 256bit ランダム IV) + `MODE_PRIVATE` SharedPreferences（クラウドバックアップ / 端末移行除外） |
| ネットワーク（既存） | `java.net.HttpURLConnection`（`network_security_config.xml` で **`cleartextTrafficPermitted="false"`**＝HTTPS 必須） |
| テスト | JUnit `4.13.2`, OkHttp `mockwebserver` (`4.12.0`), `androidx.test.ext:junit` (`1.2.1`), `compose.ui-test-junit4` (`1.7.6`), `espresso-core` (`3.7.0`) |

※ 認証はシステムブラウザ + `PkceHelper` + `AppLinkCallbackValidator`（App Links 固定）で実装しており、ダミー独自スキーム混入回避のため `AppAuth-Android` は未導入です。

---

## 3. 認証関連の既存実装

### 3.1 既存のローカル機能（ログイン不要を継続）
- ローカルプロフィール: `jp.essential.app.profile.ProfileStore` / `AppProgressStore`（名前・アイコン・XP・レベル報酬、`app_progress.xml` / `profile.xml`）
  - 共通アカウント未ログイン状態でも、Essential の全ローカル機能（ホーム・Health・Routine・編集・ダウンロード等）は引き続き動作します。
- Android バックアップ除外: `app/src/main/res/xml/backup_rules.xml` および `data_extraction_rules.xml` にて、機密・固有 SharedPreferences（`essential_account_secure.xml` を含む）をクラウドバックアップ・端末移行の両方から除外済み。
- ネットワークセキュリティ: `app/src/main/res/xml/network_security_config.xml` で平文 HTTP 通信を全面禁止（HTTPS のみ）。
- 既存 Dosukoi ミニゲーム: `feature/minigame/DosukoiFirebaseClient.kt` は別途 `dosukoi-d6bed` の Firebase 匿名認証（REST + SSE）を使用中（Essential Account とは独立）。

### 3.2 Essential Account / Essential Chat 実装（契約 `1.5.0` 準拠・`jp.essential.app.feature.account` / `chat`）
- `AccountModels.kt`: `SHARED_CONTRACTS_VERSION = "1.5.0"`、契約準拠モデル（`AccountMe`, `LoginAlert`, `AccountRoles`, `ChatPeerInfo`, `BlockedPeerInfo`, `ChatPageInfo`, `ChatReplyReference`, `DecryptedChatPayload` 等）、`AccountEndpointConfig`、`AppLinkCallbackValidator`（scheme/host/port/rawPath/fragment/重複パラメータ/定数時間 state 検証）
- `EssentialAccountJson.kt`: `org.json` 非依存の純粋 Kotlin UTF-8 JSON パーサー／エンコーダー（未知フィールド無視、非 JSON HTML 安全処理）
- `AccountCrypto.kt`: `CRYPTO_SPEC.md` 準拠（P-256 非圧縮公開鍵、復旧コード 32B バックアップ復元＋座標一致検証、ECDH 生 x 座標直接 AES-256 鍵、`AES/GCM/NoPadding` 12B IV・128bit タグ・AAD、添付チャンク `file:n`、`reply` 引用抜粋、NFKC 検索正規化、画像プレビュー上限判定、安全番号 `bird-v1:...`）
- `SecureStorage.kt`: Android Keystore（AES-256/GCM）+ `MODE_PRIVATE` SharedPreferences / テスト用 `InMemorySecureStorage`（平文パスワード保存なし・ログ出力なし）
- `PkceHelper.kt`: RFC 7636 S256 PKCE、`state`（32B Base64URL 無パディング）・`verifier`（43 文字）・`/v1/authorize` URL 生成
- `TokenManager.kt`: 主キー `(origin, sub)` でのアカウント分離、不可分 JSON 保存、ログアウト時の認証情報削除と復旧済み Chat 秘密 JWK 保持の分離、相手公開鍵ピン留め
- `AccountApi.kt`: `EssentialAccountHttpApi`（Cookie / Origin 非送信、リダイレクト無効、`Retry-After` 抽出、`/v1/manage`・`/api` 不使用）
- `SessionManager.kt` / `AuthRepository.kt` / `AccountRepository.kt` / `AccountServiceLocator.kt`: `Mutex` 単一リフレッシュ（期限 60 秒前／401 `invalid_token` で 1 回のみ、通信断時は古い値で再試行せず `SessionExpired`）、Chat 権限・鍵未作成・鍵未復元・利用可能の厳密分離、60 秒間隔同期・429 停止
- `MainActivity.kt`: App Links `/android/callback` 受信（`scheme`/`host`/`port`/`path` 事前一致検証、URL 非ログ出力、`intent.data = null`）
- `AccountScreens.kt`: 外部ブラウザ PKCE 認可（`account` / `account chat` 選択、パスワード直接入力フォーム・独自 2FA 設定は撤去）、プロフィール置換保存、`loginAlerts` カード（`確認済みにする` と `この端末を解除` を分離）、端末解除・全解除、ログアウトと鍵破棄の別操作案内
- `EssentialChatScreen.kt`: ホームと Health の間の Chat タブ。未認証・権限なし・鍵未作成・復旧復元・相手一覧・安全番号・暗号化 DM・履歴ページング（`history` / `before` / `from` / `firstUnread`）・返信引用とジャンプ・端末内 NFKC 検索（最大 5 ページ・既読非送信）・上限付き静止画像プレビュー（最大 1600px・`recycle()`）・ブロック/解除・相手消失時の即時クローズ

---

## 4. 利用している API（`shared-contracts 1.5.0` 準拠）

Android クライアントが利用するエンドポイント（Bearer 認証、Cookie・Origin 非送信）は以下のとおりです。Web 管理画面専用の `POST /v1/manage` および従来の `/api` は Android から呼び出しません。

- `GET /v1/authorize`（外部システムブラウザ経由。`client_id=essential-android`, `response_type=code`, `S256`, `scope=account` または `account chat`）
- `POST /v1/token`（認可コード交換・リフレッシュ更新）
- `POST /v1/revoke`（トークン失効）
- `GET /v1/me` / `POST /v1/me`（プロフィール・ロール・端末一覧・`loginAlerts` 取得、表示名/アバター置換）
- `POST /v1/logout`（端末個別解除 `{"device_id":...}` または全解除 `{"all":true}`）
- `POST /v1/login-alerts`（ログイン通知確認 `{"source":...}`）
- `POST /v1/chat`（`sync`［任意 `history`/`before`/`from`］、`send`、`read`、`remove`、`download`、`block`、`unblock`）

---

## 5. コールバック URL

- 形式（固定 HTTPS・App Links のみ・独自スキーム禁止）: `<ACCOUNT_ORIGIN>/android/callback`
- 既定プレースホルダ（接続不可）: `https://account.example.invalid/android/callback`
- `app/build.gradle.kts` の `ACCOUNT_ORIGIN` Gradle プロパティで注入（末尾スラッシュ・パス・クエリ・フラグメント・認証情報・独自ポートをビルド時および実行時で拒否）。

---

## 6. App Links に必要な公開情報

- `AndroidManifest.xml` の `MainActivity` へ `android:autoVerify="true"`、`VIEW` / `DEFAULT` / `BROWSABLE`、`https`、`host="${accountHost}"`、`path="/android/callback"` を登録済み（独自スキームなし）。
- 本番ドメイン確定後、サーバー側で `https://<確定ホスト>/.well-known/assetlinks.json` を `Content-Type: application/json`（HTTP 200・リダイレクトなし）で配信する必要があります（現行 Web 限定検査では未配置・保留中）。

```json
[
  {
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
      "namespace": "android_app",
      "package_name": "jp.essential.app",
      "sha256_cert_fingerprints": [
        "<RELEASE_SIGNING_CERT_SHA256_FINGERPRINT>"
      ]
    }
  }
]
```

- 開発・検証版（`jp.essential.app.debug`）で App Links を検証する場合は、別エントリで開発署名の公開 SHA-256 フィンガープリントを追加してください。
- 公開 SHA-256 フィンガープリントの取得コマンド（秘密鍵不要）: `apksigner verify --print-certs <path-to-release.apk>`

---

## 7. 対応 Android バージョン

- **`minSdk = 26`**（Android 8.0 Oreo 以降）
- **`targetSdk = 35`**（Android 15）
- **`compileSdk = 36`**（Android 16）
- 対応 ABI: 通常配布 `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`（HyperOS 向けパッケージは `arm64-v8a` のみ）

---

## 8. 未確定・確認事項

1. **本番 `ACCOUNT_ORIGIN` ホスト・リリース署名証明書の公開 SHA-256 指紋**は未確定です。
2. **`/.well-known/assetlinks.json` 配信と実サーバー疎通・Android 実機 App Links 検証・実時間 14 時間試験**は公開許可後に実施します。
3. **Web Crypto ⇄ Android 実 `AccountCrypto.kt` 双方向相互復号**（一時テスト鍵、バックアップ・安全番号・テキスト DM・`1.3.0` 返信引用・添付チャンク・改ざん/誤 AAD/誤復旧コード拒否）は 2026-12-25 にローカル確認済みです。
4. **`AppAuth-Android` 未導入の扱い**: ダミー独自スキーム混入回避のためシステムブラウザ + `PkceHelper` + `AppLinkCallbackValidator` で実装しています。

---

## 9. Codex・Antigravity 相互引き継ぎ運用（`TEAM.md` / `TEAM_STATE.md`）

> 現在の API・暗号・コールバック仕様は常に `D:\#AI開発\ブラウザ\Webサイト\Essential Chat\shared-contracts\`（確認時点 `1.5.0`）および Android 側 `history.md`（追補30〜35）を正としてください。

### 9.1 正本・作業場所
- **Web・Essential Account・認証API・DB・チャットサーバー・Cloudflare設定・`shared-contracts/`**:
  `D:\#AI開発\ブラウザ\Webサイト\Essential Chat`
- **担当状況の正本（台帳）**:
  `D:\#AI開発\ブラウザ\Webサイト\Essential Chat\TEAM_STATE.md`
- **交代手順の正本**:
  `D:\#AI開発\ブラウザ\Webサイト\Essential Chat\TEAM.md`
- **Android プロジェクト**:
  `D:\#AI開発\大型アプリ\Essential\Android`
- **確認すべき必須資料（Web 側）**:
  `TEAM.md` / `TEAM_STATE.md` / `AGENTS.md` / `GEMINI.md` / `ANTIGRAVITY.md` / `history.md`（実作業時は `README.md` / `HANDOFF.md` / `CODEX_START.md` / `SECURITY.md` / `FREE_PLAN.md` / `LIMITED_RELEASE.md` / `shared-contracts/` 全件も確認）

### 9.2 通常時・交代時・復帰時の運用
1. **通常時（分担）**
   - Codex: Essential Chat Web、Essential Account、認証 API、DB、チャットサーバー、Cloudflare 設定、`shared-contracts/`、`TEAM_STATE.md` の記入担当。
   - Antigravity: Essential Android（Kotlin / Jetpack Compose）担当。
   - 過去の ZIP や会話履歴だけで判断せず、着手前に `TEAM_STATE.md` と両側の `history.md` 末尾・実ファイルを照合する。
2. **Codex 利用上限到達時（Antigravity へ全担当切替）**
   - ユーザーからの明示的な全担当指示と Codex の編集停止を確認したうえで、`TEAM_STATE.md` の世代を 1 増やし「全担当」に変更する。
   - 突然停止して記録がない場合は、更新日時・実ファイル・利用可能なら `git status` と差分・実行中テストを確認し、未完変更を保護する（推測で破棄しない）。
   - Web 版、Essential Account、認証 API、DB、チャットサーバー、Cloudflare 設定、Android の開発全体を引き継ぐ。
3. **Codex 制限解除時（返却待ち → 分担再開）**
   - Antigravity が区切りまで保存し、変更内容・進捗・テスト結果・未完了事項を両側の `history.md` と `TEAM_STATE.md` に記録する。
   - `TEAM_STATE.md` の世代を 1 増やして「返却待ち」とし、両側の編集を停止する。
   - Codex が差分・契約・移行・テストを読み取り確認し、受領記録とともに世代を 1 増やして「分担」に戻してから通常分担へ復帰する。
4. **競合防止**
   - 自動ロックはない。台帳は一人だけが更新し、書き込む直前に世代を再確認する。状態が食い違った場合は共通編集を停止する。

### 9.3 交代時も維持する絶対制約
- **既存機能・E2EE**: 暗号鍵と平文をサーバーへ送らない。既存数値 ID、暗号形式、Origin 検証、PKCE、許可ペア制を維持する。
- **完全無料・支払い方法登録不要**: 有料プランへの変更、課金設定、カード登録を行わない。制限到達時は課金せず利用制限で保護する。招待制・Chat 所属最大 10 名を維持する。
- **外部公開禁止**: 明示的な公開許可が出るまで、`Publish.cmd` / `deploy.mjs` / `wrangler deploy` / 外部シークレット設定 / コミット push / タグ作成 / リリース公開を実行しない。
- **機密保護**: 招待 URL、管理者 URL、パスワード、復旧コード、Cookie、トークン、DB、秘密変数をログ・コミット・共有物に含めない。検証は一時 DB のみで行う。

### 9.4 検証コマンド（引き継ぎ時）
- **Web 側**（`D:\#AI開発\ブラウザ\Webサイト\Essential Chat`、実 DB なし）:
  `node test.mjs` / `node smoke.mjs` / `node account-test.mjs` / `node release-check.mjs` / `python -X utf8 release-test.py`（転送変更時は `node test.mjs --large`、Worker 変更時は `FREE_PLAN.md` の Miniflare 手順を追加）
- **Android 側**（`D:\#AI開発\大型アプリ\Essential\Android`）:
  `.\gradlew.bat :app:testDebugUnitTest --tests "jp.essential.app.feature.account.*"` / `.\gradlew.bat :app:assembleDebug :app:lintDebug`（実機・本番の結果と分ける）

※ 2026-12-25 確認時点: `TEAM_STATE.md` は **世代 2 ／ 全担当**（共有仕様 `1.5.0`）。

---

## 10. Android Essential Chat 残機能の v1 / v2 切り分け案

現行 `shared-contracts 1.5.0` と無料運用前提（Cloudflare Workers Free・支払い方法登録なし）を踏まえた方針案です。

| 機能 | 推奨区分 | 方針・理由 |
|---|---|---|
| テキスト DM 送受信・返信引用・履歴ページング・端末内 NFKC 検索・ブロック/解除・`loginAlerts`・添付受信（静止画像プレビュー含む） | **v1（実装済み）** | 既存 API と E2EE 形式で動作。ローカル検証・相互復号確認済み。 |
| オフライン時の下書き保持・送信失敗時の手動再試行 UI | **v1 仕上げ候補** | 自動再送は禁止（二重投稿防止）のまま、本文を消さず端末メモリ/安全な一時領域で保持して手動再送しやすくする。 |
| 添付ファイル送信（2MB 分割暗号化 + 予約/確定） | **v2 候補** | `ANTIGRAVITY_HANDOFF.md` で Android v1 対象外と明記済み。Workers Free の日次書込枠・中断再開（OPFS 相当）・実機メモリ評価を含めて別途設計する。 |
| バックグラウンド通知（ネイティブ Push） | **v2 候補** | 現行はフォアグラウンド 60 秒同期（429 停止）が前提。FCM 等の外部サービス導入は無料枠・プライバシー方針・契約変更要否を別途判断する（`ANTIGRAVITY_HANDOFF.md` で別途扱い）。 |
| オンライン・入力中表示 | **v2 候補** | 現在は Web 専用（`/events`・`/activity`）。Android Bearer API に追加する際は共有仕様のマイナー版更新と同時に設計する。 |
