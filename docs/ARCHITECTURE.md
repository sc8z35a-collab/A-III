# BISTA v3.0 APEX-OVERDRIVE — ハードウェア100%飽和型 コンピュテーショナル無音カメラ システム構造設計書

> [!IMPORTANT]
> **プロジェクト前提（確定要件）**
> 1. **実機反復実験ドリブン**: 実機 POCO F7 上で Phase 0 実験APKを走らせ、実測値（HAL開放・帯域・熱・ジャイロ同期・LRA微振動・インカメラOV20B上限・デュアルカム同時稼働）に基づいて全パイプラインを最適化する。
> 2. **動画最優先（Video-First）**: 動画の画質・手ぶれ補正・高FPS・超高解像度・バックグラウンド継続収録・インカメラ4K化を中核として先行実装し、その高速RAW基盤の上に写真・独自RAWの限界突破エンジンを載せる。
> 3. **完全特化構成**: `minSdk = 37` / `compileSdk = 37` / `targetSdk = 37`（**POCO F7 + HyperOS 4 + Android 17 API 37 専用**）。旧OS互換を一切排除し、ハードウェア直結で性能を100%使い切る。
> 4. **完全無音＆OS透明性準拠**: `Camera2 NDK` 正規パスによりアプリ起因のシャッター音をゼロ化。バックグラウンド継続撮影・画面オフ録画は **Android 17 正規の Foreground Service（`camera|microphone` / `mediaProcessing`）** として実装し、OSのプライバシーインジケーター（緑アイコン）や通知を隠蔽・回避するステルス行為は一切行わず、正当な長時間・マルチタスク・省熱撮影基盤として設計する。

---

## 0. 実機検証済み POCO F7 シリコン確定パラメータ（Phase 0: `2026-12-12` 実測）

実機レポート [`docs/experiments/poco_f7_phase0_20261212.json`](./experiments/poco_f7_phase0_20261212.json)（`25053PC47G` / `onyx` / `SM8735` / `OS4.0.2.0.XOLMIXM` / Android 17 `API 37`）により確定したハードウェア定数：

- **完全無音（Exp-01）**: `CONFIRMED_SILENT`（`mustPlayFlag = true` 環境下で背面 `0`・前面 `1` とも純粋 Camera2 NDK で完全無音）。Xiaomi Camera Extensions = `0` 種。
- **全 5 カメラ `LEVEL_3` + `RAW16/RAW10`（Exp-02/03/14）**:
  - `id="0"`（背面メイン IMX882）：`4096×3072` / `4096×2304`、CFA = **`BGGR`（`3`）**、RS歪み = **`26.26 ms`**、実測 `30.01 fps`、露光幅 `51.28 µs – 1.0 s`（**`14.25 stop`**）、純アナログ ISO `50–2239`、動的レンジ `STANDARD / HLG10`。
  - `id="1"`（前面 OV20B）：`2592×1944`（RAW16/RAW10）、RS歪み = **`19.44 ms`**、実測 `30.00 fps` → **Path B（1.5× GPU TAA-SR → 4K DirectLog/HLG10）** 確定。
  - `id="2"`（**隠し超広角 OV08F 開放**）：`3264×2448`（8MP `LEVEL_3` RAW16/RAW10）。`id="3","4"` は論理マルチカム `[0, 2]`。
  - `50MP MAX_RESOLUTION` HAL はロック（`null`）→ 静止画超高解像度は `4096×3072` RAW マルチフレーム合成（PixelShift-Ultra / MFSR）を主軸に確定。
- **Adreno 825 Vulkan 1.3.284（Exp-04/07）**: `AHardwareBuffer` ゼロコピー全通過（RGBA / YUV `extFmt=647` / RAW Blob 16MB / 実カメラ 25/25f）。4K DirectLog+RSワープ SPIR-V 演算 **`0.579 ms`（1,726.5 fps）**。ADPF 5スレッド＆Thermal Lv.0 確認。
- **UFS 4.1 & NEON（Exp-05）**: `fdatasync` 込み持続書込 **`1,177.48 MB/s`**（ピーク `2,643.74 MB/s`）。NEON 8スレッド DPCM 圧縮は 4K **`3.00 ms`（333 fps）** / 8K **`6.95 ms`（144 fps）**。
- **HW エンコーダ（Exp-06/09）**: `c2.qti.hevc.encoder` 上限 **`7680×7680` / `4K@96fps` / `8K@24fps` / `160 Mbps`**、`c2.qti.hevc.encoder.hdr` は **`4K@60fps` / `160 Mbps`**（`Eclipsa=false`、`CQ` は HEIF 512px のみ → 高ビットレート VBR 採用）。FHD `1920×1080@240fps` ネイティブ HFR 確認。
- **HyperGimbal IMU & OIS 制約（Exp-11）**: `lsm6dsv` 非補正ジャイロ **`465.5 Hz`**（`p99=2.19 ms`）・`CLOCK_BOOTTIME` 同期。`STATISTICS_OIS_SAMPLES` 非公開（`0` バッチ）→ HyperGimbal 極限安定化／360° Horizon Lock 時は **OIS OFF 固定** で OIS-EIS 干渉を完全排除。
- **Hexagon NPU（Exp-08）**: `FEATURE_NPU=false` だが `/vendor/lib64/libQnnHtp.so`・`libcdsprpc.so`・`/dev/fastrpc-cdsp` など QNN HTP 経路 **7/7 検出**。
- **FGS / デュアルカム / 画面（Exp-13/14）**: 画面オフ FGS **`408` フレーム連続取得（Thermal Lv.0）**、同時デュアルカム **`[0, 1]`**、空き RAM `5.27/10.97 GB`（プリレコード推奨 `971 MB`）、ディスプレイ **`3200 nits` / `120 Hz` HDR**。

