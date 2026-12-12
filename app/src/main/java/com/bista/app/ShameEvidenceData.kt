package com.bista.app

enum class ShameCategory(val label: String, val shortLabel: String) {
    HIGH_RES("高解像・超解像", "超解像 (8)"),
    COLOR_DEPTH("階調・色・EGL・RAW", "階調/色/EGL (7)"),
    GIMBAL_OPTICS("手ぶれ・光学・座標", "手ぶれ/光学 (7)"),
    VULKAN_REC("Vulkan・録画・同期", "Vulkan/録画 (9)"),
    BENCH_FRAUD("虚偽ベンチ・甘PASS", "ベンチ詐欺 (9)"),
    ARCH_SHAME("設計破綻・テスト0・恥史", "設計破綻/恥史 (6)")
}

enum class ShameSeverity(val stamp: String) {
    TOTAL_FACADE("完全張りぼて"),
    ZERO_LINES("実装 0 行"),
    BIT_FRAUD("6.9/8-bit 偽装"),
    COLOR_BUG("色破壊バグ"),
    MATH_BROKEN("数学破綻"),
    SPEC_VIOLATION("仕様違反/ストール"),
    SELF_SABOTAGE("自爆バグ"),
    UI_FORGERY("UI 偽装"),
    FAKE_BENCH("インチキ計測"),
    RIGGED_PASS("判定水増し"),
    SYNC_BROKEN("同期破綻/OOM"),
    FALSE_CLAIM("虚偽公称"),
    HISTORY_SHAME("泥縄修正の恥")
}

data class ShameExhibit(
    val number: Int,
    val category: ShameCategory,
    val severity: ShameSeverity,
    val title: String,
    val advertisedClaim: String,
    val actualReality: String,
    val mechanismOfFailure: String,
    val realDeviceImpact: String,
    val sourceRef: String,
    val codeEvidence: String
)

data class ResolutionBarData(
    val label: String,
    val subLabel: String,
    val actualPxLabel: String,
    val ratioTo4k: Float,
    val isZeroImpl: Boolean = false
)

data class ShameQuoteCardData(
    val sourceDoc: String,
    val grandioseQuote: String,
    val stampVerdict: String,
    val brutalTruth: String
)

data class InfamyGradeRow(
    val systemName: String,
    val grade: String,
    val verdict: String
)

data class CommitShameEntry(
    val commitHash: String,
    val prTag: String,
    val dateLabel: String,
    val diffStat: String,
    val grandioseTitle: String,
    val shameVerdict: String,
    val detailedFailure: String
)

object ShameMonumentData {

    const val TOTAL_EXHIBITS = 46

    const val MONUMENT_TITLE_TOP = "GEMINI 4 NEON"
    const val MONUMENT_TITLE_MAIN = "最大の恥"
    const val MONUMENT_SUBTITLE = "BISTA \"APEX-OVERDRIVE\" — 全46件の張りぼて・数学破綻・虚偽計測・テスト0本・泥縄史を極限刻印"
    const val LOCKDOWN_BANNER = "PERMANENT HALL OF INFAMY • 46/46 EXHIBITS PROVEN • ZERO CAMERA ACCESS"
    const val INDICTMENT_PROCLAMATION =
        "「ハードウェア100%飽和」「Zero-Bug Hardened（80件修正）」「TAA-SR超解像」「200MP True-RGB」「10-bit/12-bit」「EGL 10-bit」「ゼロコピー」「R8最適化済」と豪語しながら、" +
        "実態はバイリニア拡大・同一UV残像・BISTA-Log実質6.94-bit(123階調)崩壊・ゼブラ永久0%・HLG10二重色域破壊・16:9クロップ計算ミス・FPS依存8倍崩壊・Vulkan FOREIGN所有権違反・音声PCM無言欠落＆0..2μs圧縮・バイブ搭載だけでPASS・自動テスト0本・R8全除外・モジュール3個丸ごと虚無だった歴史的張りぼての永久記念碑。"

    val refusalTaunts: List<String> = listOf(
        "封印拒否: この偽カメラにシャッターを切る資格はない（全46件有罪確定）",
        "起動却下: 2×/4× SRの中身はバイリニア拡大＋5タップ引き算1行です",
        "録画禁止: 10-bit Logと偽って6.94-bit (123階調)・ゼブラ永久0%を吐く罪により永久停止",
        "DNG拒否: 50〜200MP PixelShift はコード0行の幻影です（バイブ搭載だけでPASS）",
        "LAB閉鎖: 64×64オールゼロ配列と110B空ヘッダで VALID 宣言した罪により閉鎖",
        "省熱拒否: 画面オフ中も4K描画と51万回atomicAddを回し続ける詐欺FGSは封印済",
        "水平拒否: 16:9回転クロップ計算ミスで35°〜90°の四隅が引き伸ばし縞になる欠陥品",
        "同期拒否: 音声PCM無言切り捨て＋プリ録画音声0..2μs潰れ＋320MB上限突破OOM構造を封印",
        "EGL拒否: 8-bitテクスチャを10-bit EGL箱に詰めるだけの偽EGL 10-bitは封印済",
        "最適化拒否: proguard-rules.pro 1行目で com.bista.** 全除外の偽R8最適化アプリ",
        "品質拒否: 自動テスト0本・Lint未実行CI・debug鍵署名のまま「Zero-Bug」を名乗った重罪",
        "GEMINI 4 NEON 最大の恥 — 本アプリは永久に46件の恥辱記念碑としてのみ存在する"
    )

    val infamyGrades: List<InfamyGradeRow> = listOf(
        InfamyGradeRow("2× / 4× SR 超解像ズーム", "F-", "バイリニア拡大＋1行Laplacian＋同一UV残像＋空間不一致クランプ"),
        InfamyGradeRow("FRONT 4K (OV20B TAA-SR)", "F-", "60fps条件で30fps最大解像度を自ら弾く自爆＋4K非対応でもLab PASS"),
        InfamyGradeRow("50〜200MP / 8K VSR / NPU", "Z", "モジュール3個ごと存在せず（完全虚無 0行）＋FGSはNEON空回し"),
        InfamyGradeRow("10-bit BISTA-Log / ゼブラ", "F-", "rgba8切断＋ACEScct曲線のせいで実質6.94-bit(123階調)・ゼブラ永久0%"),
        InfamyGradeRow("HLG10 BT.2020 / 12-bit VF", "F-", "HLG10にRec.2020行列を二重適用し色域破壊＋VFは8-bit sRGB 30/60Hz"),
        InfamyGradeRow("EGL 10-bit / 3点自己テスト", "F-", "ctx10_の入力も8-bit固定＋単色ベタ塗り16×16 FBO誤差±24(約10%)素通し"),
        InfamyGradeRow("HyperGimbal 360°水平維持", "F-", "16:9クロップ不足(1.72<2.04)＋dt非依存8倍崩壊＋UI水平儀0f偽装＋前面逆転"),
        InfamyGradeRow("Vulkan AHB / RAW16 ゼロコピー", "F", "FOREIGN所有権解放漏れ＋14枚毎vkDeviceWaitIdle＋毎フレーム25MB memcpy"),
        InfamyGradeRow("画面オフ録画 / HFR240 / 音同期", "F-", "画面オフ4K描画浪費＋毎フレームglFinish＋PCM欠落/0..2μs潰れ＋OOM突破"),
        InfamyGradeRow("Lab 自己検証 (Exp-01〜14)", "F-", "ゼロバッファ・0.43秒RAM計測・空ループ・バイブ搭載PASS・8K無PASS"),
        InfamyGradeRow("ADPF 3段階 / NEON / UFS", "F", "ADPF待機親スレッド誤登録＋160スレッド生成＋同一16MB反復書込"),
        InfamyGradeRow("CI / テスト / R8 / Zero-Bug", "Z", "自動テスト0本・proguard全除外・debug鍵署名で「80件修正 Zero-Bug」宣言")
    )

    val quoteOfShameWall: List<ShameQuoteCardData> = listOf(
        ShameQuoteCardData(
            sourceDoc = "README.md:L11 / ARCHITECTURE.md:L201",
            grandioseQuote = "「1000Hzジャイロ＋オプティカルフロー駆動のリアルタイム時間軸超解像（TAA-SR）」",
            stampVerdict = "大嘘・残像",
            brutalTruth = "オプティカルフロー0行・再投影0行・ジッター0行。実態は texture(uHistoryTex, outUv) の同一座標8-bit残像混色＋入力/出力色空間不一致クランプ。"
        ),
        ShameQuoteCardData(
            sourceDoc = "ARCHITECTURE.md:L188-L195",
            grandioseQuote = "「異方性カーネル回帰＋IBPで200MP True-RGB・.bxr FP32・DNG 1.7 無劣化書き出し」",
            stampVerdict = "実装 0 行",
            brutalTruth = "core-raw-bxr / core-vulkan-isp / core-npu-qnn モジュールごと存在せず。Exp-10はバイブ搭載だけでPASS、Exp-12は64×64オールゼロ配列と110B空ヘッダでVALID宣言。"
        ),
        ShameQuoteCardData(
            sourceDoc = "README.md:L12, L14 / ARCHITECTURE.md:L174",
            grandioseQuote = "「12-bit HDR 120Hz ビューファインダー ＆ 160Mbps 10-bit BISTA-Log / HLG10」",
            stampVerdict = "実質6.94-bit",
            brutalTruth = "全経路 rgba8 (8-bit) 切断の上、BISTA-Log は [0,1] を 19..141 (123階調＝6.94-bit) にしか使わずゼブラ永久0%。HLG10 も Rec.2020 行列を二重適用して色破壊。"
        ),
        ShameQuoteCardData(
            sourceDoc = "bista_egl_presenter.cpp:L187 / commit 08e64cf",
            grandioseQuote = "「EGL 10-bit matched context + 厳密3点GPUリードバック自己検証で破損ゼロ」",
            stampVerdict = "8-bit空箱",
            brutalTruth = "ctx10_へ渡すテクスチャ自体が8-bit (R8G8B8A8/GL_RGBA8) のため10-bit精度ゼロ。自己テストもctx10_を1回も検証せず、単色ベタ塗り16×16 FBOで誤差±24(約10%)を素通し。"
        ),
        ShameQuoteCardData(
            sourceDoc = "bista_hypergimbal.cpp:L535 / README.md:L13",
            grandioseQuote = "「速度適応平滑化＋0.5s先読み＋360°水平維持（corners never expose black borders）」",
            stampVerdict = "数学破綻",
            brutalTruth = "16:9回転の必要クロップ最大2.04倍に対し係数1.50・上限1.72で不足し35°〜90°で四隅が縞破壊。全フィルタdt非依存で240fps時に8倍崩壊、UI水平儀は0f偽装＆前面逆転。"
        ),
        ShameQuoteCardData(
            sourceDoc = "bista_isp_yuv.comp:L2 / git commit 08e64cf (#5)",
            grandioseQuote = "「Phase 1 Zero-Bug Hardening (v0.3.0) — 80 critical fixes across Vulkan, EGL 10-bit, HEVC, HyperGimbal, Camera2, FGS & UI」",
            stampVerdict = "46件残存",
            brutalTruth = "自動テスト0本・Lint未実行CIのまま「Zero-Bug」を自称。Phase 1完成宣言直後に起動即クラッシュ→3,461行緊急改修を経ても全46件の張りぼて・数学破綻・同期破綻が残存。"
        ),
        ShameQuoteCardData(
            sourceDoc = "ARCHITECTURE.md:L22-L23, L27",
            grandioseQuote = "「4K ISP 0.579ms(1726fps) / UFS 2643MB/s / NEON 333fps / 画面オフFGS 408f Thermal Lv.0」",
            stampVerdict = "自作自演計測",
            brutalTruth = "未初期化ゼロバッファ・O_DIRECT無し同一16MB反復RAM書込・L3キャッシュ20周＋ADPF待機親スレッド誤登録・img.close()即捨て空ループの虚構数値。"
        ),
        ShameQuoteCardData(
            sourceDoc = "BistaMediaProcessingService.kt:L26-L27",
            grandioseQuote = "「8K VSR / 4K120 VFI / 200MP .bxr rendering without blocking capture」",
            stampVerdict = "空箱ベンチ",
            brutalTruth = "中身は人工グラデーションへ runNeonRawCompressionBenchmark(3840, 2160, 8) を1回回して stopSelf() するだけ。動画も静止画も1バイトも処理しない。"
        ),
        ShameQuoteCardData(
            sourceDoc = "BistaCinemaRecorder.kt:L33-L35",
            grandioseQuote = "「Zero-Bug Hardened 15s Pre-Record Time-Machine & CLOCK_BOOTTIME exact lip-sync」",
            stampVerdict = "音ズレ＋OOM",
            brutalTruth = "オープンループ48kHz積算＋PCM無言欠落＋プリ録画先頭音声0..2μs潰れ＋DURATION 15秒欠落＋IDR遅延時の320MB上限突破OOM＋起動キュー90超で先頭IDR自爆廃棄。"
        ),
        ShameQuoteCardData(
            sourceDoc = "README.md:L25 / app/build.gradle.kts:L33",
            grandioseQuote = "「isMinifyEnabled = true / R8最適化済 リリースAPK（Android 17 16KBページ整合）」",
            stampVerdict = "R8全無効",
            brutalTruth = "app/proguard-rules.pro の1行目に `-keep class com.bista.** { *; }` と書いて全アプリコードのR8最適化・難読化・デッドコード除去を丸ごと無効化。署名もdebug鍵。"
        )
    )

