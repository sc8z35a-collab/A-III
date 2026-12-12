# BISTA — APEX-OVERDRIVE Native Computational Camera

POCO F7（`25053PC47G` / `onyx` / HyperOS 4 `OS4.0.2.0.XOLMIXM` / Android 17・API 37）完全特化・動画最優先のネイティブ無音＆ハードウェア100%飽和カメラアプリ。

## ドキュメント＆実測レポート
- [システム構造設計書 v3.0 APEX-OVERDRIVE（実測確定値反映済）](docs/ARCHITECTURE.md)
- [Phase 0 POCO F7 実機ハードウェア検証レポート (2026-12-12)](docs/experiments/poco_f7_phase0_20261212.json)

## 現在のフェーズ: Phase 1 — Video-First Native Cinema Engine (`v0.2.0-phase1-cinema`)
実機 POCO F7 で確定したハードウェア定数（`BGGR` CFA / RS歪み `26.26ms` & `19.44ms` / `466Hz lsm6dsv` ジャイロ / 隠し超広角 `ID=2` / `160 Mbps` HW HEVC / 画面オフ FGS）に基づき構築した完全無音シネマカメラ：
- **3 レンズ＋超解像ズーム**: 隠し超広角 `0.6×` (`ID=2` OV08F)・背面メイン `1×` (`ID=0` IMX882)・`2×/4×` TAA-SR 超解像ズーム・インカメラ `FRONT 4K` (`ID=1` OV20B `2592×1944` → Adreno 825 1.5× TAA-SR 4K)
- **Adreno 825 Vulkan 1.3 リアルタイム ISP**: ゼロコピー `AHardwareBuffer` (`PRIVATE/YUV/HLG10`) ＋ **Live 16-bit Bayer RAW16 5×5 Malvar-He-Cutler BGGR デモザイク**、`BISTA-Log` / `HLG10` / `Rec.709`、Rec.709 監視 LUT、フォーカスピーキング、ゼブラ、**64×32 GPU リアルタイム輝度ウェーブフォーム**
- **BISTA HyperGimbal**: 専用 `466Hz` ネイティブ IMU スレッド（`CLOCK_BOOTTIME` 同期）による 16 ストリップ走査線別 RS 歪み除去・速度適応平滑化・**360° 水平維持（Horizon Lock）**・OIS 自動 OFF ロック
- **シネマ録画 & 画面オフ FGS & 15秒プリレコード**: `c2.qti.hevc.encoder(.hdr)` 最大 **160 Mbps 10-bit HEVC**（4K60 / 4K30 RAW ISP / FHD 120・240fps HFR）＋ 48kHz 320kbps AAC 録音、**15秒プリレコード・タイムマシン**、**画面オフ継続録画 FGS**（通知バーから無音フル解像度 Adobe `.dng` 撮影可能）
- **APEX Hardware Lab（Phase 0.5）**: アプリ内 `LAB` タブに `Exp-01`〜`Exp-14` を常設（`Exp-10` NaN 修正済 + `4096×2304 RAW10 @ 60fps` 実測プローブ追加）

### ビルド要件
- JDK 21+
- Android SDK Platform 37.2 (`platforms;android-37.2`) / Build-Tools 37.0.0
- Android NDK 30.0.16248370 / CMake 3.31.6
- `minSdk = 37`, `targetSdk = 37`, `compileSdk = 37.2` (Android 17 QPR2)

### ビルド手順
```bash
# R8最適化＋ネイティブシンボルストリップ済み実機APK（arm64-v8a / 16KBページアライメント）
./gradlew :app:assembleRelease
```
出力APK: `app/build/outputs/apk/release/app-release.apk`