package com.bista.lab

enum class ExperimentCategory(val label: String) {
    SILENT("無音検証"),
    SENSOR_HAL("センサー/HAL"),
    VIDEO("動画限界突破"),
    COMPUTE("GPU/NPU/UFS"),
    STILL_RAW("静止画/BXR"),
    FRONT_FGS("インカメラ/FGS")
}

enum class ExperimentStatus {
    PENDING,
    RUNNING,
    PASS,
    LIMITED,
    FAIL
}

enum class PerformanceProfile(val label: String) {
    BALANCED("BALANCED"),
    OVERDRIVE("OVERDRIVE 100%"),
    COOLER_MAX("COOLER MAX")
}

enum class SilentAuditMark(val label: String) {
    UNVERIFIED("未確認"),
    CONFIRMED_SILENT("完全無音を確認"),
    SOUND_HEARD("シャッター音あり")
}

enum class ExperimentId(
    val code: String,
    val title: String,
    val subtitle: String,
    val category: ExperimentCategory
) {
    EXP_01(
        "Exp-01",
        "完全無音シャッター検証",
        "Camera2 NDK 静止画/動画・インカメラ・Extensions 発音切り分け",
        ExperimentCategory.SILENT
    ),
    EXP_02(
        "Exp-02",
        "隠しレンズ＆50MP開放診断",
        "物理ID 0..31探索・IMX882 50MP MAXIMUM_RESOLUTION 開放確認",
        ExperimentCategory.SENSOR_HAL
    ),
    EXP_03(
        "Exp-03",
        "RAW14/10形式＆RS歪み実測",
        "Android 17 RAW14 / RAW10 / RAW16 実測FPS＆ローリングシャッター時間",
        ExperimentCategory.SENSOR_HAL
    ),
    EXP_04(
        "Exp-04",
        "AHardwareBuffer→Vulkan ゼロコピー",
        "VK_ANDROID_external_memory_android_hardware_buffer 実インポート検証",
        ExperimentCategory.COMPUTE
    ),
    EXP_05(
        "Exp-05",
        "UFS 4.1帯域＆NEON RAW圧縮",
        "ARM64 NEON並列DPCM圧縮＋UFS 4.1 512MB連続書込ストレステスト",
        ExperimentCategory.COMPUTE
    ),
    EXP_06(
        "Exp-06",
        "HWコーデック＆Android 17 Eclipsa/CQ",
        "HEVC Main10 / VVC(H.266) / CQモード / HLG10_SMPTE_2094_50 診断",
        ExperimentCategory.VIDEO
    ),
    EXP_07(
        "Exp-07",
        "Adreno 825 4K ISP演算＆ADPF",
        "Vulkan 1.3 4K DirectLog+RSワープ SPIR-V実計測＆ADPF 8大コア",
        ExperimentCategory.COMPUTE
    ),
    EXP_08(
        "Exp-08",
        "Hexagon NPU（LiteRT QNN HTP）",
        "Android 17 android.hardware.npu ＆ QNN HTP/FastRPC 稼働準備診断",
        ExperimentCategory.COMPUTE
    ),
    EXP_09(
        "Exp-09",
        "FHD 240fps / 4K 120fps / 8K ROI",
        "ConstrainedHighSpeed 240/480fps・2.39:1 ROI・8K連続読み出し上限",
        ExperimentCategory.VIDEO
    ),
    EXP_10(
        "Exp-10",
        "PixelShift LRA微振動＆OISシフト",
        "X軸LRA極微パルス（振幅0.05..0.25）誘起シフト量＆収束時間計測",
        ExperimentCategory.STILL_RAW
    ),
    EXP_11(
        "Exp-11",
        "HyperGimbal 1000Hzジャイロ同期",
        "単体 vs Camera2稼働時のジャイロHz昇圧・OISサンプル・時刻同期",
        ExperimentCategory.VIDEO
    ),
    EXP_12(
        "Exp-12",
        "Radiance32 HDR＆独自RAW(.bxr/DNG1.7)",
        "露出レンジDR理論上限・カラー行列・.bxr/FP32 DNG バイナリ生成検証",
        ExperimentCategory.STILL_RAW
    ),
    EXP_13(
        "Exp-13",
        "同時デュアルカム＆画面オフFGS",
        "Triple ISP Concurrent IDs・12GB RAM Pre-Record余裕・FGS画面オフ統計",
        ExperimentCategory.FRONT_FGS
    ),
    EXP_14(
        "Exp-14",
        "インカメラ OV20B 極限＆3200nitライト",
        "OV20B 4K/20MP/RAW実測・フロントライブストリーム・AMOLED HDR輝度",
        ExperimentCategory.FRONT_FGS
    )
}

data class ExperimentResult(
    val id: ExperimentId,
    val status: ExperimentStatus = ExperimentStatus.PENDING,
    val headline: String = "未実行",
    val durationMs: Long = 0L,
    val rawJson: String = "{}",
    val timestampIso: String = ""
)