---

## 1. POCO F7 物理性能100%飽和バジェット

POCO F7 に搭載された全シリコン（CPU・GPU・NPU・Triple ISP・IMU・RAM・UFS 4.1・12-bit 3200 nits pOLED・LRA）を余すことなく並列稼働させるリソース配分設計。

| ハードウェア | 物理スペック（POCO F7） | BISTA APEX-OVERDRIVE での100%使い切り設計 |
| :--- | :--- | :--- |
| **リアメインセンサー** | **Sony IMX882（LYT-600）**<br>1/1.953型（8.192mm）・50.33MP（8192×6144, 0.8µm）/ 4-in-1 12.5MP（1.6µm）・f/1.5 6P・**OIS**・全画素PDAF | ・横8192px > 8K（7680px）を活かした**8K RAW/VSR動画**<br>・**ピクセルシフト / MFSR**でデモザイク劣化ゼロの50〜200MP True-RGB<br>・マルチ露出スタックで **18〜22+ Stop FP32放射輝度** |
| **インカメラセンサー** | **OmniVision OV20B**<br>20MP（約5120×3840）・1/4型・f/2.2（公式は1080p60上限） | ・**公式1080p上限を突破する4K DirectLog / TAA-SR動画**<br>・OIS非搭載を補う **1000Hzジャイロ HyperGimbal**<br>・小センサーの弱点を覆す **HyperRAW / MFSR（40MP True-RGB）/ Radiance32逆光完全克服** |
| **リア超広角センサー** | **OmniVision OV08F**（8MP, f/2.2） | 隠し物理IDプローブ＋メインカメラとの **同時デュアルカム収録**・HyperRAW統合 |
| **CPU（全大コア）** | **Snapdragon 8s Gen 4（SM8735）**<br>1× Cortex-X4（3.21GHz）+ 7× Cortex-A720（3.0/2.8/2.02GHz） | **ADPF（`APerformanceHint`）** でスケジューラへフレーム予算を明示通知し、全8大コアで **NEON SIMD 並列ロスレスRAW圧縮（DPCM-Rice / Zstd）**、非同期8Kエンコード、`.bxr` / DNG 1.7 / OpenEXR 生成を最大クロック駆動 |
| **GPU** | **Adreno 825**（1.15GHz / 2-Slice専用メモリ）<br>**約 2,355 GFLOPS** / **Vulkan 1.3**（FP16・Subgroup最適化） | **独自リアルタイム Vulkan Compute ISP**: ゼロコピーDirectLog、HyperGimbal 32×18メッシュワープ、TAA-SR動画超解像ズーム、120Hzリアルタイム計測器群（ウェーブフォーム/フォルスカラー等）、ウィーナーマージ＆MFSR |
| **NPU** | **Qualcomm Hexagon NPU（HTP）**<br>共有メモリ2倍 / INT4・INT8・INT16・FP16 | Android 17 `FEATURE_NEURAL_PROCESSING_UNIT` + **LiteRT QNN HTP（AOT）**: データ整合性制約付きHyperZoom超解像、超暗所RAWデノイズ、4K120物理モーションフレーム補間、インカメラ顔/瞳トラッキング露出制御 |
| **Triple ISP & HWコーデック** | **Qualcomm Spectra 18-bit Triple AI ISP**<br>公式HW録画: 4K@60fps HDR / 1080p@480fps | ・3本の独立18-bitパイプラインを活かした **前後・広角/超広角 同時独立フル解像度録画**<br>・HW上限超え（8K・4K120・RAW動画）は **UFS 4.1 RAW直書き→非同期/タイル分割エンコード** で突破 |
| **IMU / OIS / LRA** | **800〜1000Hz MEMSジャイロ**＋**OISホールセンサー**（`STATISTICS_OIS_SAMPLES`）＋**X軸LRAハプティクス** | ・**1000Hzジャイロ＋OIS＋0.5秒ルックアヘッド非因果軌道最適化（HyperGimbal）**<br>・**X軸LRA極微パルスによる能動ピクセルシフト実験** |
| **RAM / ストレージ** | **12GB LPDDR5X** / **UFS 4.1**（連続書込 1.5〜3.0+ GB/s級） | **プレ録画タイムマシンバッファ（最大15秒遡り）**＋**0.5秒ルックアヘッド**＋**1.5GB RAWリングバッファ**＋**350〜650 MB/s級 連続RAW動画書込** |
| **ディスプレイ** | **6.83" 1.5K pOLED（12-bit / 687億色 / 120Hz / 3,200 nits / Dolby Vision）** | ・**12-bit / HDR10広色域ネイティブビューファインダー**<br>・インカメラ用 **3200 nits 精密色温度スタジオソフトボックス発光** |

---

## 2. 全体システムアーキテクチャ（7層ゼロコピー＋常駐FGS＋非同期並列演算）

