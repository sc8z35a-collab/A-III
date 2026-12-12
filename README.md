# BISTA — APEX-OVERDRIVE Native Computational Camera

POCO F7（HyperOS 4 / Android 17・API 37）完全特化・動画最優先のネイティブ無音＆ハードウェア100%飽和カメラプロジェクト。

## ドキュメント
- [システム構造設計書 v3.0 APEX-OVERDRIVE](docs/ARCHITECTURE.md)

## 現在のフェーズ: Phase 0 — APEX Hardware Lab APK
POCO F7（Sony IMX882 / OmniVision OV08F / OmniVision OV20B / Snapdragon 8s Gen 4 / Adreno 825 / Hexagon NPU / UFS 4.1）の真のハードウェア上限を実測・JSONエクスポートするための専用実験スイート（`Exp-01`〜`Exp-14`）。

### ビルド要件
- JDK 21+
- Android SDK Platform 37.2 (`platforms;android-37.2`) / Build-Tools 37.0.0
- Android NDK 30.0.16248370 / CMake 3.31.6
- `minSdk = 37`, `targetSdk = 37`, `compileSdk = 37.2` (Android 17 QPR2)

### ビルド手順
```bash
# R8最適化＋ネイティブシンボルストリップ済み実機検証APK（約2.6MB）
./gradlew :app:assembleRelease
```
出力APK: `app/build/outputs/apk/release/app-release.apk`（デバッグ版: `./gradlew :app:assembleDebug`）