# Pathly ドキュメント

お出掛け記録アプリ Pathly のドキュメント。**要望 → 仕様 → 設計** を分離して管理します。

- **要望（Why / なにをしたいか）**: ユーザーの「こうしたい」だけを記録。実現方法は書かない
- **仕様（What）**: 要望をどう満たすか（ロジック・画面・データ）
- **設計（How）**: どう作るか（構成・技術）

> 肝は [requirements.md](requirements.md)。要望と仕様・設計を混ぜないことで、「本当は何をしたかったか」を見失わず、仕様・設計を後から自由に組み替えられます。

---

## ドキュメント一覧

### 要望・計画

| ファイル                           | 内容                        |
| ---------------------------------- | --------------------------- |
| [requirements.md](requirements.md) | 要望書（実現したいこと）★肝 |
| [roadmap.md](roadmap.md)           | フェーズ・優先度・進捗      |

### 仕様（What）— 概要。これだけ読めば「何が起きるか」が分かる

| ファイル                                         | 内容                                         |
| ------------------------------------------------ | -------------------------------------------- |
| [specs/recording.md](specs/recording.md)         | 記録（開始・継続・間隔・保存するもの・補正） |
| [specs/stops.md](specs/stops.md)                 | 立ち寄り（判定・手直し・削除）               |
| [specs/places.md](specs/places.md)               | 場所（名前・登録・行きたい・一覧・削除）     |
| [specs/tracks.md](specs/tracks.md)               | 経路（名前・お気に入り・絞り込み・並べ替え） |
| [specs/photos.md](specs/photos.md)               | 写真（候補から追加・経路詳細で見る）         |
| [specs/plans.md](specs/plans.md)                 | 計画（日ごとの行・日付・実績・地図に重ねる） |
| [specs/map.md](specs/map.md)                     | 地図タップ（画面 × モード × 表示）           |
| [specs/security.md](specs/security.md)           | データの扱いとプライバシー                   |
| [specs/backup.md](specs/backup.md)               | データの書き出し・読み込み                   |
| [specs/crash-reports.md](specs/crash-reports.md) | 異常終了の記録（端末内に残す・設定で見る）   |
| [specs/screens.md](specs/screens.md)             | 画面と遷移                                   |
| [specs/model.md](specs/model.md)                 | データモデル（概念・つながり・消え方）       |
| [specs/glossary.md](specs/glossary.md)           | 用語集（データ・処理の日英対応）             |

### 設計（How）— 詳細。**同名の仕様があれば、その作り方**

| ファイル                                           | 対応する仕様  | 内容                                     |
| -------------------------------------------------- | ------------- | ---------------------------------------- |
| [designs/smoothing.md](designs/smoothing.md)       | recording     | 補正のアルゴリズム・増分確定・調整       |
| [designs/stops.md](designs/stops.md)               | stops         | 増分検出と境界・手直しの実装・孤立回収   |
| [designs/places.md](designs/places.md)             | places        | 同定・由来・命名（Places API）・表示名   |
| [designs/ui.md](designs/ui.md)                     | map / screens | 地図描画の共通化・非モーダルシート       |
| [designs/ui-direction.md](designs/ui-direction.md) | screens       | 画面の型・確認と保存の決まり・棚卸し     |
| [designs/architecture.md](designs/architecture.md) | —             | レイヤーと依存の向き・構成の判断         |
| [designs/database.md](designs/database.md)         | model         | テーブルの関係・削除の作り・索引         |
| [designs/domain-model.md](designs/domain-model.md) | model         | 集約・値オブジェクト・イベント・ポリシー |
| [designs/security.md](designs/security.md)         | security      | 暗号化の可否・鍵・API キー・権限の持ち場 |
| [designs/logging.md](designs/logging.md)           | —             | ログの規約                               |
| [designs/testing.md](designs/testing.md)           | —             | テスト戦略                               |
| [designs/release.md](designs/release.md)           | —             | 版の付け方・開発版とリリース版・リリース |

### 開発の進め方 — 作業の手順と約束ごと

| ファイル                                                       | 内容                                              |
| -------------------------------------------------------------- | ------------------------------------------------- |
| [development/branch-and-pr.md](development/branch-and-pr.md)   | ブランチ名・コミットメッセージ・PR・マージ        |
| [development/issues-and-adr.md](development/issues-and-adr.md) | Issue・ADR・ドキュメントの住み分け                |
| [development/parallel.md](development/parallel.md)             | Issue を並行して進めるときの決まり                |
| [development/r2-setup.md](development/r2-setup.md)             | 写真の原本の保存先（Cloudflare R2）の準備         |
| [development/ai-practice.md](development/ai-practice.md)       | pathly での AI 駆動開発の今の姿と学び（話題ごと） |

### 決定（Why this way）

| ファイル     | 内容                                                                             |
| ------------ | -------------------------------------------------------------------------------- |
| [adr/](adr/) | アーキテクチャ決定記録（決定と背景・没案）。`node scripts/adr.mjs <タグ>` で探す |

---

## 運用ルール