```mermaid
flowchart TD
    L1["Layer 1: Compose 1.11 Adaptive UI + Android 17 App Bubble / PiP (12-bit 120Hz HDR Viewfinder / Scopes / Lab HUD)"]
    L2["Layer 2: BISTA APEX-OVERDRIVE Orchestrator + ADPF Hint Manager (Performance Modes / Thermal Governor / FGS Lifecycle)"]
    FGS["Background Capture Service (Android 17 FGS: camera|microphone / Screen-Off Low-Heat Capture / Pre-Record Ring)"]
    L3["Layer 3: Camera2 NDK Multi-Cam Acquisition (IMX882 + OV20B + OV08F Concurrent / 1000Hz Gyro / OIS / LRA)"]
    L4["Layer 4: Adreno 825 Vulkan 1.3 Compute Engine (HyperGimbal / DirectLog ISP / Front 4K TAA-SR / Scopes / Wiener & MFSR)"]
    L5["Layer 5: Hexagon NPU LiteRT QNN HTP (Data-Consistent HyperZoom / Neural Denoise / 4K120 VFI / Face-Eye Metering)"]
    L6["Layer 6: Cinema & Custom RAW Engine (RawStream .braw / BXR FP32 / DNG 1.7 / OpenEXR / MediaCodec 10-bit CQ & Eclipsa)"]
    L7["Layer 7: Async UFS 4.1 I/O & MediaProcessing Queue (Slab Ring Writer / Offline 8K & 4K120 & BXR Worker / Perfetto)"]

    L1 <--> L2
    L2 <--> FGS
    FGS --> L3
    L3 -- "AHardwareBuffer Zero-Copy (Single / Dual Cam)" --> L4
    L3 -- "1000Hz Gyro + OIS + RS Skew" --> L4
    L3 -- "RAW / 8K / 240fps / Pre-Record Stream" --> L6
    L4 <--> L5
    L4 -- "Zero-Copy Surface" --> L6
    L4 -- "12-bit HDR Swapchain (Active Only)" --> L1
    L6 --> L7
    L7 -- "mediaProcessing FGS Background Compute" --> L4
    L7 -- "Thermal & Throughput Feedback" --> L2
```

---

## 3. 性能100%使い切りで実現する革新機能群（多機能化＆バックグラウンド撮影）

### 3.1 ADPF パフォーマンス・オーバードライブ制御
- **Android Dynamic Performance Framework（NDK `APerformanceHint`）**:
  - キャプチャスレッド、Vulkan提出スレッド、NEON圧縮ワーカースレッド群、NPUディスパッチスレッドを `APerformanceHintSession` へ登録し、毎フレームの実処理時間と目標フレーム予算（例：60fps = 16.6ms、120fps = 8.3ms）を Qualcomm スケジューラへ直接通知。OSの省電力クロックダウンによる不意のフレームドロップを根絶する。
- **3段階パフォーマンス・プロファイル**:
  - `BALANCED`: 常用・長尺録画向けの熱バランス運用。
  - `OVERDRIVE`: CPU全8大コア＋Adreno 825＋Hexagon NPU＋Triple ISP をフル動員（POCO F7 の IceLoop 冷却性能を限界まで使用）。
  - `COOLER_MAX`: 外付けペルチェ冷却クーラー装着前提。サーマルスロットリング予告のみ表示し、機能ダウングレードを一切行わず最大負荷を維持。

### 3.2 バックグラウンド継続撮影・画面オフ省熱録画・裏並列現像（Android 17 正規 FGS アーキテクチャ）

> [!NOTE]
> **Android 17 プラットフォーム仕様とプライバシー設計**:
> Android 17 では `CAMERA` / `RECORD_AUDIO` 権限のバックグラウンド新規起動はOSレベルで禁止されており、カメラ稼働中は必ずシステム標準のプライバシーインジケーター（緑アイコン）および Foreground Service 通知が表示される。BISTAはこのOS仕様を100%尊重し、**「フォアグラウンドで明示的に開始した撮影を、画面オフや他アプリ操作中も途切れさせず、さらに裏でフル性能レンダリングまで並行稼働させる」** プロフェッショナル用途に特化する。

```mermaid
flowchart LR
    START["User Explicit Start in Foreground"] --> FGS_CAM["FGS Type: camera|microphone (Persistent Notification + Controls)"]
    FGS_CAM --> M_OFF["Screen-Off Blackout Mode (AMOLED Off = Massive Thermal & Battery Headroom)"]
    FGS_CAM --> M_APP["Multitask Continuity (Use Maps / Teleprompter / Star Chart While Recording)"]
    FGS_CAM --> M_BUB["Android 17 App Bubble / Interactive PiP (Floating Mini Monitor & Shutter)"]
    FGS_CAM --> M_INT["Background Interval / Astro Stack / Dashcam Loop Capture"]
    M_OFF --> FGS_PROC["FGS Type: mediaProcessing (Parallel Background 8K / 4K120 / BXR Render Queue)"]
    M_APP --> FGS_PROC
    M_BUB --> FGS_PROC
    M_INT --> FGS_PROC
```

1. **画面オフ・省熱ロングラン録画（Blackout Endurance Mode）**:
   - 6.83" 3200 nits AMOLED の発光と120Hzプレビュー描画（Vulkan Swapchain）を完全停止しつつ、`camera|microphone` FGS でセンサー→エンコーダ/UFS 4.1 経路だけを生かす。
   - **効果**: 画面発熱とGPU描画負荷が消えるため、**4K60 DirectLog / 8Kタイムラプス / 天体100枚スタック / 長時間インタビュー録画の熱持続時間が劇的に伸びる**。
