# Pathly Android

Pathly の Android アプリ（Kotlin + Jetpack Compose）。プロジェクト全体の概要は
[ルート README](../README.md)、要望・仕様・設計は [docs/](../docs) を参照してください。

## 🚀 セットアップ

### 必要な環境

- Android Studio（最新版）
- Android SDK 37
- JDK 25（Gradle が `gradle/gradle-daemon-jvm.properties` に従って選ぶ。無ければ自動で取得する）

### Google Maps API キー

`android/local.properties` に API キーを追加します。

```properties
GOOGLE_MAPS_API_KEY=your_google_maps_api_key_here
```

## 🔨 ビルドと実行

以下のコマンドは `android/` ディレクトリで実行します。

```bash
# デバッグビルド
./gradlew assembleDebug

# 実機/エミュレータへインストール（開発版 com.pathly.debug として入る）
./gradlew installDebug
```

開発版は普段使いのリリース版（`com.pathly`）とは別アプリで、データも別です。
版の付け方・リリースの手順は [docs/designs/release.md](../docs/designs/release.md) を参照。

## 🧪 テスト

```bash
# 単体テスト
./gradlew test

# インストルメンテーションテスト（実機/エミュレータが必要）
./gradlew connectedAndroidTest

# 静的解析
./gradlew lint

# コードフォーマット（Kotlin / spotless + ktlint）
./gradlew spotlessApply
```

## 📋 パッケージ構成

```text
app/src/main/java/com/pathly/
├── di/                # 依存性注入（Hilt modules）
├── data/              # データ層
│   ├── local/         # Room（database・DAO・entity・migration）
│   ├── repository/    # 集約の Repository とクエリの実装（Room）
│   ├── places/        # Google Places 連携（命名・テキスト検索）
│   ├── weather/       # 天気予報（Open-Meteo）
│   ├── photos/        # 写真の縮小版のファイル
│   ├── settings/      # SharedPreferences（記録間隔・位置の取り方・地図の表示）
│   ├── tracking/      # 記録サービスの制御と端末の状態（TrackingController）
│   ├── outbox/        # アウトボックス（後で引く名前・地域の表と処理）
│   ├── work/          # WorkManager のジョブ（アウトボックスの処理）
│   ├── crash/         # 異常終了の記録（端末内に残す・設定で見る）
│   └── backup/        # データの書き出し・読み込み
├── domain/            # ドメイン層
│   ├── usecase/       # 書き込みの入口（場所の編集・立ち寄りを直す・経路を直す・計画を書く・記録を始める・点を受ける・終える など）とその入出力
│   ├── shared/        # 集約をまたぐ値オブジェクト（座標・GPS の点・距離の計算・補正）・id の型・イベントと集約の土台・Unit of Work
│   ├── place/         # 場所の集約（行きたい・訪問済み・履歴の決まり）・イベント・集約の Repository の interface・場所の確保（PlaceAllocation）・優先度・業種・地域
│   ├── track/         # 経路の集約（立ち寄りの決まり）・イベント・集約の Repository の interface
│   ├── plan/          # 計画の集約（行の並び・状態の決まり）と計画の下書きの集約・イベント・集約の Repository の interface・計画の状態
│   ├── recording/     # 記録中の集約（記録中の立ち寄りの決まり）・イベント・集約の Repository と点の列の interface・立ち寄りの検出（StopDetector）
│   ├── photo/         # 経路の写真の画像の置き場の interface
│   ├── query/         # 読み出しの interface（経路・立ち寄り・場所と行きたい・計画・記録中の立ち寄り中・集約の判断の材料）と読み出しの形（〜View など）
│   ├── gateway/       # 外への通信の interface（場所の検索・最寄りの施設・地域・天気予報）とその戻り値
│   ├── settings/      # 設定の interface（記録間隔・位置の取り方・地図の表示など）と値の型
│   └── policy/        # ポリシー（イベントを受けて別の集約を直す）・投影（版と状態の変化を書き足す）
├── presentation/      # プレゼン層（画面ごとの ViewModel・State・Screen）
│   ├── tracking/      # 記録
│   ├── history/       # 履歴・経路詳細
│   ├── places/        # 場所・行きたい
│   ├── plans/         # 計画（一覧・詳細）
│   ├── stops/         # 立ち寄りの追加・付け替え（画面をまたいで使う）
│   ├── common/        # 画面をまたぐ部品（フローティングシート・地図の描画・確認ダイアログ）
│   ├── settings/      # 設定
│   └── navigation/    # ボトムナビ・NavHost
├── service/           # 記録サービス（LocationTrackingService）
├── util/              # Logger・権限・日時フォーマット
└── ui/theme/          # Compose テーマ（PathlyAndroidTheme）
```

アーキテクチャの詳細は [docs/designs/architecture.md](../docs/designs/architecture.md) を参照。
