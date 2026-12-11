# NANO BANANA 3 — 8K Batch Imaging Studio

Google AI Studio（Gemini Studio）のAPIキーを使って、Google最新画像生成モデル **Nano Banana 3 (`gemini-nano-banana-3`)** の**全機能**をブラウザ上で高精細・並列バッチ処理できるプロフェッショナル・スタジオWebアプリです。

## 主な機能

- **8K Ultra-HD 解像度選択対応 (`1K` / `2K` / `4K` / `8K`)**
  - `16:9 @ 8K`（`10880 × 6120` / 66.6MP）をはじめ、全14種類のアスペクト比（`1:1`・`16:9`・`9:16`・`3:2`・`2:3`・`4:3`・`3:4`・`4:5`・`5:4`・`21:9`・`4:1`・`1:4`・`8:1`・`1:8` + `Auto`）と光学ファインダープレビューをリアルタイム表示。
- **最大14枚の参考画像添付（ドラッグ＆ドロップ / クリップボード貼付）**
  - キャラクター一貫性・オブジェクト忠実度・スタイル参照・ベース画像・マスクロール管理。
  - 「画像ごとにキュー展開」でドロップした複数画像を一括アップスケール／透過／スタイル変換可能。
- **Nano Banana 3 全7機能モード (`v1beta` Interactions API 完全対応)**
  1. **通常生成・参照編集**（T2I / 最大14枚I2I / `previous_interaction_id` マルチターン編集）
  2. **ネイティブ透過PNG**（`background="transparent"` + `image/png` + 自動アルファノイズ除去 `alpha < 16`）
  3. **ダイレクトアップスケール**（`task="upscale"` で最大8Kへ直接高解像度化）
  4. **レイヤーSVG生成**（`task="svg_layering"` で編集可能 `<g>` / `<text>` SVG とPNGプレビューを同時出力＋インスペクタ内でレイヤー表示切替）
  5. **ハードマスク精密編集**（内蔵Canvasマスクペインタで白`>127`/黒`0`の同解像度ロスレスPNGマスクを作成し、`image_metadata` アノテーション付き送信）
  6. **マルチレイヤー分解**（3〜6層のフルキャンバス登録済みPNG一括分解）
  7. **高密度視覚認識マップ**（インスタンスセグメンテーション・単眼メトリック深度マップ・3Dサーフェス法線マップ）
- **デュアル・バッチエンジン**
  - **ライブ並列バッチキュー**：最大8並列、一時停止/再開/停止、429/503自動リトライ、`{選択肢A, 選択肢B}` プロンプトマトリクス一括展開、CSV/TSV/JSON/JSONLインポート。
  - **公式 Gemini Async Batch API (`:batchGenerateContent`)**：18MB以下はインライン、超過時はブラウザからGemini Files APIへ自動リジューマブルJSONLアップロードし、ジョブ一覧・ポーリング・キャンセル・削除・結果画像ギャラリー取込まで完結。
- **その他全パラメータ対応**
  - Google Web検索 / 画像検索グラウンディング（引用・検索サジェスト表示）、思考レベル (`minimal` / `medium` / `high`)、思考サマリー、サービスティア (`standard` / `flex` / `priority`)、Seed＆バッチ連番Seed、System Instruction、人物生成制御、9カテゴリ安全性フィルタ、カスタムラベル。
- **8K 光学ルーペ・インスペクタ & ZIP一括出力**
  - 50%〜400%ズーム＆パン、前後比較スライダー、透過チェッカー切替、IndexedDB永続化、JSZip一括ダウンロード、TypeScript / Python / cURL / JSONLコード生成。

## クイックスタート

```bash
pnpm install
pnpm dev
```

ビルドおよびユニットテスト:

```bash
pnpm test
pnpm build
```

## セキュリティ

APIキーはブラウザ内（デフォルトは `sessionStorage`、任意で `localStorage`）のみで保持され、Google Gemini API (`generativelanguage.googleapis.com`) へ直接通信します。第三者サーバーへ送信されることはありません。