2. **マルチタスク継続撮影＆即座コントロール**:
   - 台本（テレプロンプター）・地図・星図アプリ・メモを開きながら裏で4K60録画やインターバル高画質RAW撮影を無停止継続。
   - **操作インターフェース**: 通知アクションボタン（静止画シャッター / 録画一時停止 / 停止 / ブックマーク打刻）、クイック設定タイル、ハードウェア音量キー、または **Android 17 App Bubble / インタラクティブPiP** の超小型フローティングウィンドウから即座に制御可能。
3. **バックグラウンド並列レンダリングキュー（`foregroundServiceType="mediaProcessing"`）**:
   - 重い処理（8K VSR・4K120 VFI・200MP PixelShift `.bxr` 合成・DNG 1.7 / OpenEXR 書き出し）は撮影完了と同時に裏の `mediaProcessing` FGS キューへ投入。ユーザーは次のカットを待ち時間ゼロで撮り続けられる。

### 3.3 100%演算パワーならではの次世代マルチ機能
- **トリプルISP 同時マルチカメラ独立収録（Dual-Cam Sync Capture）**:
  - `CameraManager.getConcurrentCameraIds()` を活用し、**「リアメイン（IMX882）＋インカメラ（OV20B）」** または **「リアメイン（IMX882）＋リア超広角（OV08F）」** を **同一ハードウェアタイムスタンプ（`CLOCK_BOOTTIME`）同期で独立フル解像度トラックとして同時録画・同時RAW静止画撮影**（画質劣化のある合成1画面ではなく、編集可能な2本の独立マスターファイル＋リアルタイムPiPモニター）。両ストリームに並列で HyperGimbal を適用。
- **動画プレ録画「Time-Machine Buffer（最大5〜15秒遡り録画）」**:
  - 12GB LPDDR5X 上に常時ロールオーバーする圧縮HEVC／RAWリングバッファを維持。録画ボタンを押した瞬間、**押す5〜15秒前の映像・音声から途切れなくファイル先頭へ結合保存**（スポーツの決定機・雷・ペット・野鳥の瞬間を100%捕獲）。
- **録画中フル解像度RAW同時シャッター＆デュアルプロキシ収録**:
  - 4K60 DirectLog / `.braw` 録画を止めずに高解像度RAW静止画を同時抜き出し。さらに `.braw` 録画と並行して軽量1080p編集用プロキシMP4をリアルタイム同時生成。
- **120Hz GPU シネマ計測器スイート（Live Scopes）**:
  - Adreno 825 Compute で **RGBパレード / ルマ・ウェーブフォーム / ベクトルスコープ / フォルスカラー（IRE露出ヒートマップ） / フォーカスピーキング / ゼブラ / 3D LUTスプリット比較 / 24-bit音声ピーク＆スペクトラム** を12-bit HDRビューファインダー上へゼロドロップ描画。

---

## 4. インカメラ最大限界突破システム「BISTA Front-APEX」（OmniVision OV20B 20MP）

公式カメラがインカメラに課している「1080p60上限・強制美肌スムージング・白飛びしやすい狭いDR・手ぶれ・暗所塗り絵」のすべてを破壊し、**リアカメラと同等のフルパイプラインをインカメラ（OV20B）へ適用**する。

```mermaid
flowchart LR
    OV["OmniVision OV20B (20MP / 5120x3840 / 1/4 inch / f/2.2)"] --> PROBE["Exp-14 Capability Path"]
    PROBE -- "Path A: 4K / 20MP Native Stream Unlocked" --> F4K_A["Native 4K DirectLog 10-bit / 4K RawStream (.braw)"]
    PROBE -- "Path B: 1080p / 5MP Cap Fallback" --> F4K_B["OV20B RAW -> Adreno 825 Real-Time TAA-SR -> 4K 10-bit HDR"]
    F4K_A --> FGIM["Front HyperGimbal (1000Hz Gyro + RS Warp + 0.5s Look-Ahead + 360 Horizon Lock)"]
    F4K_B --> FGIM
    OV --> FSTILL["Front HyperRAW / MFSR (20MP to 40MP True-RGB) + Radiance32 (18+ Stop Backlight HDR) + .bxr"]
    OLED["3200 nits 12-bit AMOLED Studio Softbox (2700K-6500K Synced Fill Light)"] --> OV
    NPU_F["Hexagon NPU Face/Eye Landmarks Metering (Skin-Tone Lock + Sky Highlight Guard)"] --> OV
```

1. **インカメラ 4K 動画（公式上限 1080p60 を突破）**:
   - OV20B は物理的に **約5120×3840（20MP）** あり、4K（3840×2160）を超える画素を持つ。
   - **Path A（ネイティブ4K/高解像度開放時）**: HALが4Kまたは5MP〜20MPの連続ストリーム／RAWを露出していれば、そのまま **インカメラ 4K 30/60fps 10-bit DirectLog / RawStream（`.braw`）** を実現。
   - **Path B（HALが1080p/5MPに制限している場合）**: インカメラの非加工RAWストリーム（または無加工YUV）から、Adreno 825 Vulkan Compute による **リアルタイム時間軸超解像（TAA-SR）＋10-bit DirectLog 現像** を行い、公式1080pの塗り絵画質を圧倒する高精細 **4K 10-bit HDR インカメラ動画** を出力。