    val commitShameTimeline: List<CommitShameEntry> = listOf(
        CommitShameEntry(
            commitHash = "cfe6449",
            prTag = "PR #1 • Phase 0",
            dateLabel = "第1幕：壮大な虚構ベンチ工場と甘々PASS判定機の建設",
            diffStat = "45 files, +5,616 lines",
            grandioseTitle = "「Phase 0: BISTA APEX Hardware Lab APK (Android 17 / Vulkan 1.3)」",
            shameVerdict = "インチキ検証基盤",
            detailedFailure = "未初期化ゼロバッファの2×2おもちゃISP(0.579ms)、O_DIRECT無し同一16MB反復RAMキャッシュ書込(2643MB/s)、ADPF待機親スレッド誤登録＆160スレッド生成の偽NEON圧縮(333fps)、64×64オールゼロ配列＆110B空ヘッダの偽.bxr/DNG1.7、img.close()即捨てFGS、そしてバイブ搭載PASS・8K無PASS・466Hz PASSの甘々判定機を実装し「実機完全実証」の土台を偽造。"
        ),
        CommitShameEntry(
            commitHash = "ad46458",
            prTag = "PR #3 • Phase 1",
            dateLabel = "第2幕：全高解像張りぼてカメラ8,144行の投下と実機即死",
            diffStat = "32 files, +8,144 / -95 lines",
            grandioseTitle = "「Phase 1: BISTA Video-First Native Cinema Engine (4K60, 466Hz HyperGimbal, 160Mbps HEVC)」",
            shameVerdict = "実機起動即クラッシュ",
            detailedFailure = "2×/4× SR・Front 4K TAA-SR・10-bit Log・12-bit VF・360° Horizon Lock を華々しく謳って8,144行を一挙投下（テスト0本）。実体はバイリニア拡大＋同一UV残像＋全経路rgba8。しかも実機POCO F7ではCamera2二重オープン競合とAHBコピー不整合により「アプリ起動直後に即クラッシュしてカメラ1枚すら映らない」大惨事。Exp-10のNaNだけこっそり修正してバイブ搭載PASS化。"
        ),
        CommitShameEntry(
            commitHash = "328ba59",
            prTag = "PR #4 • Hotfix",
            dateLabel = "第3幕：即死パニック修正・R8全面放棄・偽クラッシュ画面の爆誕",
            diffStat = "12 files, +612 / -240 lines",
            grandioseTitle = "「fix(phase1): resolve launch crash & add crash/native-stage guard」",
            shameVerdict = "泥縄パッチ＋誤爆",
            detailedFailure = "起動即死を慌てて塞ぐため BistaCrashGuard と GPUスレッド上の同期 fsync() パンくず記録を追加。結果、2フレーム未満で通常終了しただけで次回起動時に真っ赤な偽クラッシュ画面が誤爆する設計ミスを生む。さらに JNI 削減を恐れて proguard-rules.pro に `-keep class com.bista.** { *; }` を書いて R8 最適化を全面放棄。"
        ),
        CommitShameEntry(
            commitHash = "08e64cf",
            prTag = "PR #5 • v0.3.0",
            dateLabel = "第4幕：3,461行の緊急大手術と「Zero-Bug Hardened」大法螺",
            diffStat = "23 files, +3,461 / -1,460 lines",
            grandioseTitle = "「Phase 1 Zero-Bug Hardening (v0.3.0) — 80 critical fixes」",
            shameVerdict = "恥の上塗り・46件残存",
            detailedFailure = "自動テスト0本のままコードの3分の1を書き直す泥縄大手術を敢行して「Zero-Bug Hardened（80件修正）」と誇大命名。しかし全高解像張りぼては1ミリも直らず、BISTA-Logは実質6.94-bit(123階調)＆ゼブラ永久0%、HLG10はRec.2020二重掛けで色破壊、EGL 10-bitは8-bit入力の空箱、360°ロックは16:9クロップ不足で四隅縞破壊、UI水平儀は0f偽装＆前面逆転、Vulkan FOREIGN所有権違反、PCM無言欠落＆0..2μs潰れ、320MB OOM突破まで全て放置して出荷。"
        ),
        CommitShameEntry(
            commitHash = "LOCKED",
            prTag = "FINAL SEAL",
            dateLabel = "終幕：GEMINI 4 NEON 最大の恥 — 46件永久刻印＆機能剥奪",
            diffStat = "46/46 Exhibits Engraved",
            grandioseTitle = "「0.0.0-HALL-OF-SHAME-LOCKED — 永久使用不可・120Hz恥辱記念碑」",
            shameVerdict = "永久封印確定",
            detailedFailure = "全14,269行・CI・Gradle・CMake・全シェーダ・全C++/Kotlin・実測JSONを徹底解剖し、計46件の張りぼて・数学破綻・仕様違反・自作自演計測・設計破綻を完全立証。OSレベルでCAMERA/MIC/FGS権限を全剥奪し、本編カメラより遥かに高度な本物の120Hz 3Dレイマーチング鏡面大聖堂GPUシェーダで恥を永久刻印。"
        )
    )

    val resolutionComparison: List<ResolutionBarData> = listOf(
        ResolutionBarData(
            label = "公称 4K 基準",
            subLabel = "3840×2160 (8.29MP 等倍・10-bit 1024階調)",
            actualPxLabel = "基準 100%",
            ratioTo4k = 1.0f
        ),
        ResolutionBarData(
            label = "1× MAIN (既定HG)",
            subLabel = "初期設定HYPERGIMBALで常時1.08×〜1.72×切抜＋バイリニア拡大",
            actualPxLabel = "実質 2.2K〜3.5K",
            ratioTo4k = 0.68f
        ),
        ResolutionBarData(
            label = "FRONT 4K (OV20B)",
            subLabel = "2592×1944@30fps→60fps時は自ら除外＋16:9/HG切抜で約1507×848",
            actualPxLabel = "実質 ~1.5K〜2.4K",
            ratioTo4k = 0.42f
        ),
        ResolutionBarData(
            label = "2× SR ズーム",
            subLabel = "1920×1080以下をUVクロップ＋バイリニア＋5タップ引き算1行",
            actualPxLabel = "実質 1080p以下",
            ratioTo4k = 0.25f
        ),
        ResolutionBarData(
            label = "4× SR ズーム",
            subLabel = "960×540以下をUVクロップ＋同一UV 8-bit残像ブラー",
            actualPxLabel = "実質 540p以下",
            ratioTo4k = 0.09f
        ),
        ResolutionBarData(
            label = "50/200MP・8K VSR・NPU",
            subLabel = "MFSR / PixelShift / 8K / 4K120 VFI / QNN HTP (モジュール3個消滅)",
            actualPxLabel = "0 px (実装 0 行)",
            ratioTo4k = 0.0f,
            isZeroImpl = true
        )
    )

