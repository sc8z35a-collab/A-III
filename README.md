# 水瀬町の記録

**GEMINI 4 NEON　最大の恥**

写真館の軒先にある赤い箱から、調査が始まります。人も車もいない水瀬町を歩き、宣伝と実装の食い違いをたどる一人称の探索ゲームです。町に散らばる6箱の記録を好きな順に集め、駅前通りの北端にある時計塔へ向かってください。

**[Android 用 APK をダウンロード](https://github.com/sc8z35a-collab/A-III/raw/refs/heads/main/dist/Minase.apk)**　・　[SHA-256](dist/Minase.apk.sha256)

![水瀬町の商店街](docs/street.jpg)

## インストール

Android 8.0 以降、OpenGL ES 3.0 と WebGL 2 対応の Android System WebView が必要です。スマートフォンを横向きにして起動してください。大画面端末などで OS が横向きを固定しない場合は、端末を回転してください。

アプリ ID は旧 BISTA と同じ `com.bista.apex.lab` です。配布 APK は新しい鍵で署名しています。署名が異なる旧版から上書きできないときは、必要なデータを退避してから旧版をアンインストールしてください。アンインストールやアプリデータの消去で、このゲームの進行状況も消えます。

## 操作

| 操作 | タッチ | キーボードとマウス |
| --- | --- | --- |
| 歩く | 画面左側をドラッグ | W・A・S・D |
| 見回す | 画面右側をドラッグ | ドラッグまたは矢印キー |
| 記録を開く | 箱のそばで「調べる」 | E |
| 行き先を選ぶ | 右上の地図から地点を選ぶ | M |
| 資料を読み返す | 右上の記録帳 | J |
| 町に戻る | 閉じるボタンか端末の「戻る」 | Esc |

![水瀬町案内図と現在地](docs/map.jpg)

地図の青い矢印が現在地、緑の家の白い切り欠きが玄関です。駅前の町家、畑のそばの平屋、川向こうの茅葺きなど **24軒** に歩いて入れます。表示される距離は直線距離です。川は2本の橋のどちらかを渡ってください。地点と発見した記録は端末内に自動保存されます。

![川と柳橋](docs/river.jpg)

![民家の板間と座敷](docs/house.jpg)

## 収録資料と素材

- [旧版の記録](https://github.com/sc8z35a-collab/A-III/blob/9f42f5dac2f6fc1176afa1efe1c332525f14a5a75c0577d2ab6ca33772cf3428/app/src/main/java/com/bista/app/ShameEvidenceData.kt)から、46件の本文・出典・コード例、10件の引用、5件の履歴を収録しました。技術評価と行番号は当時の記述です。町、登場する店舗と探索用の物語はフィクションです。
- 提供された24枚の3×3シートを WebP に変換し、計216区画から210区画を景観と建物の描画に使用しています。シートの境目を除き、各区画を個別に縮小・反復して表示します。
- 空は Poly Haven の [Kloofendal 48d Partly Cloudy (Pure Sky)](https://polyhaven.com/a/kloofendal_48d_partly_cloudy_puresky)（CC0）。樹冠と低木には本作用に生成した透過素材を使用しました。窓と川面の映り込みには町で作成した静的なキューブマップを使います。画面例はゲームの描画エンジンを Chromium で動かしたものです。
- 光と影の描画はラスタライズ、シャドウマップと接地陰影です。レイトレーシングは使用しません。カメラ、マイク、録画、常駐サービス、通信、旧計測モジュールはありません。アプリが要求する Android 権限はありません。

## ビルドと確認

JDK 21、Android SDK Platform 37.2、Build Tools 37.0.0、Node.js 22 以降を使います。ゲームの実行に Node.js、CDN、外部サーバーは不要です。

```sh
node --test tests/town.test.mjs
./gradlew :app:lintRelease :app:assembleRelease
(cd dist && sha256sum -c Minase.apk.sha256)
```

`assembleRelease` の出力は `app/build/outputs/apk/release/app-release-unsigned.apk` です。手元で試すには `./gradlew :app:assembleDebug` も使えます。GitHub Actions のテスト APK はビルドごとに一時鍵で署名します。配布用の秘密鍵はリポジトリに含めません。

画面テストには Playwright と Chromium を使います。タッチ操作、経路、復元、記録の開閉、時計塔の解放条件を確認できます。

```sh
npm install --no-save --package-lock=false playwright
npx playwright install chromium
node tests/webview.cjs
```