2. **インカメラ HyperGimbal（OIS非搭載を1000Hzジャイロで完全克服）**:
   - インカメラはOISを持たないため通常の手持ちVlogで激しく揺れる。BISTAは **1000Hzジャイロ＋行単位ローリングシャッター除去＋0.5秒ルックアヘッド非因果軌道平滑化＋360°水平ロック** をインカメラにもフル適用し、歩き自撮りでも物理ジンバル級の滑らかさを実現。
3. **インカメラ HyperRAW / MFSR（40MP True-RGB）/ Radiance32（逆光完全克服）**:
   - 1/4型・0.7µmの小画素センサーは単発撮影のSN比とDRが弱いため、**16〜32フレーム RAW ウィーナーマージ＋MFSR超解像＋マルチ露出 Radiance32（18+ Stop FP32 HDR）** の恩恵がリアカメラ以上に劇的。
   - 強制美肌（肌のテクスチャ潰し）を完全に排除し、逆光の青空・夜景の背景と自然な人物の肌階調を同時に `.bxr` / 32-bit Float DNG / Ultra HDR で記録。
4. **3200 nits 12-bit AMOLED スタジオソフトボックス（Synced Screen-Fill Light）**:
   - POCO F7の超高輝度 **3200 nits / 12-bit pOLED** を単なる白画面フラッシュではなく、**精密な色温度（2700K電球色〜6500K昼光色）・配光形状（リングライト／片側キーライト／全面ソフトボックス）** で発光制御し、RAWバースト露光とマイクロ秒同期させて暗所セルフィーの画質をスタジオ級へ引き上げる。
5. **Hexagon NPU 顔・瞳トラッキング露出＆インカメラ HyperZoom（0.8×〜3.0×）**:
   - オンデバイス NPU で顔・瞳領域をリアルタイム検出し、「肌の適正露出ロック＋背景ハイライト保護」を自動演算。インカメラでも TAA-SR / MFSR による高品位ズームに対応。

---

## 5. リア動画＆静止画・独自RAW・超解像ズーム 限界突破コア設計

### 5.1 常識破壊の手ぶれ補正「BISTA HyperGimbal」（リア＆インカメラ共通）
- **0.5秒・非因果ルックアヘッド軌道最適化**: 画面プレビューは **遅延ゼロ**、録画経路のみ 12GB LPDDR5X 上に **15〜30フレーム（0.25〜0.5秒）の先読みリングバッファ** を挟み、未来の動きを含む最適L1/L2カメラ軌道（Gyroflow級のオフライン最適化）をリアルタイムに解く。パン開始・停止のゴム引き遅延ゼロ。
- **1000Hzジャイロ × `STATISTICS_OIS_SAMPLES` × 行単位RS除去**: Camera2稼働時に800〜1000Hz駆動するMEMSジャイロと、リアのOIS物理シフト量（`STATISTICS_OIS_SAMPLES`）を厳密合成し、32×18メッシュのVulkanシェーダで `SENSOR_ROLLING_SHUTTER_SKEW` を行単位クォータニオンSLERP逆ワープ（こんにゃく現象完全消去＋OIS/EIS干渉ゼロ）。
- **360°ホライゾンロック＆アダプティブ動的クロップ**（静止・歩行時は1.03×のほぼフル画角〜走行時1.35×へ滑らか追従）。
- **静止画モーションフリーズ**: ラッキーフレーム選別＋短露光エッジ×長露光SN比のハイブリッド露光フュージョン＋ジャイロPSFデコンボリューション。

### 5.2 トレードオフ突破型 動画エンジン（4K120 / FHD240 / 8K / RawStream / DirectLog）