- **新しい要望が出たら** → `requirements.md` に `- [ ] 〜したい`（日付・Issue 番号付き）を追記。Issue が先にできたときは、着手した PR か棚卸しで足す（[development/issues-and-adr.md](development/issues-and-adr.md) の「要望書との突き合わせ」）
- **作り方を決めたら** → `specs/`（何を）と `designs/`（どう）に落とす
- **設計上の分かれ道を決めたら** → `adr/` に決定を1枚（なぜ・没案）。設計書には現状だけ残す
- **将来やりたい技術的な構想** → `roadmap.md` の「温めている案」（設計書には置かない）
- **進捗** → `roadmap.md` で管理。要望書には、要望が叶ったかのチェックだけを付ける

### 概要（specs）と詳細（designs）の線引き

**ざっくり知りたいときに specs だけ読めば済む**ようにするのが目的。判断に迷ったらこれで決める。

> **実装を全部書き直しても、この記述は残るか？**
> 残る → **仕様（specs）**。外から見える約束・決めた値。
> 変わる → **設計（designs）**。どう実現するか。

| 仕様（specs）                                 | 設計（designs）                            |
| --------------------------------------------- | ------------------------------------------ |
| 50m 圏内に 3 分いたら立ち寄りとする           | 境界以降だけをインクリメンタルに検出する   |
| 表示名は 自分の名前 → Google 名 → 住所 → 座標 | 表示名は射影で LEFT JOIN して解決する      |
| 一度名前を引いた場所は自動で引き直さない      | 「引いたか」は解決ログの行の有無で判定する |
| 削除は即時実行し、スナックバーで取り消せる    | 実体を 1 件控えて元の ID のまま再挿入する  |
| 絞り込みは 3 軸独立、並べ替えは軸＋昇降       | 純関数で適用し、ViewModel は状態だけ持つ   |

- **同じ事実を両方に書かない。** 「50m/3分」を specs にも designs にも書けば、必ず片方が腐る。
  designs は「仕様は specs にある」を前提に、How だけを書く。
- **クラス名・パッケージ名・ファイルパスは specs に書かない。** それは実装を差し替えれば変わるもの。

### 書くときの原則

- **specs から designs へリンクを張らない** → 仕様は実現方法を知らずに成立させる。詳細は
  「対応する designs を見る」で辿れれば十分で、そのための**対応はファイル名と章立てで表す**
  （リンクで繋がない）。画面仕様の詳細が知りたければ画面設計を見る、で成立させる。
  逆向き（`designs → specs`・`designs → requirements`）は張ってよい。
- **設計書は「無いと困る」ときだけ置く** → 仕様を読めばそのまま実装できるなら、設計書は要らない。
  コードを読めば分かることしか書いていない設計書も置かない。**残す価値があるのは、
  コードからは意図が読み取れないもの**（なぜその境界か、なぜそこに置いたか、何と何を揃えているか）。
- **コードを見れば分かることは書かない** → 現行コードの写し（クラス本体・ディレクトリツリー・依存バージョンのピン留めなど）は、いずれ実装とズレて誤情報になるため docs に置かない。docs に書くのは**コードからは読み取れないもの**＝「何をしたいか（仕様・要望）」「今どうなっているか（設計）」「未実装の設計案・ポリシー」。具体値（バージョン・シグネチャ等）は実コード／Gradle 定義を正とし、docs からは参照に留める。
- **設計判断（なぜ・没案）は ADR に、設計書には現状の概略を** → 設計書は「今どうなっているか」を読むためのもの。決定の背景・却下した案は [adr/](adr/) に 1 決定 1 ファイルで残し、設計書からは参照リンクに留める（設計書が経緯で薄まらないように）。
  - 線引きの目安: **一文で足りる「なぜ」は設計書に残してよい**（読むのに要る前提）。「かつては〜だった」「旧〜は廃止した」のように**過去の姿を説明し始めたら ADR へ移す**。ADR は実装より**あとから書いてもよい**。
- **終わった作業の記録を設計書に残さない** → 「段階リリース 1〜7（済）」のような進捗・移行手順は、完了した時点で消す。進捗は [roadmap.md](roadmap.md)、マイグレーションの手順は `DatabaseMigrations` と `schemas/*.json` が正。
- **テーブルの列定義を設計書に写さない** → 概念モデルは [specs/model.md](specs/model.md)、テーブルの関係は [designs/database.md](designs/database.md)、列の実体は Room エンティティと `schemas/*.json`。設計書には「なぜその形か」（外部キーを CASCADE にする/しない、行の有無に意味がある、など）だけ書く。二重管理すると必ず片方が腐る。
- **振る舞いの約束は「〜のとき → 〜になる」の場面で書く** → 場面はそのままテストの名前と中身になる（ADR-0062）。
  例: 「50m の範囲に 3 分とどまる → 立ち寄りが 1 つできる」「スキーマに合わないファイルを読み込む → どこが違うかを出して断る」。
  新しく書く節・直す節から使い、今ある仕様を一斉に書き直さない。画面の並びのような形の約束は、今までどおり図と表で書く。
- **仕様の見出しはテストから指される** → 見出しを変えたら、指しているテスト・コードのコメントも直す
  （`node scripts/spec-test-map.mjs` が切れを見つける。[designs/testing.md](designs/testing.md) の「仕様とテストの対応」）。