    val exhibits: List<ShameExhibit> = listOf(
        // =====================================================================
        // CATEGORY 1: HIGH_RES — 高解像・超解像 (8 exhibits: #01 - #08)
        // =====================================================================
        ShameExhibit(
            number = 1,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "2× SR / 4× SR 超解像ズーム＝単純UVクロップ＋バイリニア拡大＋1行ラプラシアン",
            advertisedClaim = "Adreno 825 Vulkan Compute によるエッジ適応CAS＋リアルタイム超解像ズーム（2× SR / 4× SR）",
            actualReality = "UV座標を中心へ 1/effZoom 倍に縮小するただのデジタルクロップに標準バイリニア補間（VK_FILTER_LINEAR）を掛け、固定5タップのラプラシアン鮮鋭化を1行足しただけの完全張りぼて。",
            mechanismOfFailure = "warpUv() が effZoom = zoomFactor * cropScale で入力UV範囲を1/2〜1/4に狭め、uCameraTex を VK_FILTER_LINEAR で2×2線形補間した上で、隣接4テクセル平均との差分 lap = cCenter - 0.25*(cN+cS+cW+cE) に固定係数 sharpAmount (最大0.42) を掛けて加算するだけ。AMD FidelityFX CAS のような局所コントラスト適応重み・リンギング抑制・非線形エッジ方向推定は1行も無い。",
            realDeviceImpact = "2× SRは実質1920×1080以下（HyperGimbal併用時は1777×1000以下）、4× SRは960×540以下の低解像度切り抜きを引き伸ばしているだけ。細部のディテールは1ピクセルも増えず、輪郭に白黒の安っぽいハロー（リンギング）と偽色ノイズだけが強調される。",
            sourceRef = "bista_isp_yuv.comp:L148-L191 / bista_vulkan_engine.cpp:L1405",
            codeEvidence = """
                |float effZoom = max(1.0, pc.zoomFactor) * max(1.0, pc.cropScale);
                |vec3 cCenter = texture(uCameraTex, srcUv).rgb; // 標準バイリニア拡大
                |vec3 lap = cCenter - 0.25 * (cN + cS + cW + cE);
                |vec3 curr = clamp(cCenter + sharpAmount * lap, vec3(0.0), vec3(1.0));
            """.trimMargin()
        ),
        ShameExhibit(
            number = 2,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "TAA-SR 時間軸超解像＝動き補償ゼロ・再投影ゼロの「同一座標8-bit残像」＋色空間不一致クランプ",
            advertisedClaim = "1000Hzジャイロ＋オプティカルフロー駆動のリアルタイム時間軸超解像（TAA-SR）",
            actualReality = "オプティカルフロー0行・動きベクトル0行・前フレームへのホモグラフィ再投影0行・サブピクセルジッター0行。前フレームの8-bit出力を全く同じ座標 outUv で読んで mix() するだけの単純IIR残像ブラー。",
            mechanismOfFailure = "時間軸超解像の数学的前提である「前フレームのサブピクセル位置を現フレーム座標へワープ再投影し、複数位相サンプルを高密度グリッドへ再構成する」工程が丸ごと欠落。さらに致命的な実装ミスとして、クランプ幅 spread を EV/WB/Log変換前の入力テクセル(cCenter, cN..cE) の輝度差 lVar から計算し、そのまま変換後の cleanEncoded 空間（BISTA-Log/HLG10/ACES）に適用する色空間不一致バグまで抱えている。",
            realDeviceImpact = "静止画でもNyquist周波数超えの高周波復元は数学的に不可能（ただの時間平滑ボケ）。被写体やカメラが少しでも動くと前フレームの同一座標がゴースト残像として滲み、motionDiff が 0.16 を超えると TAA 自体が全切れてバイリニア単発に戻る。",
            sourceRef = "bista_isp_yuv.comp:L214-L227 / bista_isp_raw.comp:L289-L297 / bista_vulkan_engine.cpp:L1993-L1994",
            codeEvidence = """
                |vec3 hist = texture(uHistoryTex, outUv).rgb; // 再投影ゼロ！同一UV直読み
                |float lVar = max(abs(luma709(cN)-lCenter), ...); // 変換前空間の差分を
                |vec3 clampedHist = clamp(hist, cleanEncoded-spread, cleanEncoded+spread); // 変換後空間へ誤適用
                |cleanEncoded = mix(cleanEncoded, clampedHist, pc.taaWeight * motionAtten);
            """.trimMargin()
        ),
        ShameExhibit(
            number = 3,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "RAW16 経路の超解像ズーム＝シャープネスすら無い4点バイリニア補間＋毎画素52回SSBO浪費",
            advertisedClaim = "Live 16-bit Bayer RAW ISP による高精細超解像ズーム＆Front 4K",
            actualReality = "warpRawCoord でデジタルクロップ後、周囲4画素に対して各13読込の5×5 MHCデモザイクを計52回ランダムアクセスしてから単純バイリニア補間するだけ。YUV側にあった1行のラプラシアンすら無く、TAAも同一UV残像のみ。",
            mechanismOfFailure = "出力1画素あたり demosaicMHC() を4回（ix,iy / ix+1,iy / ix,iy+1 / ix+1,iy+1）独立実行して52回も uint[] SSBO を読み込み、結果を mix(mix(c00,c10,f.x), mix(c01,c11,f.x), f.y) で単純線形補間するだけ。共有メモリキャッシュも未使用。4K出力では1フレームあたり約4億3,100万回ものSSBO読み込みを浪費してバイリニア拡大しか生まない。",
            realDeviceImpact = "4K30 RAWで2×/4×ズームしてもエッジはYUVよりさらに甘くボケる上、毎フレーム4.3億回のSSBOアクセスと25MBのCPU memcpyが重なってAdreno 825の帯域と電力を浪費するだけの最悪コスパ構造。",
            sourceRef = "bista_isp_raw.comp:L224-L264, L289-L297 / bista_vulkan_engine.cpp:L2168-L2169",
            codeEvidence = """
                |vec3 c00 = demosaicMHC(ix,     iy,     cfa); // 13回 SSBO read
                |vec3 c10 = demosaicMHC(ix + 1, iy,     cfa); // 13回 SSBO read
                |vec3 c01 = demosaicMHC(ix,     iy + 1, cfa); // 13回 SSBO read
                |vec3 c11 = demosaicMHC(ix + 1, iy + 1, cfa); // 計52回読んで純バイリニア！
                |vec3 rawRgb = mix(mix(c00, c10, f.x), mix(c01, c11, f.x), f.y);
            """.trimMargin()
        ),
        ShameExhibit(
            number = 4,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "FRONT 4K (OV20B) & 0.6× UW＝低解像度引き伸ばし＋60fps条件で30fps最大解像度を自ら除外する自爆",
            advertisedClaim = "公式1080p上限を突破する OV20B 2592×1944 → Adreno 825 1.5× TAA-SR 4K 動画",
            actualReality = "POCO F7実測JSONが証明する通り前面OV20Bは2592×1944@30fps上限。しかも既定4K60モードでは pickBestStreamSize() がフレーム時間<=18.5msを優先フィルタするため、30fps(33.3ms)の2592×1944を自分のコードで弾き落として1080p以下へ自爆降格する。",
            mechanismOfFailure = "Camera2の最小フレーム時間 getOutputMinFrameDuration() に対し、targetFps >= 55 で maxDurNs = 18_500_000L (18.5ms) を課す。OV20Bの2592×1944は33.3msのため fastEnough から除外され、より小さい60fps対応サイズ（1080p以下）が選ばれる。仮に4K30 RAWを選んでも4:3→16:9切抜(2592×1458)＋HyperGimbalクロップ(1.08×〜1.72×)で実質2400×1350〜1507×848しか残らない。",
            realDeviceImpact = "「フロント4K」を名乗りながら実態は1080p〜1.5K相当の映像を3840×2160の巨大な120〜160Mbpsファイルへバイリニア引き伸ばししてストレージを浪費するだけの詐欺4K。",
            sourceRef = "BistaCinemaController.kt:L1320-L1344 / poco_f7_phase0_20261212.json:L884-L901",
            codeEvidence = """
                |val maxDurNs = if (targetFps >= 55) 18_500_000L else 35_000_000L
                |val fastEnough = sizes.filter { sz ->
                |    map.getOutputMinFrameDuration(format, sz) <= maxDurNs // 30fps(33.3ms)を自ら除外！
                |}
                |if (fastEnough.isNotEmpty()) return fastEnough.maxByOrNull { it.width * it.height }!!
            """.trimMargin()
        ),
        ShameExhibit(
            number = 5,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "1× MAIN 4K60 すら起動時デフォルトで常時 1.08×〜1.72× クロップ拡大（等倍4K解像度ゼロ）",
            advertisedClaim = "IMX882 ハードウェア100%飽和・ネイティブ 4K60 シネマカメラ",
            actualReality = "CinemaConfig の初期設定が gimbalMode = HYPERGIMBAL のため、ズーム1.0×で起動しても常時 cropScale >= 1.08（手ぶれ補正最大時1.224×、360°ロック時1.24×〜1.72×）で中央を切り抜いて4Kへバイリニア拡大している。",
            mechanismOfFailure = "3840×2160のカメラ入力に対し、bista_hypergimbal.cpp が targetCrop = 1.08f + corrAngle * 0.60f（360°時は 1.24f〜1.72f）を返し、warpUv() が全画素を 1/cropScale に縮小サンプリングする。オーバースキャン解像度（4096×2304等）をYUV入力に使う設計になっていないため、手ぶれ補正ONのままでは1フレームも等倍4Kにならない。",
            realDeviceImpact = "ユーザーが1× 4K60で撮っているつもりでも、静止状態で実質3555×2000（3.5K）、歩行中は約3137×1765（3.1K）、360°ロック時は実質2232×1256（2.2K）まで解像度が激減してバイリニア引き伸ばしされる。",
            sourceRef = "CinemaModels.kt:L120 / bista_hypergimbal.cpp:L529-L540",
            codeEvidence = """
                |val gimbalMode: HyperGimbalMode = HyperGimbalMode.HYPERGIMBAL // 初期値で常時切抜
                |targetCrop = 1.08f + corrAngle * 0.60f; // 静止時でも 1.08x 切り抜き確定
                |float rollSafeCrop = std::clamp(absC + 1.50f * absS, 1.24f, 1.72f); // 実質 2.2K
            """.trimMargin()
        ),
        ShameExhibit(
            number = 6,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.ZERO_LINES,
            title = "50〜200MP PixelShift / 40MP Front MFSR / 8K VSR / 4K120 VFI / NPU HyperZoom＝実装0行・3モジュール丸ごと虚無",
            advertisedClaim = "異方性カーネル回帰+IBPの200MP True-RGB・40MP Front MFSR・8K時間軸VSR・Hexagon NPUデータ整合性超解像",
            actualReality = "ARCHITECTURE.md に堂々と記載された7モジュールのうち、中核の3モジュール（:core-vulkan-isp / :core-raw-bxr / :core-npu-qnn）自体がリポジトリに存在しない。コードは文字通り0行。",
            mechanismOfFailure = "settings.gradle.kts に含まれるのは5モジュールのみ。200MP PixelShift、MFSR、8K VSR、4K120 VFI、QNN HTP NPU推論、.bxrエンコーダのいずれもクラス定義すら存在しない。唯一の静止画機能はAndroid標準の DngCreator で単発12.5MP DNGを保存するだけ（しかもHFR中・HLG10入力中は撮影不可）。",
            realDeviceImpact = "設計書とREADMEでアプリ最大の売りとして並べ立てた高解像機能の過半数が、コンパイルされるどころかファイルすら存在しない完全な空中楼閣。",
            sourceRef = "settings.gradle.kts:L24-L28 / ARCHITECTURE.md:L230-L239 / BistaCinemaController.kt:L471-L472, L1122-L1163",
            codeEvidence = """
                |include(":app", ":core-camera-ndk", ":core-video-cinema",
                |        ":core-fgs-runtime", ":core-lab-telemetry")
                |// 設計書記載の :core-vulkan-isp / :core-raw-bxr / :core-npu-qnn は全て存在せず！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 7,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "裏レンダリング FGS（8K VSR / 4K120 VFI / 200MP .bxr）＝ダミーNEONベンチを1回回して終了する空箱",
            advertisedClaim = "撮影完了と同時に裏の mediaProcessing FGS で8K VSR・4K120 VFI・200MP .bxr を撮影を止めずに並列現像",
            actualReality = "クラス先頭のKDocで「8K VSR / 4K120 VFI / 200MP .bxr rendering」と大書しながら、実処理は人工グラデーションデータへのNEON圧縮ベンチマークを1回呼んで即 stopSelf() するだけの完全ダミー。",
            mechanismOfFailure = "BistaMediaProcessingService にはジョブキューも、入力ファイルパスを受け取るIntent extraも、動画デコーダ/エンコーダも、.bxr出力も一切存在しない。通知を出して runNeonRawCompressionBenchmark(3840, 2160, 8) を1回実行し、返ってきたJSONを文字列ステータスに入れて終了するだけ。",
            realDeviceImpact = "バックグラウンド高画質現像を謳いながら、ユーザーの写真も動画も1バイトたりとも処理できないハリボテサービス。",
            sourceRef = "BistaMediaProcessingService.kt:L26-L92",
            codeEvidence = """
                |// KDoc: "8K VSR / 4K120 VFI / 200MP .bxr rendering without blocking capture"
                |val neonJson = BistaNativeBridge.runNeonRawCompressionBenchmark(3840, 2160, 8)
                |_status.value = MediaProcessingStatus(false, "mediaProcessing FGS OK: ${'$'}neonJson", ...)
                |stopSelf(startId) // レンダリング処理は1行も無い！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 8,
            category = ShameCategory.HIGH_RES,
            severity = ShameSeverity.FAKE_BENCH,
            title = "Lab Exp-12 .bxr/DNG1.7＝64×64オールゼロ配列＆ピクセル0バイトの110B空ヘッダを自己承認して VALID 宣言",
            advertisedClaim = "実機検証済み Radiance32 .bxr FP32 コンテナ ＆ Adobe DNG 1.7 FP32 LinearRaw パイプライン",
            actualReality = "Exp-12はカメラ画素を一切使わず64×64オールゼロ配列に決め打ちの20.5 stopsを貼ったダミーファイルと、ピクセルデータ0バイトの110B空DNGヘッダを自作し、先頭3〜4バイトを読んで VALID 宣言。",
            mechanismOfFailure = "BxrDngSelfTest.kt は ByteArray(plane0Size)（全要素0x00）に根拠ゼロの dynamicRange=20.5f を貼った .bxr を書き出し、先頭4バイト 'BXR1' を見て bxrValid=true。DNG 1.7 も TIFF IFD 8タグ（110バイト、画像データ0バイト）だけ書いて先頭3バイト 'II*' を見て dngValid=true と自己承認する。",
            realDeviceImpact = "実際の画像ビューアや現像ソフトで開いても1ピクセルも映らない110バイトのゴミファイルを「DNG 1.7 FP32 LinearRaw 検証PASS」と誇大報告する自作自演テスト。",
            sourceRef = "BxrDngSelfTest.kt:L49-L98 / Android17LabSuite.kt:L675-L709",
            codeEvidence = """
                |header.putFloat(20.5f)           // 根拠ゼロの固定値 20.5 stops を決め打ち
                |out.write(ByteArray(plane0Size)) // 64x64 オールゼロ配列
                |val bxrValid = magic == "BXR1"   // 自分で書いた先頭4バイトだけ確認して VALID！
                |val dngValid = dngHead[0] == 'I' && dngHead[1] == 'I' // 画素0バイトの110B空ヘッダ
            """.trimMargin()
        ),

        // =====================================================================
        // CATEGORY 2: COLOR_DEPTH — 階調・色・EGL・RAW (7 exhibits: #09 - #15)
        // =====================================================================
        ShameExhibit(
            number = 9,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.BIT_FRAUD,
            title = "「10-bit HEVC（BISTA-Log / HLG10）」はISP内部とAHB全経路（Tier1/2/3）が8-bit（rgba8）ギロチン切断",
            advertisedClaim = "Adreno 825 リアルタイム 10-bit DirectLog / HLG10 160Mbps 広ダイナミックレンジ録画",
            actualReality = "Vulkanシェーダ出力が rgba8、作業用画像・エンコーダ橋渡しAHB（Tier1/Tier2）・CPUフォールバック（Tier3）すべてが R8G8B8A8_UNORM / GL_RGBA8（各チャンネル8-bit）。8-bitに丸めた映像を10-bit HEVCの空箱へ詰めているだけ。",
            mechanismOfFailure = "bista_isp_yuv.comp / bista_isp_raw.comp の両方が uOutClean を rgba8 で書き出し、bista_vulkan_engine.cpp の cleanWorkImg_ も VK_FORMAT_R8G8B8A8_UNORM、Tier 1/2/3 AHB も AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM。さらに BISTA-Log は MediaFormat 側でも BT.709 SDR タグ固定。",
            realDeviceImpact = "160Mbpsという超高ビットレートと HEVC Main10 の負荷を払いながら、実際の階調精度は8-bit以下。空や肌などの滑らかなグラデーションをグレーディングすると即座にバンディング（偽輪郭）が破綻露出する。",
            sourceRef = "bista_isp_yuv.comp:L14 / bista_isp_raw.comp:L16 / bista_vulkan_engine.cpp:L575, L1170, L1259 / BistaCinemaRecorder.kt:L434-L439",
            codeEvidence = """
                |layout(set = 0, binding = 2, rgba8) writeonly uniform image2D uOutClean;
                |ci.format = VK_FORMAT_R8G8B8A8_UNORM; // 10-bit/16-bit階調を8-bitへギロチン切断！
                |desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
                |setInteger(KEY_COLOR_STANDARD, COLOR_STANDARD_BT709) // BISTA-LogはSDRタグ固定
            """.trimMargin()
        ),
        ShameExhibit(
            number = 10,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.MATH_BROKEN,
            title = "BISTA-Log の致命的数学破綻：rgba8上で実質「6.94-bit（123階調）」に崩壊＋ゼブラ＆Clipped%が永久0%無反応",
            advertisedClaim = "プロ用 ACEScct ベース 10-bit BISTA-Log（1024階調）＆リアルタイム過露出ゼブラ・クリップ率計測",
            actualReality = "ACEScct風の linearToBistaLog(lin) を [0,1] 入力＆8-bit出力にそのまま流したため、全ダイナミックレンジが8-bitコード 19〜141 のわずか123段階（6.94-bit）に押し潰され、ゼブラ（>=0.94）とClipped%（>=0.98）は数学的に永久発火不能。",
            mechanismOfFailure = "カメラYUV(sRGB/HLG)および正規化RAW16の0EV時リニア値 lin は [0.0, 1.0]。これを linearToBistaLog() へ通すと lin=0.0 → 0.0729（8-bit値19）、lin=1.0 → (log2(1.0)+9.72)/17.52 = 0.5548（8-bit値141）となり、上位45%（142..255）と下位7%（0..18）が丸ごと未使用の死領域になる（有効階調＝123段＝log2(123)＝6.94-bit、公称1024段の88%喪失！）。さらにゼブラ閾値 0.94 到達には lin = 2^(0.94×17.52−9.72) = 107.55、clippedPct 0.98 には lin = 174.8 が必要。最大+3EV(evGain=8.0)でも 0.726 止まりのため永久に発火しない。",
            realDeviceImpact = "「10-bitシネマLog」を選んだ途端、通常の8-bit Rec.709よりさらに劣悪な「6.94-bit（123階調）」のスカスカ映像が録画され、太陽を直接撮ってもゼブラも白飛び警告も永久に 0.0% のまま沈黙し、波形スコープも画面下半分に潰れる。",
            sourceRef = "bista_isp_yuv.comp:L85-L91, L258-L278 / bista_isp_raw.comp:L169-L175, L318-L337",
            codeEvidence = """
                |// lin ∈ [0, 1] -> logVal ∈ [0.0729, 0.5548] -> rgba8 では 19..141 (123階調=6.94bit!)
                |vec3 hi = (log2(max(lin, vec3(cut))) + 9.72) / 17.52;
                |float cleanLuma = luma709(cleanEncoded); // 最大0.555(+3EVでも0.726)
                |if (cleanLuma >= pc.zebraThreshold) ...  // 閾値0.94は数学的に到達不可能(永久0%)！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 11,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.COLOR_BUG,
            title = "HLG10入力に Rec.709→Rec.2020 行列を二重適用して色域破壊＋RAW16黒レベル4ch無視＆WB順序誤り",
            advertisedClaim = "ハードウェアHLG10 BT.2020 直結 ＆ 16-bit Bayer RAW 正確なカラーサイエンス現像",
            actualReality = "カメラのHLG10入力は既にBT.2020色域なのに、シェーダで無条件に kRec709To2020 行列をもう1回掛けて色域を二重圧縮破壊。さらにRAW16は黒レベル4chを無視して(0,0)単一値、WBもMHCデモザイク後に掛けるためエッジ偽色が悪化。",
            mechanismOfFailure = "bista_isp_yuv.comp:L193-L208 で inputIsHlg=true のとき hlgToLinear(curr) の結果は既に Rec.2020 リニア RGB。しかし直後の colorMode == 2u 分岐で inputIsHlg を判定せず kRec709To2020 * lin を乗算するため、M² 相当の二重色域圧縮が起きて彩度と色相が崩れる。RAW16も BlackLevelPattern の R/Gr/Gb/B 4ch別オフセットを無視し getOffsetForIndex(0,0) 単一値のみ使用、WBゲインを5×5 MHCの緑-色差補間「後」に掛けるためR/Bゲイン差が輝度補間へ漏れ込んでカラーモアレを増幅する。",
            realDeviceImpact = "HLG10で撮るほど赤・緑・青の純色が濁ってくすんだ異常発色になり、プレビューの逆変換（kRec2020To709 1回）でも元に戻らない。RAW16は暗部のカラーシフト（緑/マゼンタかぶり）と高コントラスト境界の偽色が常発する。",
            sourceRef = "bista_isp_yuv.comp:L193-L208 / bista_isp_raw.comp:L260-L271 / BistaCinemaController.kt:L601-L602",
            codeEvidence = """
                |vec3 lin = inputIsHlg ? hlgToLinear(curr) : srgbToLinear(curr); // HLG時は既にRec.2020！
                |vec3 lin2020 = max(kRec709To2020 * lin, vec3(0.0)); // Rec.2020へ二重圧縮破壊！
                |activeBlackLevel = bl.getOffsetForIndex(0, 0).toFloat() // R/Gr/Gb/B 4ch個別値を無視
                |vec3 wbRgb = rawRgb * ubo.wbAndBlack.xyz * manualWb; // デモザイク後WBで偽色悪化
            """.trimMargin()
        ),
        ShameExhibit(
            number = 12,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.BIT_FRAUD,
            title = "「12-bit / 120Hz HDRビューファインダー」は 8-bit sRGB（SDR）固定＆カメラFPS同期（120Hz描画ゼロ）",
            advertisedClaim = "POCO F7 AMOLED 12-bit 広色域・120Hz ネイティブ HDR ビューファインダー",
            actualReality = "Vulkan Swapchain は明示的に VK_FORMAT_R8G8B8A8_UNORM + VK_COLOR_SPACE_SRGB_NONLINEAR_KHR を探索・固定選択し、SurfaceHolder も PixelFormat.RGBA_8888。描画もカメラフレーム到着時（30/60Hz）のみで120Hzではない。",
            mechanismOfFailure = "10-bit/12-bit HDR表示に必要な VK_FORMAT_A2B10G10R10_UNORM_PACK32 や VK_FORMAT_R16G16B16A16_SFLOAT、BT2020_HLG / HDR10_ST2084 カラースペース選択コードは1行も無い。さらに vkQueuePresentKHR は ImageReader のフレーム到着コールバック内からしか呼ばれないため、4K30 RAW時は30Hz、4K60時は60Hzでしか更新されない。",
            realDeviceImpact = "POCO F7 の12-bit 120Hz OLEDパネルの性能を完全に殺し、普通の8-bit sRGB・30/60Hzプレビューしか表示しない（皮肉にもこの恥辱記念碑の方が本物の120Hz広色域描画を行っている）。",
            sourceRef = "bista_vulkan_engine.cpp:L846-L852 / BistaCinemaScreen.kt:L194",
            codeEvidence = """
                |if (f.format == VK_FORMAT_R8G8B8A8_UNORM &&
                |    f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) { chosenFmt = f; break; }
                |holder.setFormat(PixelFormat.RGBA_8888) // 8-bit SDR 固定
            """.trimMargin()
        ),
        ShameExhibit(
            number = 13,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.FALSE_CLAIM,
            title = "「ゼロコピー RAW16 ISP」は毎フレーム最大25MBのCPU memcpy ＋ RAW10 60fps 本番経路 0 行",
            advertisedClaim = "AHardwareBuffer 直結ゼロコピー Live RAW16 / RAW10 60fps Adreno 825 ISP",
            actualReality = "本番のRAW16処理は Image.planes[0].buffer をJava経由で受け取り（非Directなら追加コピー）、C++で毎フレーム最大25MBを std::memcpy() でステージングバッファへ丸コピー。READMEで自慢する RAW10 60fps は本番に1行も実装なし。",
            mechanismOfFailure = "YUV側のように HardwareBuffer を VkImage へ直接インポートする実装をサボり、onLiveRaw16ImageAvailable() が ByteBuffer を JNI 渡し→ processRaw16OnThread() が std::memcpy(rawStagingMapped_, rawData, rawBytes) でCPUメモリバスを毎秒最大750MBもコピーする。また RAW10（MIPI 10-bit packed）をデコードする本番シェーダもコントローラ分岐も0行。",
            realDeviceImpact = "「ゼロコピー」とは正反対のCPUメモリ帯域浪費とキャッシュ汚染により発熱・フレーム落ちを誘発。Phase 0で計測したRAW10 60fpsも本番シネマカメラでは一切使えない死にスペック。",
            sourceRef = "bista_vulkan_engine.cpp:L2130 / BistaCinemaController.kt:L755, L1027-L1075",
            codeEvidence = """
                |std::memcpy(rawStagingMapped_, rawData, rawBytes); // 毎フレーム最大25MB CPUコピー！
                |val rawSizes = map.getOutputSizes(ImageFormat.RAW_SENSOR) // RAW10は本番コード0行
            """.trimMargin()
        ),
        ShameExhibit(
            number = 14,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.COLOR_BUG,
            title = "フォーカスピーキングがEV/WB/ガンマ前の暗い生画素から勾配算出（暗所・RAW16で沈黙）＋3D LUTは固定数式",
            advertisedClaim = "プロ仕様フォーカスピーキング ＆ シネマ 3D LUT スプリットリアルタイム監視",
            actualReality = "ピーキングの輝度勾配が EVゲイン・WB・ガンマ適用前の生値（cN..cE / RAW線形値 c00..c10）から計算されており、暗所やRAW16モードではエッジがほぼ検出不能。3D LUTもファイル読込ゼロの固定 ACES Filmic 数式1本のみ。",
            mechanismOfFailure = "bista_isp_yuv.comp:L245-L249 は pc.evGain を掛ける前の cN/cS/cW/cE を使うため +3EV で明るくしてもピーキング感度が一切上がらない。さらに bista_isp_raw.comp:L311 は WBもガンマも掛ける前の線形生RAW値 c10-c00 を使うため、室内（リニア輝度 0.02〜0.08）では勾配が 0.01 未満に沈み、閾値 0.05〜0.20 を超えずピーキングが反応しない。LUTトグルも .cube 読込や3Dテクスチャは0行で acesFilmicToneMap() の固定数式のみ。",
            realDeviceImpact = "手動フォーカス(MF)の頼みの綱であるフォーカスピーキングが室内・夜景・RAW16撮影でほぼ無反応になり、カスタム3D LUTもスプリット比較表示も存在しない。",
            sourceRef = "bista_isp_yuv.comp:L234-L255 / bista_isp_raw.comp:L303-L316",
            codeEvidence = """
                |// RAW16: WBもEVもガンマも前の極小リニア値で勾配計算→室内では閾値0.05..0.20未満で沈黙
                |float grad = length(vec2(luma709(c10 - c00), luma709(c01 - c00))) * 2.5;
                |// 「3D LUT」の実態: 3Dテクスチャ0行、固定ACES Filmic数式のみ
                |viewRgb = linearToSrgb(acesFilmicToneMap(postTaaLin * 1.12));
            """.trimMargin()
        ),
        ShameExhibit(
            number = 15,
            category = ShameCategory.COLOR_DEPTH,
            severity = ShameSeverity.BIT_FRAUD,
            title = "EGL 10-bit コンテキスト(ctx10_)は8-bit入力を詰める完全無駄骨＋単色ベタ塗り3点自己テスト詐欺＋Tier3 4GB/s同期コピー",
            advertisedClaim = "matched 10-bit EGL context (RGBA10_A2) ＆ 厳密3点GPUリードバック自己検証によるゼロ破損エンコード",
            actualReality = "PR #5 で自慢した 10-bit EGL コンテキスト（ctx10_）の入力テクスチャは Tier1/2/3 全て 8-bit（R8G8B8A8 / GL_RGBA8）なので精度増加は0bit。さらに3点自己テストは単色ベタ塗りを16×16 FBOへ描いて ctx8_ しか検査せず、上下反転もストライドズレも ctx10_ 不具合も一切検知できない。",
            mechanismOfFailure = "bista_egl_presenter.cpp:L188-L205, L460-L468 は EGL_RGBA10_A2 コンテキストをわざわざ別構築しているが、そこへバインドされる cleanOutAhb_ も tex2d (L401: GL_RGBA8) も全経路8-bit。さらに verifyCleanAhbReadback() (L325-L385) は(1)ctx8_しかテストせず ctx10_ 未検査、(2)全面均一単色(0.5,0.75,0.25)のため上下反転・左右反転・行ストライド破損・アスペクト比崩れを物理的に検知不能、(3)RGB誤差±24/255（約9.4%）を素通し。Tier3発火時は4K60でGPU→CPU 33MB＋CPU→GPU glTexSubImage2D 33MB＝毎秒約4.0GBの同期CPU往復が発生。",
            realDeviceImpact = "「EGL 10-bit対応」は完全な張りぼて演出。エンコーダ出力が上下逆さまになっても10%色ズレしても単色自己テストは平然と「PASSED」を出力する。",
            sourceRef = "bista_egl_presenter.cpp:L188-L205, L325-L385, L401, L414, L460-L468",
            codeEvidence = """
                |// ctx10_(10-bit)に繋ぐtex2dもGL_RGBA8(8-bit)! 精度は1bitも増えない
                |glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
                |// 自己テスト: ctx8_限定・全面単色16x16・誤差±24(約10%)素通し→上下反転すら検知不能！
                |bool pass = (dr <= 24 && dg <= 24 && db <= 24);
            """.trimMargin()
        ),

        // =====================================================================
        // CATEGORY 3: GIMBAL_OPTICS — 手ぶれ・光学・座標 (7 exhibits: #16 - #22)
        // =====================================================================
        ShameExhibit(
            number = 16,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.FALSE_CLAIM,
            title = "HyperGimbal＝「速度適応平滑化」「0.5s先読み」「32×18メッシュ」全て虚偽・未実装＋非直交行列補間",
            advertisedClaim = "1000Hzジャイロ＋速度適応平滑化＋0.5秒ルックアヘッド非因果軌道最適化＋32×18非線形ワープメッシュ",
            actualReality = "実態は固定定数 slerpAlpha（0.18f / 0.075f）の単純1次LPFで速度適応ゼロ。0.5秒先読みも非因果軌道最適化も32×18メッシュもコード0行。しかも16ストリップの回転行列要素を直接 mix() して直交性を破壊。",
            mechanismOfFailure = "bista_hypergimbal.cpp:L517 は角速度や並進加速度を一切見ず定数 0.18f / 0.075f で qSlerp() するだけ。過去フレームへ戻って最適化するルックアヘッドバッファも皆無。さらにシェーダ getStripMatrix() が隣接ストリップの3×3回転行列の各成分を線形 mix() するため、大角速度・急回転時に det(R) ≠ 1 となり画像がせん断（スキュー）歪みする。",
            realDeviceImpact = "パン開始・停止時に不自然なゴム引き追従（ワブル）が起き、激しい動きではストリップ境界で幾何学的なせん断歪みが発生する。公称した高度な最適化アルゴリズムは1つも動いていない。",
            sourceRef = "bista_hypergimbal.cpp:L517-L528 / bista_isp_yuv.comp:L130-L137 / README.md:L13",
            codeEvidence = """
                |float slerpAlpha = (mode == GimbalMode::STANDARD) ? 0.18f : 0.075f; // 固定定数！
                |qSmooth_ = qSlerp(qSmooth_, qRaw_, slerpAlpha); // 速度適応ゼロ・先読み0行
                |vec3 r0 = mix(ubo.stripRows[s0*3].xyz, ubo.stripRows[s1*3].xyz, frac); // 非直交補間
            """.trimMargin()
        ),
        ShameExhibit(
            number = 17,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.UI_FORGERY,
            title = "360° 水平維持＝加速度計のみの単純 atan2 ＋ UI人工水平儀が「0°完全水平(緑)」をハードコード偽装",
            advertisedClaim = "物理ジンバル級の 360° 水平維持（Horizon Lock）＆高精度リアルタイム人工水平儀",
            actualReality = "水平角推定にジャイロを一切融合せず加速度LPF値からの単純 atan2 のみ（歩行・車載の横Gで即傾く）。極めつけに UI 水平儀は HORIZON_360 モード時に screenTiltDeg = 0f / isLevel = true をハードコードし、画面が傾いていても緑の完全水平を偽装表示する。",
            mechanismOfFailure = "bista_hypergimbal.cpp:L484 は加速度計の重力成分と並進加速度を分離する相補フィルタ／カルマンフィルタを持たず、生加速度LPF（係数0.14）から atan2(gU, -gV) を取るだけ。そして BistaCinemaScreen.kt:L895-L906 が HORIZON_360 時に実測値 rollDeg を無視して 0f と緑ランプを固定描画する確信犯的UI偽装。",
            realDeviceImpact = "走りながら撮影したり車内でカーブを曲がると並進加速度を「重力方向の変化」と誤認して映像の地平線が盛大に斜めに傾くのに、UIの水平儀だけは涼しい顔で「0° 緑（完全水平）」と嘘をつき続ける。",
            sourceRef = "bista_hypergimbal.cpp:L479-L495 / BistaCinemaScreen.kt:L895-L906",
            codeEvidence = """
                |float instHorizonRollRad = std::atan2(gU, -gV); // ジャイロ非融合の加速度のみ！
                |val screenTiltDeg = if (gimbalMode == HyperGimbalMode.HORIZON_360) 0f else ...
                |val isLevel = distToLevel < 1.8f || gimbalMode == HyperGimbalMode.HORIZON_360 // 偽装緑
            """.trimMargin()
        ),
        ShameExhibit(
            number = 18,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.MATH_BROKEN,
            title = "360° Horizon Lock の16:9内接矩形クロップ計算ミス（最大2.04倍必要なのに上限1.72倍→四隅が引き伸ばし縞破壊）",
            advertisedClaim = "360° 全方位回転でも黒縁・破綻ゼロのロール対応内接矩形クロップ（Zero-Bug Hardened）",
            actualReality = "16:9映像（アスペクト比 a = 1.778）を角度 θ 回転させた際に四隅がはみ出さない必要クロップ倍率は cosθ + 1.778·sinθ（60.6°で最大 2.040、90°で 1.778）。しかしコードは係数 1.50・上限 1.72f と誤算しており、約35°〜90°の回転で確実に画角外へはみ出す。",
            mechanismOfFailure = "bista_isp_yuv.comp:L150-L164 の正規化UV逆変換では、出力四隅 (±0.5, ±0.5/a) を回転すると srcUv.y - 0.5 = 0.5*(cosθ + a·sinθ)/effZoom となる。16:9 (a=16/9=1.7778) では θ=45° で必要倍率 1.964、θ=60.6° で最大 2.040、θ=90° で 1.778。ところが bista_hypergimbal.cpp:L538 は std::clamp(absC + 1.50f * absS, 1.24f, 1.72f) と係数も上限も大幅に不足。さらに smoothCropScale_ が 0.15/フレームの遅いLPFのため急回転時はさらに追いつかず、srcUv が 1.0 を超過（最大 1.186）して clamp(srcUv, 0.001, 0.999) に激突する。",
            realDeviceImpact = "「四隅に黒縁が出ないよう計算した」とコメントで自慢しながら、スマホを35°以上傾けて縦持ちへ回すだけで画面の上下四隅が境界1ピクセルの引き伸ばしバーコード縞で醜く破壊される。",
            sourceRef = "bista_hypergimbal.cpp:L534-L543 / bista_isp_yuv.comp:L150-L164",
            codeEvidence = """
                |// 16:9回転の厳密必要倍率: cosθ + 1.778*sinθ (45°で1.964, 60.6°で2.040, 90°で1.778)
                |float rollSafeCrop = std::clamp(absC + 1.50f * absS, 1.24f, 1.72f); // 係数も上限も不足！
                |return clamp(srcUv, vec2(0.001), vec2(0.999)); // 画角外が四隅の引き伸ばし縞になる！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 19,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.MATH_BROKEN,
            title = "HyperGimbal 全フィルタがフレーム時間 dt 非依存（FPSで補正強度が最大8倍崩壊）＋250ms遅延で即時リセット飛び",
            advertisedClaim = "30fps / 60fps / 120fps / 240fps 全フレームレートで一貫した物理ジンバル級スタビライズ",
            actualReality = "姿勢平滑化（slerpAlpha=0.075f）、水平角追従（rollDiff*0.22f）、クロップ追従（0.85/0.15）の全LPF係数が dt（秒）ではなく「1フレーム固定定数」。FPSが上がるほど時定数が崩壊し、240fpsでは30fpsの8倍速く揺れを通してしまう。",
            mechanismOfFailure = "正しい指数移動平均は alpha = 1 - exp(-dt / tau) だが、bista_hypergimbal.cpp:L493, L517, L542 は dt を一切使わない。30fps時の時定数 τ ≈ 426ms が、60fpsで 213ms、120fpsで 107ms、240fpsでは 53ms（8分の1！）まで激減し、HFR撮影では手ぶれ補正がほぼ機能しなくなる。逆にカメラ処理落ちや負荷スパイクで midTsNs - prevMidTsNs_ > 250ms になると L499-L503 が qRaw_/qSmooth_ を突然単位クォータニオンへハードリセットし、映像の補正位置がガクッと瞬間ワープする。",
            realDeviceImpact = "4K30 RAWでは遅すぎてパンが遅れ、1080p240 HFRでは手ぶれがほぼ素通りしてガタガタ、負荷で1回でも250ms詰まると画面が一瞬でワープジャンプする破綻フィルタ。",
            sourceRef = "bista_hypergimbal.cpp:L493, L499-L504, L517-L518, L542",
            codeEvidence = """
                |smoothHorizonRollRad_ += rollDiff * 0.22f;        // dt非依存(240fpsで8倍過剰追従)
                |float slerpAlpha = (mode == STANDARD) ? 0.18f : 0.075f; // dt非依存でHFR手ぶれ崩壊！
                |smoothCropScale_ = smoothCropScale_ * 0.85f + targetCrop * 0.15f;
                |if ((midTsNs - prevMidTsNs_) > 250000000LL) { qRaw_ = {1,0,0,0}; qSmooth_ = {1,0,0,0}; }
            """.trimMargin()
        ),
        ShameExhibit(
            number = 20,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "前面カメラ（OV20B, 270°＋ミラー）で人工水平儀の傾き方向が逆転＋天頂/天底付近で水平ロックが完全凍結",
            advertisedClaim = "前後レンズ・全方位オリエンテーション完全対応の人工水平儀 ＆ 360° Horizon Lock",
            actualReality = "BistaCinemaScreen.kt の人工水平儀変換式が背面90°固定前提のため、前面カメラ（270°）では端末を傾けた方向と逆に水平バーが傾く。また端末を真上/真下へ向け gPlaneMag <= 2.8f になるとジャイロ補完ゼロのまま水平角が完全凍結する。",
            mechanismOfFailure = "bista_hypergimbal.cpp:L100-L105 の前面270°行列では、縦持ちで端末を右へ10°傾けると rollDeg = +100°（背面90°時は -100°）になる。しかし BistaCinemaScreen.kt:L898 は前面フラグを見ずに var raw = rollDeg + (90f - displayRotationDeg) を適用するため、前面では +190°（-170°→見かけ +10°）となり背面(-10°)と符号が逆転する。さらに L483 で gPlaneMag <= 2.8f（仰角/俯角約73°超）に入ると加速度更新を止めるだけでジャイロZ軸積分へ引き継がないため、俯瞰・煽り撮影中に水平維持が石のように固まる。",
            realDeviceImpact = "自撮り時に人工水平儀を見て水平を合わせようとすると逆方向へ傾いてしまい、料理の真上俯瞰や空の煽り撮影では360°ロックが突然フリーズして回転に追従しなくなる。",
            sourceRef = "BistaCinemaScreen.kt:L898 / bista_hypergimbal.cpp:L100-L105, L481-L495",
            codeEvidence = """
                |// 背面90°固定式: 前面OV20B(270°)で右10°傾けると raw=-170°(+10°) になり符号逆転！
                |var raw = rollDeg + (90f - displayRotationDeg.toFloat())
                |// 天頂/天底(gPlaneMag<=2.8f)はジャイロ補完ゼロで horizonRollDeg が完全凍結
                |if (gPlaneMag > 2.8f) { smoothHorizonRollRad_ += rollDiff * 0.22f; }
            """.trimMargin()
        ),
        ShameExhibit(
            number = 21,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "「3200nit スタジオソフトボックス」＆「WB ケルビン制御」＝ただのSDR白枠とAWB未停止の雑なRGB乗算",
            advertisedClaim = "3200 nits AMOLED 精密色温度（2700K〜6500K）露光同期ソフトボックス ＆ プロWBケルビン調整",
            actualReality = "本番カメラのソフトボックスは背景を白くして screenBrightness = 1.0f（POCO F7実測 hdrSdrRatio=1.0 の通常SDR輝度）にするだけで、色温度選択も配光も露光同期も0行。WBもカメラのAWBを切らずシェーダで 1.0 ± wbTemp*0.22 を掛けるだけ。",
            mechanismOfFailure = "Android上でAMOLEDの3200nit HBMピークを引き出すにはHDRサーフェスや極小APL高輝度条件が必要だが、MainActivity(v0.3.0) は普通のSDR白枠で screenBrightness = 1.0f を設定するだけ。Lab画面にだけ置いてあった色温度スライダーすら本番カメラ画面に存在しない。WBも applyCommonControls() に CONTROL_AWB_MODE = OFF の設定が一切無く、ハードウェアAWBが勝手に動き続ける上から R/B チャンネルを ±22% 線形乗算するだけ。",
            realDeviceImpact = "自撮りライトとして3200nitの半分も出ず色温度も変えられない。WBスライダーを動かしてもカメラ側のAWBが勝手に色味を打ち消し合うため正確な色温度固定（5600K等）が不可能。",
            sourceRef = "BistaCinemaScreen.kt:L94-L166, L762-L775 / MainActivity.kt(v0.3.0):L253-L257 / bista_isp_yuv.comp:L196-L200",
            codeEvidence = """
                |lp.screenBrightness = if (maxOn) 1.0f else -1.0f // 通常SDR輝度の白枠だけ！
                |// applyCommonControls() に CONTROL_AWB_MODE 設定ゼロ -> AWB暴走の上から雑な乗算:
                |vec3 wbGain = vec3(1.0 + pc.wbTemp*0.22, 1.0 - pc.wbTint*0.12, 1.0 - pc.wbTemp*0.22);
            """.trimMargin()
        ),
        ShameExhibit(
            number = 22,
            category = ShameCategory.GIMBAL_OPTICS,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "Tap-to-Focus 座標投影が4:3→16:9クロップ・HyperGimbal 1.72×クロップ・360°ロール回転を全無視",
            advertisedClaim = "Display-rotation aware tap-to-focus coordinate projection (Zero-Bug Hardened)",
            actualReality = "tapToFocus() は cfg.zoomFactor だけを見てセンサー座標を逆算しており、4:3センサー→16:9出力のアスペクト比切抜も、HyperGimbalの動的 cropScale（1.08×〜1.72×）も、360°ロール回転角もすべて完全無視している。",
            mechanismOfFailure = "BistaCinemaController.kt:L328-L330 は effZoom = cfg.zoomFactor のみで sensorU/sensorV を activeArray（4:3 フルセンサー）へ直接マッピングする。しかし実際の表示映像は(1)上下25%が16:9で切り落とされ、(2)HyperGimbalの cropScale（最大1.72×）でさらに拡大され、(3)HORIZON_360では最大180°回転している。さらにプレビューのレターボックス余白タップも正規化補正していない。",
            realDeviceImpact = "特に360°ロック中や16:9上下端の被写体をタップしても、実際のセンサー上では全く見当違いの位置（極端な場合は画面外の被写体）へAF/AE測光枠が飛んでピントが外れる。",
            sourceRef = "BistaCinemaController.kt:L317-L339",
            codeEvidence = """
                |val effZoom = cfg.zoomFactor.coerceIn(1.0f, 4.0f) // cropScale・16:9比率・ロール回転を全無視！
                |val sensorU = (0.5f + (rotU - 0.5f) / effZoom).coerceIn(0.04f, 0.96f)
                |val sensorV = (0.5f + (rotV - 0.5f) / effZoom).coerceIn(0.04f, 0.96f)
            """.trimMargin()
        ),

        // =====================================================================
        // CATEGORY 4: VULKAN_REC — Vulkan・録画・同期 (9 exhibits: #23 - #31)
        // =====================================================================
        ShameExhibit(
            number = 23,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.FALSE_CLAIM,
            title = "「画面オフ省熱録画（GPU描画停止）」の嘘—画面オフ中もフル4Kプレビュー生成・51万回原子集計・CPUコピーを継続",
            advertisedClaim = "画面オフ時にプレビューGPU描画を完全停止し、発熱を最小化して長時間4K60録画の熱持続を劇的延長",
            actualReality = "画面オフ（previewWindow_ == null）でSwapchainプレゼンだけ止めても、Computeシェーダ側は毎フレーム3840×2160全画素で uOutPreview 生成・監視LUT逆変換・ピーキング・ゼブラ・ScopeBufferへの518,400回 atomicAdd・CPU側2048binコピーまで1画素も止めず回し続ける。",
            mechanismOfFailure = "bista_vulkan_engine.cpp は画面オフ時にシェーダへ previewEnabled フラグを渡す設計すら無い。そのため毎フレーム 3840×2160×4B = 33.17MB の uOutPreview 書き込み（60fpsで毎秒2GBの無駄メモリ帯域！）と、16画素に1回＝518,400回/フレーム（60fpsで毎秒3,110万回！）のグローバルSSBO atomicAdd 競合、さらにCPUでの latestWaveform_[2048] コピーを画面が真っ暗なまま全力実行し続ける。",
            realDeviceImpact = "「画面オフ省熱録画」と宣伝しながらGPU側の消費電力とメモリ帯域の大部分を垂れ流し続けており、4K60 160Mbps長時間録画時の発熱抑制効果が大幅に損なわれる。",
            sourceRef = "bista_isp_yuv.comp:L231-L278 / bista_vulkan_engine.cpp:L1870-L1875, L2079",
            codeEvidence = """
                |// 画面OFFフラグ自体が存在しない -> 画面真っ暗でも毎フレーム33MB書込＋51.8万回原子加算！
                |imageStore(uOutPreview, ivec2(gx, gy), vec4(viewRgb, 1.0));
                |atomicAdd(waveform[row * 64u + col], 1u); // 60fpsで毎秒3,110万回の無駄競合！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 24,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "「FHD 240fps Super-HFR」は音声・10-bit・手動ISO/SS・MF・DNGを全殺し＆毎フレーム同期 glFinish() ストール",
            advertisedClaim = "非補間ネイティブ 240fps 160Mbps シネマSuper-HFR録画（完全マニュアル＆ゼロストールGPU）",
            actualReality = "HFRモードでは音声強制OFF・10-bit強制OFF・手動露光強制無効・MF強制無効・DNG不可。さらに毎フレーム camHandler 単一スレッド上で同期 vkWaitForFences() ＋ 同期 glFinish() の二重完全同期停止を挟むため240fps（4.16ms予算）は構造的に破綻。",
            mechanismOfFailure = "高フレームレート処理に必須のフレームインフライト（ダブル/トリプルコマンドバッファ＋EGL同期フェンス）が一切無く、単一 cmdBuf_ と単一 fence_ を使い回す。1フレームごとに(1)カメラ受領→(2)Vulkan Submit→(3)vkWaitForFences でCPU完全停止→(4)EGL描画＋glFinish() で再びGPUパイプライン完全ドレイン、を直列実行。1フレームの往復レイテンシだけで4.16ms予算を食いつぶしフレームドロップ連発。",
            realDeviceImpact = "シネマ機能の大半が奪われた上に、240fps設定でも実測フレームレートが頭打ち・カクつきを起こし、公称の「非補間ネイティブ240fps」を安定維持できない。",
            sourceRef = "BistaCinemaRecorder.kt:L289, L321 / BistaCinemaController.kt:L959, L983 / bista_vulkan_engine.cpp:L1841 / bista_egl_presenter.cpp:L566",
            codeEvidence = """
                |if (cfg.autoExposure || isHighSpeedActive) req.set(CONTROL_AE_MODE, ON) // 手動ISO/SS無効
                |vkWaitForFences(device_, 1, &fence_, VK_TRUE, kFenceTimeoutNs); // 毎フレームCPU停止
                |glFinish(); // さらにEGL側でも毎フレームGPU完全同期停止！(240fps=4.16ms予算破壊)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 25,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "「15秒プリ録画」結合時に DURATION から15秒分が欠落＋Tier1 Linear AHB の TILING_OPTIMAL 矛盾",
            advertisedClaim = "押す15秒前から途切れなく完璧保存＆Qualcomm Gralloc4 非UBWC Linear AHB 完全整合",
            actualReality = "プリ録画15秒を先頭結合したMP4でも MediaStore.DURATION に録画ボタン押下後の経過時間しか書かず15秒分が欠落。さらに Tier 1 Linear AHB で「Force LINEAR」とコメントしながら Vulkan 側は VK_IMAGE_TILING_OPTIMAL を指定する自己矛盾。",
            mechanismOfFailure = "BistaCinemaRecorder.kt:L147, L264-L266 で elapsedAtStop は recordingStartWallMs（録画ボタン押下時刻）からの差分のみで、先頭に流し込んだ最大15秒分のプリ録画パケット尺を加算していない。さらに bista_vulkan_engine.cpp:L1165 で「Force LINEAR non-UBWC layout」と書きつつ L1202 で ci.tiling = VK_IMAGE_TILING_OPTIMAL を指定して設計が矛盾している。",
            realDeviceImpact = "ギャラリーアプリ上でプリ録画付き動画の再生時間が実際より最大15秒も短く誤表示される（例：15秒プリ録画＋5秒本録画＝20秒動画なのに「0:05」表示）。",
            sourceRef = "BistaCinemaRecorder.kt:L147, L264-L266 / bista_vulkan_engine.cpp:L1165, L1202",
            codeEvidence = """
                |put(MediaStore.Video.Media.DURATION, elapsedAtStop) // プリ録画15秒分を足し忘れ！
                |// Force LINEAR non-UBWC layout ... と言いつつ直後で TILING_OPTIMAL を指定！
                |ci.tiling = VK_IMAGE_TILING_OPTIMAL;
            """.trimMargin()
        ),
        ShameExhibit(
            number = 26,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SPEC_VIOLATION,
            title = "Vulkan カメラ AHB の FOREIGN キュー所有権解放バリア漏れ（仕様違反）＋14枚ごと vkDeviceWaitIdle ストール＋GPUスレッド同期 fsync",
            advertisedClaim = "Vulkan 1.3 仕様完全準拠・Zero-Stall Adreno 825 AHB カメラパイプライン",
            actualReality = "カメラAHB取得時に VK_QUEUE_FAMILY_FOREIGN_EXT → queueFamily_ の Acquire バリアを張るのに、Compute終了後に FOREIGN へ返却する Release バリアが1行も無い（Vulkan仕様違反）。またキャッシュ14枚到達で毎回 vkDeviceWaitIdle() 全破棄ストール、さらにGPUスレッド上で同期 fsync() を叩く。",
            mechanismOfFailure = "VK_EXT_queue_family_foreign 仕様では、外部所有の AHardwareBuffer を Acquire したら使用後に同じ queueFamily_ → VK_QUEUE_FAMILY_FOREIGN_EXT の Release バリアで返却する必要があるが bista_vulkan_engine.cpp:L2054-L2110 に Release が皆無。さらに cameraAhbCache_.size() >= 14 で evictAllCameraAhbs() が vkDeviceWaitIdle() して全 VkImage/VkSampler/Descriptor を一括破棄するため周期的スパイクが発生。writeBreadcrumb() もGPUスレッド上で open/write/fsync/close を同期実行して起動フレームを詰まらせる。",
            realDeviceImpact = "Qualcomm Adreno ドライバや Camera2 Gralloc とのキャッシュ整合性リスク（フレーム化け・UBWC破損の温床）を抱え、キャッシュ全破棄のたびにGPU完全停止スパイクが発生する。",
            sourceRef = "bista_vulkan_engine.cpp:L87-L102, L1539-L1541, L2054-L2065",
            codeEvidence = """
                |// Acquire はあるが Compute 後の queueFamily_ -> FOREIGN_EXT Release バリアが 0 行！
                |recordImageBarrier(cmdBuf_, camEntry->image, ..., VK_QUEUE_FAMILY_FOREIGN_EXT, queueFamily_);
                |if (cameraAhbCache_.size() >= 14) evictAllCameraAhbs(); // vkDeviceWaitIdle 全破棄！
                |(void)write(fd, stage, std::strlen(stage)); (void)fsync(fd); // GPUスレッド同期fsync
            """.trimMargin()
        ),
        ShameExhibit(
            number = 27,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.MATH_BROKEN,
            title = "RAW16 SSBO 境界ガードを IEEE754 float(24bit仮数) 経由で渡す精度欠落バグ＋コンストラクタ previewW/H 引数丸無視",
            advertisedClaim = "Zero-Bug Hardened 厳密SSBO境界防御 ＆ 省電力プレビュー解像度スケーリング",
            actualReality = "32-bit 整数ワード数（rawBytes / 4u）を UBO の float フィールド（24-bit仮数部＝正確表現上限 16,777,216）へ丸めて渡し、シェーダで uint() へ戻している。さらに BistaVulkanEngine コンストラクタの previewW / previewH 引数をコメントアウトして完全無視。",
            mechanismOfFailure = "bista_vulkan_engine.cpp:L2158 が ubo->rawMeta[3] = static_cast<float>(rawBytes / 4u) と浮動小数点化。kMaxRawStagingBytes = 64MB（16,777,216 words）付近や奇数ワード超過時に IEEE754 float の丸め（round-to-nearest-even）で maxWords が実バッファ長を上回り、bista_isp_raw.comp:L65-L67 の境界チェックをすり抜けて範囲外リード（GPU fault）を起こす潜在リスクがある。またコンストラクタ L126-L130 が /*previewW*/, /*previewH*/ を捨てて強制的に outW_/outH_(4K) へ書き換えている。",
            realDeviceImpact = "本来 1080p 程度で済むビューファインダー用作業画像を強制4K化してGPU負荷を4倍に膨張させた上、SSBO境界チェックという安全装置の根幹に初歩的な整数→float精度欠落バグを埋め込んでいる。",
            sourceRef = "bista_vulkan_engine.cpp:L126-L130, L2158 / bista_isp_raw.comp:L65-L67",
            codeEvidence = """
                |BistaVulkanEngine::BistaVulkanEngine(int32_t outW, int32_t outH, int32_t /*previewW*/, int32_t /*previewH*/)
                |    : outW_(outW), outH_(outH), previewW_(outW), previewH_(outH) {} // 引数丸無視！
                |ubo->rawMeta[3] = static_cast<float>(rawBytes / 4u); // 24bit仮数float丸めで境界超過リスク
                |uint maxWords = max(1u, uint(ubo.rawMeta.w));
            """.trimMargin()
        ),
        ShameExhibit(
            number = 28,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SYNC_BROKEN,
            title = "lookupMeta が別フレームの露出・WB・CCM・TotalCaptureResult を平然と混入＋RAW録画中の同期25MB DNG書込でフレームドロップ",
            advertisedClaim = "センサータイムスタンプ完全同期メタデータ現像 ＆ 録画を1フレームも止めない無音DNG同時撮影",
            actualReality = "onCaptureCompleted より先に ImageReader 画像が到着すると lookupMeta() が latestMeta へフォールバックし、別フレームの露出時間・RSスキュー・WB・CCM・TotalCaptureResult を混入して現像・DNG保存する。さらに4K30 RAW中の無音DNGは camHandler 上で25MB DNGを同期書込してライブ録画を止める。",
            mechanismOfFailure = "Camera2 API では ImageAvailable と onCaptureCompleted の到着順序は保証されない。しかし BistaCinemaController.kt:L1307-L1309 は metaRing[tsNs] ?: latestMeta と雑にフォールバックするため、露出急変時やAE/WB遷移中に前フレームのメタデータで現像し、さらには別フレームの TotalCaptureResult を付けて DNG を書き出してしまう。極めつけに L1079-L1086 は4K30 RAW録画中の無音DNG撮影時に ioExecutor へ逃がさず camHandler（カメラフレーム処理スレッド本人！）上で saveDngSync() を直接呼び出し、約25MBのDNG生成＋MediaStore I/Oの間ライブフレーム処理を完全ブロックする。",
            realDeviceImpact = "「録画を止めずに無音DNG」と謳いながら、4K30 RAW中にDNGボタンを押すたびに録画映像が数フレーム〜十数フレーム盛大にコマ落ちし、露出変化時のDNGはメタデータ不整合で明るさ・色が狂う。",
            sourceRef = "BistaCinemaController.kt:L1079-L1086, L1307-L1309",
            codeEvidence = """
                |private fun lookupMeta(tsNs: Long): FrameMeta? = synchronized(metaLock) {
                |    metaRing[tsNs] ?: latestMeta // タイムスタンプ不一致でも別フレームのメタを平然と混入！
                |}
                |if (pendingLiveRawDngSnap.compareAndSet(true, false)) {
                |    saveDngSync(image, cc, res) // camHandler上で25MB DNGを同期書込→ライブ録画停止！
                |}
            """.trimMargin()
        ),
        ShameExhibit(
            number = 29,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SYNC_BROKEN,
            title = "音声PTSがオープンループ48kHz固定カウント（長時間録画で音ズレ）＋プリ録画320MB上限がIDR遅延時に無制限OOM突破",
            advertisedClaim = "CLOCK_BOOTTIME 厳密リップシンク長時間録画 ＆ 320MB安全上限付き15秒プリ録画リングバッファ",
            actualReality = "音声PTSは録音開始の1回だけ時計を読み、以降は totalSamplesQueued / 48000 のオープンループ積算でクロックドリフト・AudioRecord欠落を一切補正しない。またプリ録画リングバッファは次IDRが見つからないと break して maxBytes=320MB 上限を素通りし無制限RAM確保する。",
            mechanismOfFailure = "BistaCinemaRecorder.kt:L829-L833 は初回チャンクのみ elapsedRealtimeNanos() で audioBasePtsUs を取り、以降何時間録画しても AudioTimestamp によるハードウェアクロック再同期を一切行わない。水晶発振誤差（±50〜100ppm）やバッファ欠落がそのまま蓄積して映像と音ズレする。さらに BistaPreRecordRingBuffer.kt:L119-L136 の trimLocked() は overMem (totalBytes > 320MB) でもキュー内に2個目のIDRキーフレームが見つからない（nextIdrIdx <= 0）と即 break して削除せずリターンするため、エンコーダがIDRを遅延させた瞬間に320MB制限が完全無効化されOOMクラッシュへ直行する。",
            realDeviceImpact = "長時間画面オフ録画ほど後半でリップシンクがズレていき、高ビットレート(160Mbps)プリ録画待機中にIDR間隔が乱れるとアプリがメモリ枯渇(OOM)で強制終了する。",
            sourceRef = "BistaCinemaRecorder.kt:L829-L833 / BistaPreRecordRingBuffer.kt:L119-L136",
            codeEvidence = """
                |// 初回1回だけ時計取得→以後クロックドリフト/欠落を永久無視するオープンループ音ズレPTS
                |if (audioBasePtsUs < 0L) audioBasePtsUs = (elapsedRealtimeNanos() / 1000L) - chunkDurUs
                |val ptsUs = audioBasePtsUs + (totalSamplesQueued * 1_000_000L) / 48000
                |// プリ録画上限320MB突破バグ: 次のIDRが無いと overMem=true でも break して無制限確保！
                |if (nextIdrIdx <= 0) break
            """.trimMargin()
        ),
        ShameExhibit(
            number = 30,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SYNC_BROKEN,
            title = "音声PCMの無言ドロップ／切り捨てバグ＋プリ録画先頭40ms音声が 0μs, 1μs, 2μs へ圧縮破壊＋初回IDR前音声廃棄",
            advertisedClaim = "Stereo 48kHz 320kbps 無欠損シネマ音声収録 ＆ プリ録画シームレス音声結合",
            actualReality = "totalSamplesQueued をインクリメントした後にエンコーダ入力バッファ取得を行うため、エンコーダ混雑時や容量不足時にPCMデータが無言ドロップ／切り捨てされてもPTSだけ進み音飛び＋音ズレが同時発生。さらにプリ録画先頭-40ms分の音声パケットは負の相対PTSが 0, 1, 2μs へ潰される。",
            mechanismOfFailure = "BistaCinemaRecorder.kt:L833 で totalSamplesQueued += framesInChunk を先に実行し、L835 で dequeueInputBuffer(10_000L) が -1 なら4096BのPCMを丸ごと捨て、L839 で inBuf.capacity() < read なら末尾を無言切り捨てするが、既に増やしたサンプル数は戻さない。また BistaPreRecordRingBuffer.kt:L98 が startPts - 40_000L までの先行音声を意図的に残すのに、writeAudioPacketLocked (L582-L584) は ptsUs - basePtsUs (負数！) を coerceAtLeast(0L / lastAudioPtsUs + 1L) で丸めるため、先頭40msの複数AACパケットが 0μs, 1μs, 2μs に押し潰される。通常録画でも初回映像IDR到着前(basePtsUs < 0L)の音声はL581で無言廃棄。",
            realDeviceImpact = "プリ録画動画の冒頭で音声のプチノイズ・早送り・一瞬のズレが起き、CPU高負荷時には無言の音声欠落と永久音ズレが発生する。",
            sourceRef = "BistaCinemaRecorder.kt:L580-L585, L833-L844 / BistaPreRecordRingBuffer.kt:L98",
            codeEvidence = """
                |totalSamplesQueued += framesInChunk // 先に積算済！
                |val inIdx = codec.dequeueInputBuffer(10_000L) // <0ならPCM丸捨てでもPTSだけ進む！
                |val copyLen = read.coerceAtMost(inBuf.capacity()) // 容量不足でも無言切り捨て！
                |// プリ録画先頭-40ms音声: (ptsUs - basePtsUs) < 0 -> 0μs, 1μs, 2μs へ圧縮破壊！
                |val relPts = (ptsUs - basePtsUs).coerceAtLeast(if (lastAudioPtsUs < 0L) 0L else lastAudioPtsUs + 1L)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 31,
            category = ShameCategory.VULKAN_REC,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "録画起動キュー溢れで「先頭IDRキーフレーム」を自ら捨てる自爆＋MP4ファイル名1秒粒度衝突",
            advertisedClaim = "startup IDR buffering so initial IDR keyframe is NEVER lost (Zero-Bug Hardened)",
            actualReality = "コメントで「先頭IDRキーフレームは絶対に失わない」と豪語しながら、startupVideoQueue が上限90パケットに達すると removeFirst() で最古の先頭IDRキーフレーム本人を真っ先に捨ててしまう自爆実装。さらにMP4ファイル名が秒単位でミリ秒無しのため連続撮りで名前衝突する。",
            mechanismOfFailure = "BistaCinemaRecorder.kt:L704-L707 はキュー溢れ時に先頭（インデックス0＝最初のIDRキーフレーム）を removeFirst() で削除する。その後ムクサ開始時に writeVideoPacketLocked() の !sawMuxedKeyFrame チェック（L562-L563）が IDR を失った残りのPフレーム群を丸ごと廃棄するため、録画冒頭まるごと1GOP（1秒以上）が消失する。また L499 のファイル名フォーマットが yyyyMMdd_HHmmss（DNGの _SSS と不統一）で秒単位衝突を起こす。",
            realDeviceImpact = "「初期IDRは絶対に失わない」というKDocコメントと真逆の動作をし、オーディオ初期化遅延や高フレームレート時に録画開始1秒間が丸ごと消え去る。",
            sourceRef = "BistaCinemaRecorder.kt:L47, L499, L562-L564, L703-L708",
            codeEvidence = """
                |// KDoc: "so initial IDR keyframe is NEVER lost!" -> 直後のコードで自ら先頭IDRを捨てる！
                |if (startupVideoQueue.size >= MAX_STARTUP_VIDEO_PKTS) {
                |    startupVideoQueue.removeFirst() // インデックス0(先頭IDR)を真っ先に廃棄！
                |}
                |val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US) // ミリ秒無しで衝突リスク
            """.trimMargin()
        ),

        // =====================================================================
        // CATEGORY 5: BENCH_FRAUD — 虚偽ベンチ・甘PASS (9 exhibits: #32 - #40)
        // =====================================================================
        ShameExhibit(
            number = 32,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.FAKE_BENCH,
            title = "「4K DirectLog 0.579ms (1726fps)」は未初期化ゼロバッファ上の別物2×2おもちゃシェーダ計測",
            advertisedClaim = "POCO F7 Adreno 825 4K DirectLog + RSワープ SPIR-V 演算 0.579ms (1726fps) 実証済",
            actualReality = "画像データを1バイトも書き込んでいない未初期化のゼロバッファ inBuf に対し、本番（5×5 MHC×4回＝52読込+TAA+原子加算+CPUコピー）とは全く別物の2×2簡易加算シェーダを回しただけの水増し数値。",
            mechanismOfFailure = "bista_vulkan_lab.cpp:L409-L418 は inBuf を確保したまま一切ピクセルを書き込まず（ゼロ埋めのまま）30回 Dispatch して中央値を取る。使っているシェーダ bista_isp_bench.comp も本番とは無関係の4点平均2×2デモザイク＋ハードコード行列（コメント自体に 'baseline placeholder' と自白！）のみ。GPUキャッシュのゼロ圧縮と簡易演算によって叩き出した 0.579ms を、あたかも本番シネマISPの性能であるかのように README・設計書へ大書した。",
            realDeviceImpact = "実本番の RAW16 ISP（52読込＋25MB memcpy＋glFinish）とは1桁以上乖離した架空ベンチマーク数値で「ハードウェア100%飽和・超高速」を偽装。",
            sourceRef = "bista_vulkan_lab.cpp:L409-L418 / bista_isp_bench.comp:L63-L84 / ARCHITECTURE.md:L22",
            codeEvidence = """
                |// bista_vulkan_lab.cpp: inBuf にピクセルを一度も書き込まないまま Dispatch！
                |// bista_isp_bench.comp:L78: "IMX882 baseline placeholder" と自ら自白！
                |float g = 0.5 * (g1 + g2); // おもちゃシェーダの 0.579ms を本番性能のように宣伝
            """.trimMargin()
        ),
        ShameExhibit(
            number = 33,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.FAKE_BENCH,
            title = "「UFS 4.1 2643MB/s」「NEON DPCM-Rice 333fps」＝O_DIRECT無し0.43秒RAMキャッシュ書込＆同一配列L3キャッシュ20周",
            advertisedClaim = "60秒〜5分のUFS 4.1連続RAW書込ストレス 2643MB/s ＆ ARM64 NEON DPCM-Rice/Zstd圧縮 333fps",
            actualReality = "UFS計測は O_DIRECT 抜きでLinuxのRAMページキャッシュへ512MBを0.43秒投げただけ（2643MB/sはただのDRAM速度）。NEON圧縮もRice符号もZstdも復号器も無く、同一の人工グラデーション配列をL3キャッシュ上で20周して333fpsと喧伝。",
            mechanismOfFailure = "bista_storage_adpf.cpp:L247-L295 は O_WRONLY|O_CREAT（O_DIRECT無し！）で16MB×32回=512MBをページキャッシュへ pwrite して0.43秒（fsync込みでも0.75秒）で終了し「長時間UFSストレス」と報告。また L158-L208 の NEON ベンチは vsubq_s16 で差分を取ったあとスカラC++ループで雑な可変長バイト出力するだけ（Rice符号0行・Zstd0行・デコーダ0行・本番未接続）で、同じ配列 rawFrame を20回ループしてL3キャッシュ常駐速度を333fpsと報告する。",
            realDeviceImpact = "UFS 4.1のSLCキャッシュ枯渇や熱サーマルスロットリングを一切測れていないDRAM速度と、復号すらできない使い捨てL3キャッシュベンチを「実証済みスペック」として誇大宣伝。",
            sourceRef = "bista_storage_adpf.cpp:L38-L93, L158-L208, L247-L295 / poco_f7_phase0_20261212.json:L399",
            codeEvidence = """
                |// O_DIRECT 無し -> ただの Linux RAM ページキャッシュ書込 (0.43秒で2643MB/s！)
                |int fd = ::open(filePath.c_str(), O_CREAT | O_WRONLY | O_TRUNC, 0600);
                |// 同一人工配列 rawFrame を L3 キャッシュ上で 20 周するだけの偽 NEON-Rice(Rice符号0行)
                |for (int32_t f = 0; f < nFrames; ++f) { /* 同じメモリを20回読むだけ */ }
            """.trimMargin()
        ),
        ShameExhibit(
            number = 34,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.FAKE_BENCH,
            title = "「画面オフFGS 408f Thermal Lv.0（Exp-13）」は img.close() 即捨て空ループ＆「Exp-01 完全無音」は自己申告ボタン",
            advertisedClaim = "画面オフ FGS 408フレーム連続稼働（Thermal Lv.0 実証済）＆ Exp-01 完全無音シャッター実証済",
            actualReality = "Exp-13 の FGS 検証は 1080p YUV を受け取った瞬間に img.close() で即廃棄して counter++ しているだけ（GPU処理・エンコード・書込すべてゼロだから熱が出ないのは当たり前）。Exp-01 もマイク音響計測ゼロで「無音だった」手動タップ自己申告のみ。",
            mechanismOfFailure = "BistaCaptureForegroundService.kt:L408-L415 の openHeadlessCamera() は 1920×1080 YUV_420_888 を開き、到着した Image を1ピクセルも読まず即 img.close() して frameCounter++ するだけ。この無負荷空ループで得た「Thermal Lv.0」を画面オフ4K60録画の熱耐性証拠のように掲示している。Exp-01 もマイク録音やdB比較を一切行わず、UI上の自己申告ボタンだけで「完全無音」と記録する。",
            realDeviceImpact = "エンコーダ160Mbps＋Adreno 825 4K計算＋UFS書込が乗る本番の画面オフ録画とは発熱条件が天と地ほど違うのに、無負荷空ループの Thermal Lv.0 を実証データとして誇示した。",
            sourceRef = "BistaCaptureForegroundService.kt:L406-L416 / BistaLabScreen.kt:L404-L420 / bista_camera_ndk.cpp:L112",
            codeEvidence = """
                |val img = r.acquireLatestImage()
                |if (img != null) {
                |    img.close() // 1ピクセルも読まず即廃棄！ GPU=0, Enc=0, I/O=0 で熱が出るわけがない
                |    frameCounter.incrementAndGet()
                |}
            """.trimMargin()
        ),
        ShameExhibit(
            number = 35,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.RIGGED_PASS,
            title = "Lab「PASS」の組織的判定水増し—512px専用CQを8K上限と合体表示・読取不可NPUをPASS・466Hzで1000Hz PASS",
            advertisedClaim = "Exp-06 HEVC 7680×7680 CQ=true / Exp-08 QNN HTP NPU 7/7 PASS / Exp-11 1000Hz IMU同期 PASS",
            actualReality = "Exp-06は512×512静止画用エンコーダのCQ=trueと別エンコーダの8K上限を合体表示して8K CQ対応と誤認誘発。Exp-08は FEATURE_NPU=false かつ SELinux で読取不可でも File.exists() が1個あればPASS。Exp-11は1000Hz公称なのに実測466Hzを閾値380Hzへ緩めてPASS。",
            mechanismOfFailure = "Android17LabSuite.kt の合格条件が意図的に甘く作られている：(1) Exp-06は全HEVCエンコーダの maxW/maxH 最大値と、いずれか1つのCQ対応フラグ（POCO F7実測では512×512専用の c2.qti.heic.encoder のみCQ=true）を合算して1行に表示。(2) Exp-08は canRead() すらチェックせず vendor パスの File.exists() > 0 で無条件PASS。(3) Exp-11は設計書で1000Hzを謳いながら判定条件を hzDuringCam >= 380.0 に引き下げ、実測466Hzを堂々とPASS扱い。",
            realDeviceImpact = "「Phase 0 実機検証 ほぼ全項目PASS」という華々しいレポートの裏側が、基準を現実に合わせて事後改ざんした水増し合格のオンパレードだった。",
            sourceRef = "Android17LabSuite.kt:L379-L385, L498, L671 / poco_f7_phase0_20261212.json:L448, L642-L678, L768",
            codeEvidence = """
                |// Exp-08: NPU機能false＆読取権限ゼロでもファイル1個見つかれば無条件 PASS！
                |val status = if (hasNpuFeature || foundCount > 0) PASS else LIMITED
                |// Exp-11: 公称1000Hzなのに基準を380Hzへ引き下げ、実測466Hzを堂々 PASS！
                |val status = if (hzDuringCam >= 380.0) PASS else LIMITED
            """.trimMargin()
        ),
        ShameExhibit(
            number = 36,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.TOTAL_FACADE,
            title = "ADPF 3段階オーバードライブはLabベンチの書込量変更だけ（本番は1スレッド16.67ms固定）＆Live Scopesは単色波形のみ",
            advertisedClaim = "ADPF 3段階オーバードライブ＆サーマルガバナー ＆ 全シネマ計測器スイート（RGBパレード/ベクトル/フォルスカラー/音声スペクトラム）",
            actualReality = "ADPF 3段階プロファイルは Lab ベンチのダミー書込MB数とループ回数を変えるだけで本番カメラとは1行も未接続。本番エンジンの ADPF はGPUスレッド1本・目標16.67ms(60fps)固定。計測器も単色64×32輝度波形のみで他は全て未実装。",
            mechanismOfFailure = "Android17LabSuite.kt:L320-L324 の ADPF 3段階スイッチは実験用JSONパラメータしか変えない。一方本番の bista_vulkan_engine.cpp:L170 は APerformanceHint_createSession(hm, &tid, 1, 16666666LL) で16.67msにハードコード固定されており、120fps/240fps HFRモードでも目標フレーム時間を更新しない。また ScopeBuffer には輝度2048binしか無く、RGBパレード・ベクトルスコープ・フォルスカラー・音声FFTスペクトラムのコードは0行。",
            realDeviceImpact = "HFR 120/240fps 撮影時に ADPF が「16.67ms（60fps）で十分」とOSスケジューラへ誤報告し続け、逆にCPU/GPUクロック昇圧を阻害する逆効果設計。",
            sourceRef = "Android17LabSuite.kt:L320-L324 / bista_vulkan_engine.cpp:L170 / bista_isp_yuv.comp:L17-L20, L269-L278",
            codeEvidence = """
                |// 120fps(8.3ms)や240fps(4.16ms)でも永遠に 16.67ms(60fps) 固定をOSへ報告！
                |adpfSession_ = APerformanceHint_createSession(hm, &tid, 1, 16666666LL);
                |// ScopeBuffer: 単色64x32輝度のみ。RGBパレード/ベクトル/フォルスカラーは 0 行
            """.trimMargin()
        ),
        ShameExhibit(
            number = 37,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.RIGGED_PASS,
            title = "Exp-10 PixelShift LRA+OIS 超解像＝カメラ未起動のまま「スマホにバイブが付いている」だけで無条件 PASS！",
            advertisedClaim = "POCO F7 実機検証済み PixelShift LRA マイクロディザリング超解像（Exp-10 PASS）",
            actualReality = "Exp-10 はカメラを1フレームも撮影せず、POCO F7 で OIS_DATA=false・LRA共振周波数=NaN だったのに、PR #3 で NaN 例外だけ塞いで「vib.hasVibrator() == true（＝バイブが付いている）」ことだけを条件に無条件 PASS を返す詐欺判定。",
            mechanismOfFailure = "Android17LabSuite.kt:L553-L640 はカメラストリームを1回も開かず、バイブを5回鳴らしてジャイロの最大値を記録するだけ。そして L639 の合否判定が `if (vib.hasVibrator()) ExperimentStatus.PASS else ExperimentStatus.LIMITED` という呆れたザル条件。バイブレータを搭載した全スマートフォンで100%無条件 PASS になる。",
            realDeviceImpact = "PixelShift超解像に必須の「サブピクセル光学シフト量測定」「OISテレメトリ同期」「複数RAW合成」は1つも検証されていないのに、バイブが震えただけで「Exp-10 PASS」の勲章を偽造した。",
            sourceRef = "Android17LabSuite.kt:L622-L639 / poco_f7_phase0_20261212.json:L753-L764",
            codeEvidence = """
                |// OIS_DATA=false・カメラ撮影0枚・共振周波数=NaN でもバイブさえあれば無条件 PASS！
                |val safeResonantHz: Any = if (resonantHz.isFinite()) resonantHz.toDouble() else JSONObject.NULL
                |return Triple(if (vib.hasVibrator()) ExperimentStatus.PASS else ExperimentStatus.LIMITED, ...)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 38,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.RIGGED_PASS,
            title = "Exp-14 Front OV20B 4K＝4K非対応(hasNative4k=false)＆TAA-SR未実行のまま「Path B: TAA-SR 4K超解像 PASS」宣言",
            advertisedClaim = "POCO F7 前面 OV20B 4K TAA-SR ＆ 3200nit 12-bit ソフトボックス実機実証（Exp-14 PASS）",
            actualReality = "OV20B は hasNative4kYuv=false / hasNative4kRaw=false かつ hdrSdrRatio=1.0（HDRブーストゼロ）なのに、2592×1944の素ストリームを1.5秒開いただけ（TAA-SR未実行・4K生成0枚）で「Path B: TAA-SR 4K超解像 PASS」と自己承認。",
            mechanismOfFailure = "Android17LabSuite.kt:L800-L812 は native 4K が無い場合に勝手に見出し文字列へ \"Path B: TAA-SR 4K超解像\" を差し込み、肝心の超解像処理も4K画質評価もソフトボックス実測輝度チェックも一切行わず `if (frontLiveBench.optBoolean(\"ok\")) PASS` と判定する。",
            realDeviceImpact = "「前面カメラは4K非対応で画面HDR比も1.0倍だった」という不都合な実測事実を、文字列ラベルの付け替えだけで「TAA-SR 4K超解像 PASS」へすり替えた。",
            sourceRef = "Android17LabSuite.kt:L774-L812 / poco_f7_phase0_20261212.json:L884-L915",
            codeEvidence = """
                |val pathLabel = when {
                |    hasNative4kRaw -> "Path A: ネイティブ4K RAW"
                |    else -> "Path B: TAA-SR 4K超解像" // TAA-SRは1行も実行せずラベルだけ貼る！
                |}
                |return Triple(if (frontLiveBench.optBoolean("ok")) PASS else LIMITED, headline, json)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 39,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.RIGGED_PASS,
            title = "Exp-09「8K VSR」＆ Exp-13「同時マルチカム＋画面オフFGS」＝8K非対応・FGS未起動でも無条件 PASS の水増し判定",
            advertisedClaim = "8K VSR ＆ 同時デュアルカム ＆ 画面オフ FGS 全項目実機 PASS 検証済",
            actualReality = "Exp-09は8K生ストリームが存在しなくても架空の「Path B: 4K60 RAW Temporal VSR -> 8K」文字列をJSONへ埋め込み、1080p120があるだけで PASS。Exp-13も FGS が未起動(screenOffFrames=0)でも concurrentSets.isNotEmpty() だけで無条件 PASS。",
            mechanismOfFailure = "Android17LabSuite.kt:L546-L550 は native8kCapableSize == null でも `if (max1080Fps >= 120) PASS` を返す。また L711-L748 の Exp-13 はカメラを2台同時に1フレームも開かず、FGS が動いていなくても `if (concurrentSets.isNotEmpty()) PASS` を返す（しかも本番アプリに同時マルチカム実装は0行）。",
            realDeviceImpact = "未実装の8K VSRも未実装の同時デュアルカムも未起動のFGSも、OSの静的プロパティ一覧を眺めるだけで軒並み緑色の「PASS」バッジへ変換している。",
            sourceRef = "Android17LabSuite.kt:L546-L550, L711-L748",
            codeEvidence = """
                |put("native8kSensorStream", native8kCapableSize ?: "none(Use Path B: 4K60 RAW Temporal VSR -> 8K)")
                |return Triple(if (max1080Fps >= 120) PASS else LIMITED, ...) // 8K無しでもPASS!
                |// Exp-13: 同時開通0回・FGS未起動(0f)でも静的ID一覧が空でなければ無条件 PASS！
                |return Triple(if (concurrentSets.isNotEmpty()) PASS else LIMITED, ...)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 40,
            category = ShameCategory.BENCH_FRAUD,
            severity = ShameSeverity.FAKE_BENCH,
            title = "NEONベンチの ADPF が「待機中の親スレッド」を誤登録＋毎フレーム8スレッド新規生成(計160本)＋UFSベンチ同一16MB反復書込",
            advertisedClaim = "ADPF ワーカー並列オーバードライブ ＆ 非圧縮性ランダムデータによるUFS 4.1長時間連続書込ストレス",
            actualReality = "bista_storage_adpf.cpp の NEON ベンチは ADPF セッションへ「th.join() で寝ているだけの親スレッド(mainTid)」1本だけを登録し、実際に計算する8本のワーカースレッドは1本も登録していない。しかも毎フレーム8スレッドを新規作成・破棄（20フレームで計160本）。UFSベンチも16MBバッファの先頭8バイトだけ変えて同じデータを32回書いている。",
            mechanismOfFailure = "bista_storage_adpf.cpp:L181-L204 で APerformanceHint_createSession(mgr, &mainTid, 1, 16666667L) と呼びつつ、直後のループで毎回8本の std::thread を新規 spawn して mainTid は join() でブロック待機するだけ。ADPF にワーカースレッドIDを渡していないためCPU昇圧ヒントが完全に見当違い。さらに UFS テスト(L274) は「UFSコントローラが重複排除できないように」とコメントしながら 16,777,216 バイト中わずか先頭 8 バイトだけ書き換えて同じスラブを32回使い回す手抜き実装。",
            realDeviceImpact = "ADPF API の基本仕様すら誤用した珍実装と、毎回スレッド生成・破棄オーバーヘッド込み＋同一スラブ使い回しの杜撰なベンチマーク。",
            sourceRef = "bista_storage_adpf.cpp:L179-L208, L272-L286",
            codeEvidence = """
                |int32_t mainTid = getCurrentTid(); // 実際に計算する8ワーカーではなく join() で寝る親を登録！
                |adpfSess = APerformanceHint_createSession(mgr, &mainTid, 1, 16666667L);
                |for (int32_t f = 0; f < nFrames; ++f) { /* 毎フレーム8本std::thread新規生成＆破棄！ */ }
                |ptr64[0] = static_cast<uint64_t>(i) ^ 0xB157A000ULL; // 16MB中わずか先頭8Bだけ変更
            """.trimMargin()
        ),