| モード | ターゲット仕様 | 技術パイプライン | 明示的なトレードオフ |
| :--- | :--- | :--- | :--- |
| **Tier S: 4K RawStream** | **4K 24 / 30 / 60fps**（リア・イン対応）<br>10/12/14-bit Linear RAW | `Camera2 NDK RAW` → All-Big-Core NEON ロスレス予測圧縮（DPCM-Rice / Zstd-fast）→ **Async Ring Writer → UFS 4.1（`.braw`）**（4K60圧縮後 ≈340〜400 MB/s）。 | 容量（10秒≈3.5〜4GB）、後段現像ステップ。 |
| **Tier A: 4K60 DirectLog** | **4K 24 / 30 / 60fps**<br>10-bit Log / Rec.2020 / HDR | `Camera2 NDK RAW` → Zero-Copy `AHardwareBuffer` → **Adreno 825 Vulkan ISP**（HyperGimbal＋デモザイク＋BISTA-Log / ACEScct＋3D LUT）→ **MediaCodec 10-bit HEVC（100〜300 Mbps / Android 17 CQ）**。 | OEM通常録画よりGPU電力・発熱増（画面オフ録画で大幅緩和可能）。 |
| **Tier B: Native Eclipsa / CQ** | **4K 60fps**（長時間・省電力） | `Camera2` → HWエンコーダ直結。Android 17 **Eclipsa Video（`HLG10_SMPTE_2094_50`）**、**CQモード**、対応時 **VVC（H.266）**。 | 最小発熱・最長連続録画（OEM ISP経由）。 |
| **FHD 240fps（〜480fps）非補間** | **1080p @ 240fps**（480fps検証） | `CameraConstrainedHighSpeedCaptureSession` で非補間ネイティブ240fpsを超高ビットレート10-bit HEVC/CQ または **1080p@240fps 連続RAW（`.braw`、圧縮後 ≈350 MB/s）** 記録。 | 解像度FHD固定、高速シャッターによる暗所ノイズ増。 |
| **4K 120fps（Path A: 垂直ROI）** | **3840×1600（2.39:1）or 4K @ 90〜120fps** | CMOS走査行数削減による高速読み出し検証（`Exp-09`）。HWエンコーダ帯域上限（4K60）は **`.braw` 直書き→裏 `mediaProcessing` 非同期エンコード** で突破。 | 2.39:1垂直クロップ、短尺クリップ、裏書き出し時間。 |
| **4K 120fps（Path B: 90°短シャッター＋物理合成）** | **3840×2160 @ 120fps**（HAL 60fps上限でも確実動作） | **4K 60fps RAW/DirectLog をシャッター角90°（1/240s ブラー極小）＋1000Hzジャイロ同期** 収録 → 裏の `mediaProcessing` キューで **IMUホモグラフィ＋Hexagon NPU / Adreno 825 双方向オプティカルフロー（RIFE/EMA-VFI系）** により物理整合した4K120を生成。 | 裏レンダリング時間、1/240s明所向け特性、バッテリー消費。 |
| **8K 動画（Path A: ネイティブ 8K RAW）** | **7680×4320 @ 24 / 30fps**（50MP連続開放時） | IMX882（8192×6144）から **7680×4320（33.18MP）** を直接読み出し、NEON並列圧縮（≈550〜650 MB/s）→ **12GB RAMクッション＋UFS 4.1 `.braw` 直書き**。MP4化は裏で **2×2タイル（4K×4）HWまたは全8大コア非同期 8K HEVC エンコード**。 | 24/30fps上限、短尺（10秒≈6GB）、高発熱、EISクロップ制約。 |
| **8K 動画（Path B: 時間軸VSR 8K）** | **7680×4320 @ 24 / 30 / 60fps**（50MP非開放でも確実動作） | **4K 60fps RAW（`.braw`）＋1000Hzジャイロ** 収録 → 裏キューで **前後3〜5フレームのサブピクセルRAW融合（Temporal Bayer MFSR）＋GPU/NPU** により実測ディテール復元の8K 10-bit HDR動画を生成。 | 裏レンダリング時間、UFS一時領域。 |
| **8K / 10K Hyper-Timelapse** | **7680×4320 〜 8192×6144** | HyperRAW / 50MP / MFSRフレームを 0.5〜5fps 連写（画面オフFGS対応）、HyperGimbal平滑化＋フリッカー除去で 8K Eclipsa 動画化。 | タイムラプス専用。 |

### 5.3 静止物体ピクセルシフト（BISTA PixelShift-Ultra）
- **3つのサブピクセルシフト誘起モード（`Exp-10` 実機検証）**:
  1. **能動ハプティクス・マイクロディザリング（Active LRA Micro-Dithering）**: 三脚固定下でも POCO F7 内蔵の **X軸LRA** へ最小振幅サブミリ秒パルスを印加し、OIS浮遊レンズに 0.25〜1.5px の微小シフトを誘起 → 振動収束直後に露光。
  2. **OISサーボ微細揺らぎ選別蓄積**: OIS ON 時の微小サーボドリフトを `STATISTICS_OIS_SAMPLES` で監視し、32〜64フレームから位相多様性の高いフレームを自動抽出。
  3. **ライブ位相レーダー付きマイクロ手持ちガイド**: 2×2 / 4×4 位相充填率（0%→100%）をリアルタイム表示し、全R/G/B座標が埋まった瞬間に自動完了。
- **合成出力**: **4-Shot+ 非デモザイク True-RGB**（色モアレ・偽色ゼロ）および **16〜64 Shot 異方性カーネル回帰＋反復バックプロジェクション（IBP）による 50MP / 100MP / 200MP True-RGB 超高解像度画像**（インカメラでも 20MP→40MP True-RGB 対応）。

### 5.4 限界突破HDR＆色彩階調（BISTA Radiance32）＆ 独自超情報量RAW（`.bxr`）
- **18〜22+ Stop 物理放射輝度再構成**: 5〜9段マルチ露出スイープ（`-6 EV 〜 +4 EV`、各段複数枚RAWスタック）をショットノイズ分散逆数重み $w_i = 1/\sigma_i^2$ で統合し、**Linear ACES2065-1 / ACEScg / Rec.2020 32-bit Float（FP32）** 放射輝度マップを構築。
- **独自フォーマット `.bxr`（BISTA eXtended RAW v1 / 64-bit Offset）**:
  - 既存単発DNG（10〜12 bit/px Bayer 1色のみ）に対し、**True-RGB 3色 × FP32（96-bit/px）または FP16（48-bit/px）、解像度 50〜200MP、DR 18〜22+ stops** を格納。
  - **マルチプレーン構成**: `Plane 0`（FP32/FP16 リニアTrue-RGB放射輝度・Zstdロスレス）、`Plane 1`（画素単位ノイズ分散マップ $\sigma^2(x,y)$）、`Plane 2`（動体信頼度・深度/視差・セマンティックマスク）、`Plane 3`（任意：無加工原本アンカーRAW）、`Plane 4`（CBOR科学メタデータ・校正行列・1000Hz IMU/OIS時系列）。
  - **プロツール完全互換ブリッジ**: アプリ内ワンタップで **Adobe DNG 1.7（32-bit Float LinearRaw: `Photometric=34892`, `SampleFormat=3`）** および **OpenEXR（`.exr` FP32/FP16 ACEScg）** へ無劣化書き出し → Lightroom / Camera Raw / DaVinci Resolve / Nuke / Blender に直結。

