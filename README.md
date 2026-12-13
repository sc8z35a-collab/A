# NB3 Studio

Gemini Batch API で画像を生成する Android アプリと Web アプリです。どちらも通常の送信は `v1beta/models/{model}:batchGenerateContent` を使います。Web 版で設定の「即時実行」を選んだ場合だけ、個別の Interactions API を使います。

## 結果を確認する

1. 送信時と同じ Google Cloud プロジェクトの API キーを設定します。
2. Android は「バッチ」、Web は「履歴」で更新アイコンを押します。端末に残っていないジョブも一覧から確認できます。
3. 「未取得」なら「取得」、「取得失敗」なら原因を確認して「再取得」を押します。「取得」と「再取得」は既存ジョブの結果を読み取ります。通常の送信を繰り返すと別ジョブが作られ、再度課金される可能性があります。

「待機中」「処理中」は Google 側で未完了です。[公式ガイド](https://ai.google.dev/gemini-api/docs/batch-api) の処理時間の目標は24時間です。期限切れや失敗の場合は自動で再送しません。一部のリクエストだけ失敗した場合は、取得できた画像を「出力」に残します。

- **Android** は WorkManager が通信可能なときに状態を再確認します。電池の制限や強制停止で確認が遅れることがあります。自動保存が有効なら画像は `Pictures/NB3`、SVG は `Download/NB3` にも保存します。小さい画像を8Kに拡大する場合は、2Kと8Kの2回のバッチを使います。
- **Web** はページを開いている間に定期確認し、閉じても次回起動時に確認を再開します。結果は同じブラウザの IndexedDB に保存します。必要な画像は「保存」または「ZIP」で端末にダウンロードできます。

## 開発と検証

Web 版は Node.js と pnpm を使います。

```sh
pnpm install --frozen-lockfile
pnpm test
pnpm build
pnpm dev
```

Android 版は JDK 21、Android SDK Platform 37.1、Build Tools 37.0.0 を使います。

```sh
cd android
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

テストは模擬 HTTP 応答を使うため API キーや課金は不要です。実際の生成を確認するときは1件を1Kで送り、完了後に「出力」から保存した画像を開いて確認します。

## API キー

Android は Android Keystore で暗号化します。Web は「端末に保存」がオンなら localStorage、オフなら sessionStorage を使います。共有端末では保存をオフにしてください。
