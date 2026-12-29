# 写真の原本の保存先（Cloudflare R2）の準備

端末ごとにやるのは最後の「鍵を入れる」だけ。料金は申し込みの前に [R2 の料金](https://developers.cloudflare.com/r2/pricing/) で確かめる（月 10GB までは無料枠。超えると保存量に応じて課金される）。

1. Cloudflare のアカウントを作り、管理画面の R2 から申し込む（無料枠で使う場合も申し込みが要る → [始め方](https://developers.cloudflare.com/r2/get-started/)）。
2. バケットを 1 つ作る（公開はしない）。
3. バケットの設定で、オブジェクトのライフサイクルのルールを足す: **接頭辞 `trash/` のオブジェクトを 30 日で削除**。これが無いと、外した写真の原本が残り続ける。
4. R2 の API トークンを作る。権限は **Object Read & Write**、対象は**このバケットだけ**（→ [トークン](https://developers.cloudflare.com/r2/api/tokens/)）。表示される次の 4 つを控える。シークレットは一度しか表示されない。
   - エンドポイント（`https://<アカウント ID>.r2.cloudflarestorage.com`）
   - バケット名
   - アクセスキー ID
   - シークレットアクセスキー
5. Pathly の設定タブの「写真の原本の保存先」に 4 つを入れる。

鍵が漏れたと思ったら、Cloudflare でトークンを削除して作り直し、Pathly に入れ直す。