### 5.5 SONY全画素超解像ズームを超える「BISTA HyperZoom」
- **1.0×〜2.0×**: 50MPインセンサークロップ / ROI-MFSR（完全物理ロスレス）。
- **2.0×〜5.0×**: 高速16〜24フレームRAW ROIバースト → サブピクセルBayer MFSRによる純物理ディテール復元。
- **5.0×〜15×+**: MFSR中間出力 → **Hexagon NPU（LiteRT QNN HTP）超解像** → **Data-Consistency Projection**（生成結果を光学ダウンサンプリングして実測RAWバーストへ逆投影補正 $I_{\text{final}} = I_{\text{SR}} - \lambda D^T(D I_{\text{SR}} - Y_{\text{obs}})$ することで、AIの幻覚・文字化けを物理的に阻止）。
- **動画リアルタイム HyperZoom（2.0×〜4.0× / リア＆インカメラ）**: Adreno 825 Vulkan Compute で 1000Hzジャイロ＋オプティカルフロー駆動の **時間軸超解像（TAA-SR）** をリアルタイム実行。

---

## 6. 実機検証・実験プロトコル（全14項目: `Exp-01`〜`Exp-14`）

| 実験ID | カテゴリ | 実測・検証項目（POCO F7 / HyperOS 4 / Android 17） | 確定させる設計パラメータ |
| :--- | :--- | :--- | :--- |
| **Exp-01** | 無音検証 | Camera2 NDK 静止画・動画・HFR・インカメラ・Camera Extensions 各経路の実機発音確認 | 完全無音パスの確定、発音するベンダー拡張の隔離 |
| **Exp-02** | 隠しレンズ＆50MP | 物理ID `0..31` 探索、IMX882 50MP `MAXIMUM_RESOLUTION` のRAW/JPEG開放＆連続FPS確認 | ネイティブ50MP/8Kパスの採否、超広角・フロント統合 |
| **Exp-03** | RAW形式＆RS | `ImageFormat.RAW14` / `RAW12` / `RAW10` / `RAW_SENSOR` 対応、最大FPS、`SENSOR_ROLLING_SHUTTER_SKEW` | Vulkan アンパックシェーダと行単位RS補正係数 |
| **Exp-04** | ゼロコピー | `AImageReader` → `AHardwareBuffer` → `VK_ANDROID_external_memory_android_hardware_buffer` 帯域・遅延 | ゼロコピー直結 vs ステージングVkBufferフォールバック |
| **Exp-05** | UFS 4.1帯域 | 4K30/60・8K24・1080p240 連続RAW書込ストレステスト（60秒〜5分）：実効MB/s・NEON圧縮率・発熱 | `.braw` 圧縮方式（DPCM-Rice / Zstd）とRAMスラブ容量 |
| **Exp-06** | HWコーデック | `MediaCodecList` 上限（4K60/120・8K・10-bit HEVC最大ビットレート）、Android 17 **CQ**・**Eclipsa**・**VVC** | Tier A/B エンコード上限、8K分割タイル要否 |
| **Exp-07** | Adreno 825＆ADPF | ADPF `OVERDRIVE` 時の DirectLog 4K60＋HyperGimbal＋Scopes 1フレーム処理時間（目標 < 10ms）と熱曲線 | FP16/Subgroup最適化レベルと熱ガバナー閾値 |
| **Exp-08** | Hexagon NPU | `FEATURE_NEURAL_PROCESSING_UNIT` + LiteRT QNN HTP 実測（超解像・デノイズ・VFI・顔検出の速度と電力） | NPU専任タスク vs GPU Vulkan 担当タスク分担 |
| **Exp-09** | 高FPS＆8K ROI | `ConstrainedHighSpeed` FHD 240/480fps、2.39:1垂直クロップ（3840×1600）90〜120fps可否、50MP連続最大FPS | 4K120（Path A vs B）・FHD240・8K（Path A vs B）確定 |
| **Exp-10** | PixelShift誘起 | 三脚固定下での①X軸LRA最小パルス振幅ごとのシフト量（px）と減衰時間（ms）、②OISドリフト位相分布 | PixelShift-Ultra の能動LRA波形と露光タイミング |
| **Exp-11** | HyperGimbal同期 | 800〜1000Hzジャイロ＋`STATISTICS_OIS_SAMPLES`＋映像フロー時刻較正精度（目標 < 0.2ms）と0.5秒先読み安定性 | HyperGimbal 較正定数とメッシュ分割密度 |
| **Exp-12** | Radiance32＆`.bxr` | 7段ブラケットFP32 HDRの実測DR（stops）・$\Delta E$色誤差・`.bxr`→DNG 1.7 / OpenEXR のプロソフト互換確認 | ブラケット曲線、カラー校正行列、`.bxr` v1凍結 |
| **Exp-13** | **同時デュアルカム＆FGS画面オフ** | `getConcurrentCameraIds()`（リア+イン / リア+超広角）の最大同時解像度・FPS・RAW可否、**画面オフFGS録画の連続持続時間＆温度低下効果**、**Pre-Record 15秒リングのRAM占有＆安定性** | デュアルカム同時仕様、画面オフ省熱プロファイル、Pre-Record既定秒数 |
| **Exp-14** | **インカメラ OV20B 極限診断** | OV20B の全開放解像度（4K / 5MP / 20MP）・RAW対応・最大FPS・ローリングシャッター時間・4K TAA-SR品質・**3200 nits AMOLEDソフトボックス同期精度** | Front-APEX の 4K動画（Path A vs B）および MFSR 40MP 仕様 |

