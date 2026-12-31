# Pathly - お出掛け記録アプリ

<div align="center">

<img src="docs/assets/pathly-logo.svg" alt="Pathly Logo" width="120" height="120" />

**GPS軌跡を自動記録し、お出掛けの思い出を残す Android アプリ**

[![Platform](https://img.shields.io/badge/platform-Android-green)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/language-Kotlin-blue)](https://kotlinlang.org)
[![minSdk](https://img.shields.io/badge/minSdk-34-orange)](https://developer.android.com/about/versions/14)
[![CI](https://github.com/y-nosuke/pathly/actions/workflows/android-build.yml/badge.svg)](https://github.com/y-nosuke/pathly/actions/workflows/android-build.yml)

</div>

## 📱 概要

**Pathly** は、お出掛けが好きな人向けの GPS 記録アプリです。外出中の移動経路を自動的に記録し、後から思い出を振り返ることができます。

## 🎯 主な機能

主要な機能だけを挙げています。チェック済みが実装済み、未チェックが今後の予定です。細かい要望と、それぞれが叶ったかどうかは [要望書](docs/requirements.md) にあります。

**リアルタイム記録**

- [x] 🛰️ GPS経路の自動記録・保存（バックグラウンド動作）
- [x] 📋 記録データの一覧表示・削除
- [x] 🗺️ 地図上での軌跡表示（Google Maps）
- [x] 🔴 リアルタイム経路表示・記録中ステータス
- [x] 💾 ローカルデータ保存（オフライン対応）

**事後振り返り・編集**

- [x] 🧹 GPSノイズ除去（位置補正）
- [x] 📍 立ち寄り場所の自動検出
- [x] ✏️ 立ち寄りの手動追加・付け替え・滞在期間の編集・メモ
- [x] 🏷️ 経路の名前・お気に入り・絞り込み／並べ替え
- [x] 📅 経路の一覧を年月（年 → 月）のまとまりで分け、見出しで開閉
- [x] 🧭 地図に映っている範囲の経路を探して、色分けで重ねて見る（記録画面）
- [ ] 📸 写真・動画記録
- [ ] ⭐ 場所の評価・コメント追加
- [ ] 🏷️ タグ付け機能

**場所・行きたい**

- [x] 📌 場所の登録・一覧（地図タップ・POIタップ・キーワード検索）
- [x] 🗒️ 行きたい場所リスト（優先度・メモ・訪問済み管理）
- [x] 🔗 場所から関連するお出掛け（経路）の一覧
- [x] 🗂️ 場所・経路の一覧を業種で絞り込み（カフェ・公園など。経路は立ち寄った場所の業種）
- [x] 🗾 場所・経路の一覧を地域（都道府県・市区町村、海外は国・都市）で絞り込み（経路は立ち寄った場所の地域）
- [x] 📂 場所の一覧を地域・業種のまとまりで分け、見出しで開閉

**データ**

- [x] 📤 記録・場所・設定の書き出し・読み込み（端末の故障・機種変更への備え）

**事前計画・詳細機能**

- [x] 🗓️ 計画（日付は後からでよい・日ごとに場所とメモを並べ、地図に番号と直線で出す。記録画面の地図にも今日の計画を重ねる。保存のたびの版を後から見比べ、前の版から編集し直せる）
- [x] ⛅ 計画の各日の天気予報（Open-Meteo）
- [x] ☀️ 記録の立ち寄りに、着いた時刻の天気（端末に保存）
- [x] 📷 経路に写真を残す（標準カメラの写真を選んで追加し、立ち寄りごとや地図の上で見る）
- [ ] 🧭 ルート計画・シミュレーション
- [ ] 🔄 データ共有・リアルタイム同期
- [ ] 📊 統計情報・分析機能

## 🏗️ 技術スタック

### フロントエンド

- **Language:** Kotlin
- **UI Framework:** Jetpack Compose
- **Architecture:** MVVM + Clean Architecture
- **Async:** Kotlin Coroutines + StateFlow

### バックエンド・データ

- **Database:** Room (SQLite)
- **BaaS:** Supabase（将来実装）
- **Location:** Google Play Services Location
- **Maps:** Google Maps SDK

### 開発

- **DI:** Hilt (Dagger)
- **Annotation Processing:** KSP
- **Testing:** JUnit4, MockK, Turbine, Compose Testing
- **Build:** AGP / Gradle / Kotlin（AGP 内蔵）。版は [`libs.versions.toml`](android/gradle/libs.versions.toml) と [`gradle-wrapper.properties`](android/gradle/wrapper/gradle-wrapper.properties) を参照
- **CI/CD:** GitHub Actions（PR ごとのビルド・テスト、タグでのリリース）・Dependabot

## 📋 プロジェクト構造

```text
pathly/
├── android/            # Android アプリ（Kotlin + Jetpack Compose）→ android/README.md
│   ├── app/            # アプリモジュール（ソース・ビルド設定）
│   └── gradle/         # Gradle wrapper・バージョンカタログ
├── docs/               # ドキュメント（要望 → 仕様 → 設計）。一覧は docs/README.md
│   ├── requirements.md # 要望書（★肝）
│   ├── roadmap.md      # ロードマップ
│   ├── specs/          # 仕様（何が起きるか）
│   ├── designs/        # 設計（どう作るか）
│   ├── development/    # 開発の進め方（ブランチ・コミット・PR）
│   ├── adr/            # 決定の記録（なぜそうしたか・没案）
│   └── assets/         # 画像・ロゴ
├── .github/            # GitHub Actions（CI・リリース）・Dependabot・PR テンプレート
├── .claude/            # Claude Code の設定（許可・フック）・スキル（skills/）・フックのスクリプト（hooks/）
├── .githooks/          # Git フック（Markdown 整形・コミットや push の形式の検査）
├── package.json        # 開発の道具の版（Markdown 整形の prettier）。npm ci で入れる
├── .vscode/            # エディタ設定（Prettier など）
├── CLAUDE.md           # 開発ガイド
└── README.md
```

## 🚀 開発

- **Android アプリ**: セットアップ・ビルド・テストは [android/README.md](android/README.md) を参照
- **Web 管理画面（Next.js）**: 将来追加予定

## 🔗 関連サービス

- **Google Cloud**: [コンソール](https://console.cloud.google.com/welcome) — Google Maps / Places の API キーと制限を管理（運用は [docs/designs/security.md](docs/designs/security.md)）
- **Cloudflare**: [R2 の管理画面](https://dash.cloudflare.com/?to=/:account/r2) — 写真の原本の保存先（バケット・鍵・ごみ箱の自動削除の設定。準備は [docs/development/r2-setup.md](docs/development/r2-setup.md)）

## 📖 ドキュメント

詳細は [`docs/`](docs/) に集約しています。

- [要望書](docs/requirements.md) — 実現したいことと、叶ったかどうか（★肝）
- [ロードマップ](docs/roadmap.md) — フェーズ・優先度・進捗
- [ドキュメント索引](docs/README.md) — 仕様（specs/）・設計（designs/）・開発の進め方（development/）・決定（adr/）
- [CLAUDE.md](CLAUDE.md) — 開発ガイド（規約・詳細コマンド）

## 📄 ライセンス

個人開発プロジェクトのため、**全権利を留保します（All Rights Reserved）**。著作権者の許可なく複製・改変・再配布・利用することを禁じます。詳細は [LICENSE](LICENSE) を参照してください。