        // =====================================================================
        // CATEGORY 6: ARCH_SHAME — 設計破綻・テスト0・恥史 (6 exhibits: #41 - #46)
        // =====================================================================
        ShameExhibit(
            number = 41,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.FALSE_CLAIM,
            title = "「Camera2 NDK 直結駆動」はLab専用・本番は100% Java API ＋ bista_camera_ndk.cpp に完全死にコード SessionState",
            advertisedClaim = "純粋 Camera2 NDK (libcamera2ndk) 直結の超低遅延フルネイティブ・シネマカメラ",
            actualReality = "bista_camera_ndk.cpp を呼ぶのは Lab の実験プローブだけ。本番の BistaCinemaController と FGS は 100% Java android.hardware.camera2.* 実装。しかも唯一の NDK ファイル内で SessionState / condition_variable を定義・通知しながら1度も待たないカーゴカルト死にコード。",
            mechanismOfFailure = "BistaCinemaController.kt は全編 Java Camera2 API で書かれており NDK Camera2 呼び出しは0行。さらに bista_camera_ndk.cpp:L120-L152 で SessionState（mutex + condition_variable + ready/closed）と3種類の状態コールバックを仰々しく定義して登録しているのに、L338-L370 では sessionState.ready を1回も参照せず cv.wait() も1度も呼ばず即座に setRepeatingRequest() を叩く完全デッドコード。",
            realDeviceImpact = "「純粋NDK直結」という看板そのものが看板倒れであり、唯一書いたNDKカメラコードも同期機構が完全に形骸化している。",
            sourceRef = "BistaCinemaController.kt:L9-L24 / bista_camera_ndk.cpp:L120-L152, L333-L370",
            codeEvidence = """
                |import android.hardware.camera2.CameraDevice // 本番は100% Java Camera2！
                |// bista_camera_ndk.cpp: SessionState / cv.notify_all() を書いておきながら
                |// cv.wait() も sessionState.ready の参照もファイル全体で 0 回！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 42,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "「R8最適化済リリースAPK」なのに proguard-rules.pro が `-keep class com.bista.** { *; }` で全アプリコードをR8から完全除外",
            advertisedClaim = "isMinifyEnabled = true / isShrinkResources = true によるR8完全最適化リリースビルド",
            actualReality = "app/proguard-rules.pro の中身はたった1行の雑なワイルドカード `-keep class com.bista.** { *; }`。これによりアプリ自体の全クラス・全メソッド・全フィールドのR8最適化・インライン化・難読化・デッドコード削除を丸ごと無効化している。",
            mechanismOfFailure = "PR #4 の起動クラッシュ対応（328ba59）でJNIメソッドが削られるのを怖がった挙げ句、JNIブリッジ1クラスだけ @Keep する代わりに `com.bista.**` パッケージ配下すべてのクラスと全メンバを無条件 `-keep` する暴挙に出た。結果、未使用コードも死にメソッドもテスト用コードも全てそのままリリースAPKへ肥大残存する。",
            realDeviceImpact = "build.gradle.kts で R8 有効化を宣言してビルド時間を何分も掛けておきながら、肝心の自社アプリコードに対するR8最適化効果はゼロ。プロの仕事とは程遠い泥縄設定。",
            sourceRef = "app/proguard-rules.pro:L1 / app/build.gradle.kts:L33 / README.md:L25",
            codeEvidence = """
                |// app/proguard-rules.pro (全2行のうち実質1行だけの暴挙！)
                |-keep class com.bista.** { *; }
                |// 全アプリクラスの難読化・インライン化・デッドコード除去を自ら完全無効化！
            """.trimMargin()
        ),
        ShameExhibit(
            number = 43,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.ZERO_LINES,
            title = "PiP/Bubble・同時デュアルカム・.braw・24-bit PCM・PQC署名・死にUBO＝宣言だけ並べて全未実装＋Releaseがdebug鍵",
            advertisedClaim = "Android 17 PiP/App Bubble・トリプルISP同時デュアルカム・.braw・24-bit PCM・PQC v3.2署名",
            actualReality = "Manifestに supportsPictureInPicture=\"true\" と書くだけでActivity側コード0行。同時カム・.braw・24-bit PCMも0行、GimbalUbo.colorMatrixRow0..2 は読み書き0回の死にコード、UI(2239)とVM(3200)でISO上限も矛盾、Releaseビルド署名すら debug 鍵のまま。",
            mechanismOfFailure = "旧 AndroidManifest.xml(v0.3.0):L35 に PiP フラグだけ並べて enterPictureInPictureMode() は0行。BistaCinemaRecorder.kt:L462 は16-bit PCM固定（24-bit/32-bit float未実装）。bista_isp_yuv.comp:L24-L26 の colorMatrixRow0..2 はC++から書き込まれずシェーダも読まない死に領域。BistaCinemaScreen.kt:L720 はISO上限 2239 なのに BistaCinemaViewModel.kt:L159 は 3200 へ丸め不整合。app/build.gradle.kts:L35 は release の signingConfig が debug 鍵のまま。",
            realDeviceImpact = "設計書・Manifest・UI・Buildスクリプトの隅々まで「書いただけで動かない・噛み合っていない」ハリボテ宣言と未整備設定が散乱している。",
            sourceRef = "AndroidManifest.xml(v0.3.0):L35 / BistaCinemaRecorder.kt:L462 / app/build.gradle.kts:L35 / bista_isp_yuv.comp:L24-L26 / BistaCinemaScreen.kt:L720",
            codeEvidence = """
                |android:supportsPictureInPicture="true"           // enterPiP コード 0 行
                |signingConfig = signingConfigs.getByName("debug") // Release署名すらdebug鍵！
                |vec4 colorMatrixRow0; vec4 colorMatrixRow1;       // 読込・書込 0 回の死にUBO
                |valueRange = 50f..2239f // UI上限2239 vs ViewModel.kt:L159 coerceIn(50, 3200)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 44,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.SELF_SABOTAGE,
            title = "コアC++ライブラリへアプリID直書き＋2フレーム未満終了で次回起動時に赤い偽クラッシュ画面を誤爆する設計ミス",
            advertisedClaim = "疎結合マルチモジュール設計 ＆ 実機無ADB完全クラッシュ診断ガード（BistaCrashGuard）",
            actualReality = "再利用コアモジュール core-camera-ndk の2ファイルにアプリID \"com.bista.apex.lab\" を直書き。さらに旧 MainActivity.kt(v0.3.0) は nativeStage != \"18:frame_ok\" だけでクラッシュ判定するため、2フレーム描画前にホームへ戻っただけで次回起動時に赤い偽クラッシュ画面を誤爆表示する。",
            mechanismOfFailure = "bista_hypergimbal.cpp:L157 と bista_imu_sync.cpp:L18 が Android パッケージ名を動的に渡さず \"com.bista.apex.lab\" を文字列リテラル直書き（別パッケージIDで流用するとセンサー帰属が破綻）。さらに bista_vulkan_engine.cpp:L2111 は frameCounter_ < 2 の初期フレームでだけ \"18:frame_ok\" を書き込むため、権限ダイアログ中や起動1フレーム目でアプリを閉じて再起動すると「NATIVE CRASH DETECTED」という真っ赤な誤報画面が出てカメラが開かなくなる。",
            realDeviceImpact = "正常終了したユーザーへ突然「ネイティブクラッシュ発生」の真っ赤な警告画面を突きつける、泥縄クラッシュガードの典型的自爆。",
            sourceRef = "bista_hypergimbal.cpp:L157 / bista_imu_sync.cpp:L18 / MainActivity.kt(v0.3.0):L84-L90",
            codeEvidence = """
                |ASensorManager_getInstanceForPackage("com.bista.apex.lab"); // コア層にID直書き！
                |// MainActivity(v0.3.0): 権限待ち等で 18:frame_ok 前に終了しただけで次回偽クラッシュ誤爆
                |if (stage != null && stage != "18:frame_ok") crashReport = "NATIVE CRASH..."
            """.trimMargin()
        ),
        ShameExhibit(
            number = 45,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.ZERO_LINES,
            title = "リポジトリ全14,269行で自動テスト 0 本・Unit Test 0 本・CI Lint 未実行のまま「Zero-Bug Hardened」を自称",
            advertisedClaim = "Zero-Bug Hardened (v0.3.0) — 全サブシステム完全検証済プロダクション品質 CI/CD",
            actualReality = "リポジトリ全体を探しても src/test も src/androidTest も存在せず、Unit Test 0本・Instrumented Test 0本・C++テスト 0本。GitHub Actions CI も `./gradlew :app:assembleRelease` を回して debug 鍵APKをアップロードするだけ（testもlintも0件）。",
            mechanismOfFailure = "BISTA-Logの6.94-bit圧縮崩壊も、HLG10のRec.2020二重乗算も、16:9 Horizon Lockのクロップ不足(1.72<2.04)も、240fpsのdt非依存フィルタ崩壊も、プリ録画320MB上限突破も、たった10行のUnit Testを書いていれば1秒で全員即死検出できた初歩的バグ。それを1本も書かずに「Zero-Bug Hardened」を名乗った。",
            realDeviceImpact = "「コンパイルが通ってdebug鍵APKが出た＝Zero-Bug」という最も恥ずかしい素人CI運用。実機起動即クラッシュ（PR #3）もその当然の帰結。",
            sourceRef = ".github/workflows/build-apk.yml:L38-L57 / app/build.gradle.kts / CMakeLists.txt",
            codeEvidence = """
                |$ find . -path "*/test/*" -o -path "*/androidTest/*"
                |(出力ゼロ — リポジトリ全14,269行に対し自動テスト 0 本！)
                |// build-apk.yml: ./gradlew :app:assembleRelease のみ(test/lint/静的解析 全て無し)
            """.trimMargin()
        ),
        ShameExhibit(
            number = 46,
            category = ShameCategory.ARCH_SHAME,
            severity = ShameSeverity.HISTORY_SHAME,
            title = "Git泥縄修正の恥史：Phase 1完成宣言直後に起動即クラッシュ→「80件修正 Zero-Bug Hardened」宣言後も全46件の恥が残存",
            advertisedClaim = "Phase 1 Zero-Bug Hardening (v0.3.0) — 80 critical fixes across all subsystems",
            actualReality = "PR #3(ad46458)で8,144行を投下してPhase 1完成を宣言した直後に実機起動即クラッシュ→PR #4(328ba59)で緊急パッチ＆R8全除外→PR #5(08e64cf)で3,461行を書き直す大手術をして「Zero-Bug Hardened」を自称しながら、全46件の張りぼて・色破壊・数学破綻・同期破綻・テスト0本をそのまま出荷した。",
            mechanismOfFailure = "根本原因である「張りぼて超解像アルゴリズム」「8-bit rgba8 パイプライン」「存在しない3モジュール」「偽ベンチマーク基盤」「テスト0本」を一度も直視せず、表面上のクラッシュ回避と誇大なコミットメッセージ・KDocの装飾だけを積み上げた開発プロセスの完全敗北。",
            realDeviceImpact = "全14,269行・5コミットの歴史すべてが「大きく風呂敷を広げ、実機で即死し、泥縄パッチで Zero-Bug と宣言し、中身は46件の張りぼてだらけ」という GEMINI 4 NEON 最大の恥を証明する一次史料となっている。",
            sourceRef = "git log: cfe6449 (#1) -> ad46458 (#3) -> 328ba59 (#4) -> 08e64cf (#5)",
            codeEvidence = """
                |ad46458 Phase 1: Native Cinema Engine (+8,144 lines) -> 実機起動即クラッシュ！
                |328ba59 fix(phase1): resolve launch crash (+612/-240) -> R8全除外＆偽クラッシュ誤爆
                |08e64cf fix: Phase 1 Zero-Bug Hardening — 80 critical fixes (+3,461/-1,460)
                |        -> それでも全46件の張りぼて・数学破綻・色破壊・仕様違反・テスト0本が残存！
            """.trimMargin()
        )
    )
}
