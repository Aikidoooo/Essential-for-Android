# Essential

GitHub Releasesを利用するアプリ更新と署名付き配信の手順は[APP_UPDATES.md](APP_UPDATES.md)を参照してください。

Material 3 Expressiveを基調にしたAndroidアプリです。ホーム、動画・写真編集、ダウンローダー、QRスキャナー、予定表ジェネレーターなどを実装しています。

## 技術構成

- Android固有処理・UI: Kotlin / Jetpack Compose
- コアロジック・重い処理: Rust
- KotlinとRustの接続: JNI
- 対応ABI: `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`

## 機能

- Videodesk / Photodesk / Lightdesk: 動画タイムライン編集、レイヤー・マスク・テキスト・レタッチ対応の画像編集、露光や色彩調整、書き出しに対応します。
- Run: 地図と連動した走行記録・経路・履歴表示を行います。
- ダウンローダー: yt-dlpとFFmpegを使い、権利のある公開動画・音声・画像を`Download/Essential`へ保存します。
- QRスキャナー: CameraX、端末のCamera HAL、端末内ML KitでQRコードを読み取ります。Quick Settings Tileにも対応します。
- 予定表ジェネレーター: 予定を入力し、PDF・UTF-8文章・PNG画像へ端末内で出力します。
- ミニゲーム: マインスイーパーを端末内で遊べます。どすこいは指定HTMLをWebViewへ最適化して同梱し、Firebase Realtime Databaseの匿名認証・ルーム同期に対応します。

制限事項は`ENGINE_LIMITS.md`、対象端末方針は`DEVICE_SUPPORT.md`、ライセンス上の注意は`THIRD_PARTY_NOTICES.md`を参照してください。

## 公開方針

このプロジェクトはGitHubでのソース公開と再現可能なビルドを対象とし、Google Playでの掲載・配布は行いません。GitHubへの公開やリリース作成は、別途明示された作業として扱います。

## ビルド

Windows PowerShell、JDK 23、Android SDK Platform 36、Android NDK `27.0.12077973`、Rust stableを用意してください。RustのAndroidターゲットを追加してから、次の手順を実行します。

1. RustのAndroidターゲットを追加します。

   ```powershell
   rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
   ```

2. Rustライブラリを生成します。

   ```powershell
   .\scripts\build-rust.ps1
   ```

3. Androidアプリをビルドします。

   ```powershell
   .\gradlew.bat assembleDebug
   ```

Rustの生成済みJNIライブラリはAndroidプロジェクトへ含まれます。Rustコードを変更した場合は、Androidビルド前にスクリプトを再実行してください。
