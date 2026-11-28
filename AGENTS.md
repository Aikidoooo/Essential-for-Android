# EssentialのUI方針

- 不要なセカンダリラベルや説明文を追加せず、レイアウト・数値・操作部品で意味を伝える。
- この方針はRunに限らずEssential全体の新規開発・変更に適用する。
- 操作の成否や必要な権限など、利用に必要な状態は短く明確に表示する。

## 開発の引き継ぎ

- Geminiなど別のエージェントへ移るときは [引き継ぎ文書](docs/gemini-handoff.md) と `Work history.txt` の末尾を照合する。
- Antigravityへ渡す残作業は [Antigravity引き継ぎ](docs/antigravity-handoff.md) を参照する。

## 開発対象のDebug統一（Codex・Antigravity・Gemini共通）

- 通常の機能開発・変更・エミュレーター確認の対象は常に `jp.essential.app.debug`（表示名 `Essential Debug`）に統一する。
- `-PeditorAcceptance=true` で生成される `jp.essential.app.editoracceptance`（表示名 `Essential Acceptance`）は、共有設定やアルバムを書き換える全件回帰・機能隔離検証専用のパッケージであり、通常開発の主対象にはしない。
- 分離版で検証を行った場合も、作業の最後には通常Debug（`-PeditorAcceptance` なし）をビルドして `emulator-5554` の `jp.essential.app.debug` へ反映し、ローカルAPKと端末APKの SHA-256 を一致させて終了する。

## GitHubへの公開制限

- Essential for Android では、ユーザーから明示的な指示がない限り、GitHub への commit push・タグ作成・リリース公開を行わない。
