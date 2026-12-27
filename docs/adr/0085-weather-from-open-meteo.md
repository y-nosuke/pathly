# 0085. 天気予報は Open-Meteo から、丸めた座標で取る

- Status: Accepted
- Date: 2026-12-27
- Tags: 計画, アーキテクチャ

## Context（背景）

日付のある計画の詳細に、各日の天気予報を出したい（#331）。行き先・持ち物・日をずらすかを決めるので、出発の 1〜2 週間前から見たい。
pathly は一人で使う非商用のアプリで、位置の送り先はこれまで Google だけだった。

## Decision（決定）

- [Open-Meteo](https://open-meteo.com/) の無料の API を使う（キー不要・今日を含めて 16 日・非商用・CC BY 4.0）。
- 送る座標は**小数 2 桁（約 1km）に丸める**。天気には十分で、送る位置は粗くできる。
- 出典「天気: Open-Meteo.com」のリンクを、天気を出す画面に添える。
- 通信は `domain/gateway` の `WeatherForecasts` に置き、実装は `HttpURLConnection` で書く（HTTP のライブラリは足さない）。
- 予報は 1 時間だけメモリに覚え、DB には残さない。

## Alternatives（検討した没案）

- **OpenWeather の無料枠** … アカウントはあるが、予報が 5 日先まで（3 時間ごとの値を日ごとにまとめる必要もある）。API キーを APK に入れることになる → 却下。
- **OpenWeather の One Call** … 日ごとの値は取れるが、別の申し込みとキーの管理が要る → 却下。
- **Google の Weather API** … 送り先が増えないが、キーと課金の管理が要り、日ごとの予報は 10 日先まで → 却下。

## Consequences（結果・トレードオフ）

- 座標の送り先が Google のほかに増える（[specs/security.md](../specs/security.md)）。
- **広告や課金を入れるなら、無料の API は使えない**。有料の契約か、別の API に替える。
- 稼働の保証は無い。取れなければ天気を出さないだけにする。