---

## 7. リポジトリ構成＆動画最優先（Video-First）実装ロードマップ

### モジュール構成（`sc8z35a-collab/A-III` / Android 17 API 37 専用）
```text
A-III/
├── app/                      # Compose 1.11 Adaptive UI（12-bit HDR Viewfinder, App Bubble/PiP, Pro Dials, Lab UI）
├── core-fgs-runtime/         # Android 17 FGS (camera|microphone, mediaProcessing), Screen-Off Engine, ADPF Overdrive
├── core-camera-ndk/          # C++20: Camera2 NDK, Single/Concurrent Dual-Cam, Pre-Record Ring, 1000Hz IMU, OIS, LRA
├── core-vulkan-isp/          # C++20 + SPIR-V: DirectLog ISP, HyperGimbal, TAA-SR (Rear & Front), Scopes, Wiener, MFSR, Radiance32
├── core-video-cinema/        # RawStream (.braw), MediaCodec 10-bit CQ/Eclipsa, 8K Tiled/Async Encoder, Dual-Track Proxy, 24-bit PCM
├── core-raw-bxr/             # BISTA .bxr Container, Adobe DNG 1.7 FP32 Exporter, OpenEXR Exporter, Ultra HDR Gainmap
├── core-npu-qnn/             # LiteRT + Qualcomm QNN HTP (Data-Consistent HyperZoom, Neural Denoise, 4K120 VFI, Front Eye Metering)
├── core-lab-telemetry/       # HAL Dumper, Exp-01..14 Automated Test Harness, Perfetto ATrace, GPU Timestamps
└── docs/                     # 設計書・`.bxr`/`.braw`バイナリ仕様書・実機実験レポート
```

### 実装フェーズ（動画最優先・全機能統合）

| Phase | 名称 | マイルストーン（すべて POCO F7 実機で検証） |
| :--- | :--- | :--- |
| **Phase 0** | **APEX Hardware Lab APK** | Android 17（`minSdk=37`）プロジェクト基盤＋ **Exp-01〜Exp-14 を実機ワンタップ計測できる診断・実験APK** をビルド。リア（IMX882 / OV08F）・イン（OV20B）・同時デュアルカム・FGS画面オフ・ADPF・UFS 4.1・無音挙動のすべてを実測確定。 |
| **Phase 1** | **Zero-Copy Video Core, HyperGimbal & Background Capture** | ゼロコピー `Camera2 NDK` → `Vulkan 1.3` 12-bit 120Hz RAWビューファインダー＋Live Scopes、完全無音 **リア4K60 & イン4K DirectLog 10-bit HEVC（CQ / Eclipsa / 3D LUT）**、**BISTA HyperGimbal**（1000Hzジャイロ＋OIS＋RS除去＋0.5秒ルックアヘッド＋360°水平ロック）、**正規FGS画面オフ省熱録画・マルチタスク継続・App Bubble・Pre-Record 15秒タイムマシン**、動画 **HyperZoom（TAA-SR）**、ADPF `OVERDRIVE` 制御。 |
| **Phase 2** | **Extreme Cinema & Multi-Cam Video** | **Tier S 4K 30/60fps 無劣化RAW動画（`.braw` → UFS 4.1）**、**トリプルISP同時デュアルカメラ独立収録（リア＋イン / リア＋超広角）**、**FHD 240fps 非補間録画**、**4K 120fps**（ROI実読み出し / 90°短シャッター＋NPU/Vulkan物理フレーム合成）、**8K 動画**（50MP RAW直書き / 4K60 RAW時間軸VSR→8K）、同時プロキシ＆録画中RAW静止画、24-bit PCM音声。 |
| **Phase 3** | **PixelShift-Ultra / Radiance32 / `.bxr` / Front-APEX Stills / HyperZoom** | ZSL RAWリングバッファ、**静止物体ピクセルシフト（LRAディザリング / 位相レーダー 50〜200MP True-RGB）**、**インカメラ HyperRAW / MFSR 40MP＋3200 nits AMOLEDソフトボックス**、**18〜22+ Stop FP32 HDR（Radiance32）**、**独自超情報量RAW（`.bxr`）＋DNG 1.7 FP32 / OpenEXR 無劣化書き出し**、**データ整合性制約付き静止画 HyperZoom**。 |
| **Phase 4** | **Hexagon NPU 完全統合＆Pro Studio 完成** | LiteRT QNN HTP のAOTモデル最適化（超暗所デノイズ・超解像・4K120 VFI・顔瞳露出）、アプリ内 `.braw`/`.bxr` 高速現像＆書き出しスタジオ、裏 `mediaProcessing` キュー最適化、PQC v3.2署名リリースビルド。 |
