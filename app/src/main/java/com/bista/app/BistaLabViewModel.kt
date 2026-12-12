package com.bista.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bista.fgs.BistaCaptureForegroundService
import com.bista.fgs.BistaMediaProcessingService
import com.bista.fgs.FgsCaptureTelemetry
import com.bista.fgs.MediaProcessingStatus
import com.bista.lab.Android17LabSuite
import com.bista.lab.ExperimentCategory
import com.bista.lab.ExperimentId
import com.bista.lab.ExperimentResult
import com.bista.lab.ExperimentStatus
import com.bista.lab.LabReportExporter
import com.bista.lab.PerformanceProfile
import com.bista.lab.SilentAuditMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LabUiState(
    val results: Map<ExperimentId, ExperimentResult> = ExperimentId.entries.associateWith { ExperimentResult(it) },
    val isSuiteRunning: Boolean = false,
    val activeExperiment: ExperimentId? = null,
    val selectedCategory: ExperimentCategory? = null,
    val performanceProfile: PerformanceProfile = PerformanceProfile.OVERDRIVE,
    val silentAudit: SilentAuditMark = SilentAuditMark.UNVERIFIED,
    val lastSilentShotSummary: String = "未撮影（タップして無音NDKシャッターを実機テスト）",
    val exportStatus: String? = null,
    val lastExportUri: Uri? = null,
    val softboxActive: Boolean = false,
    val softboxKelvin: Int = 5200,
    val deviceHeader: String = "${Build.BRAND.uppercase()} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT_FULL})",
    val thermalStatus: Int = 0
)

class BistaLabViewModel(application: Application) : AndroidViewModel(application) {

    private val suite = Android17LabSuite(application)
    private val powerManager = application.getSystemService(PowerManager::class.java)

    private val _uiState = MutableStateFlow(LabUiState(thermalStatus = powerManager.currentThermalStatus))
    val uiState: StateFlow<LabUiState> = _uiState.asStateFlow()

    val fgsTelemetry: StateFlow<FgsCaptureTelemetry> = BistaCaptureForegroundService.telemetry
    val mediaProcStatus: StateFlow<MediaProcessingStatus> = BistaMediaProcessingService.status

    private var runJob: Job? = null

    fun setCategory(category: ExperimentCategory?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun setProfile(profile: PerformanceProfile) {
        _uiState.update { it.copy(performanceProfile = profile) }
    }

    fun setSilentAudit(mark: SilentAuditMark) {
        _uiState.update { it.copy(silentAudit = mark) }
    }

    fun toggleSoftbox(active: Boolean) {
        _uiState.update { it.copy(softboxActive = active) }
    }

    fun setSoftboxKelvin(kelvin: Int) {
        _uiState.update { it.copy(softboxKelvin = kelvin) }
    }

    fun runFullSuite() {
        if (_uiState.value.isSuiteRunning) return
        // Stop FGS camera if running to avoid camera contention during Camera2 NDK experiments
        if (fgsTelemetry.value.isRunning) {
            stopBackgroundCaptureFgs()
        }
        runJob = viewModelScope.launch {
            _uiState.update { it.copy(isSuiteRunning = true, exportStatus = null) }
            val profile = _uiState.value.performanceProfile
            for (exp in ExperimentId.entries) {
                executeSingleInternal(exp, profile)
            }
            _uiState.update {
                it.copy(
                    isSuiteRunning = false,
                    activeExperiment = null,
                    thermalStatus = powerManager.currentThermalStatus
                )
            }
        }
    }

    fun runSingle(id: ExperimentId) {
        if (_uiState.value.isSuiteRunning) return
        runJob = viewModelScope.launch {
            _uiState.update { it.copy(isSuiteRunning = true) }
            executeSingleInternal(id, _uiState.value.performanceProfile)
            _uiState.update {
                it.copy(
                    isSuiteRunning = false,
                    activeExperiment = null,
                    thermalStatus = powerManager.currentThermalStatus
                )
            }
        }
    }

    private suspend fun executeSingleInternal(id: ExperimentId, profile: PerformanceProfile) {
        _uiState.update { state ->
            val updated = state.results.toMutableMap()
            updated[id] = (updated[id] ?: ExperimentResult(id)).copy(
                status = ExperimentStatus.RUNNING,
                headline = "実機計測中..."
            )
            state.copy(
                activeExperiment = id,
                results = updated,
                thermalStatus = powerManager.currentThermalStatus
            )
        }
        val res = suite.runExperiment(id, profile)
        _uiState.update { state ->
            val updated = state.results.toMutableMap()
            updated[id] = res
            state.copy(
                results = updated,
                thermalStatus = powerManager.currentThermalStatus
            )
        }
    }

    fun fireSilentTestShot(front: Boolean) {
        if (_uiState.value.isSuiteRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(lastSilentShotSummary = "NDK純粋無音シャッター実行中(${if (front) "イン" else "リア"})...") }
            val res = suite.fireSilentStillShot(front)
            val ok = res.optBoolean("ok", false)
            val size = res.optString("size", "?")
            val fmt = res.optString("format", "?")
            val label = if (front) "インカメラ" else "リアメイン"
            _uiState.update {
                it.copy(
                    lastSilentShotSummary = "$label NDK撮影=${if (ok) "OK" else "ERR"} [$fmt $size] — 音が鳴らなかったか確認し下の判定を押してください"
                )
            }
        }
    }

    fun startBackgroundCaptureFgs(cameraId: String = "0") {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, BistaCaptureForegroundService::class.java).apply {
            action = BistaCaptureForegroundService.ACTION_START
            putExtra(BistaCaptureForegroundService.EXTRA_CAMERA_ID, cameraId)
        }
        ctx.startForegroundService(intent)
    }

    fun triggerFgsSilentSnapshot() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, BistaCaptureForegroundService::class.java).apply {
            action = BistaCaptureForegroundService.ACTION_SILENT_SNAPSHOT
        }
        ctx.startService(intent)
    }

    fun stopBackgroundCaptureFgs() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, BistaCaptureForegroundService::class.java).apply {
            action = BistaCaptureForegroundService.ACTION_STOP
        }
        ctx.startService(intent)
    }

    fun verifyMediaProcessingFgs() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, BistaMediaProcessingService::class.java).apply {
            action = BistaMediaProcessingService.ACTION_RUN_VERIFY_JOB
        }
        ctx.startForegroundService(intent)
    }

    fun exportReport(onReadyToShare: (Uri?, String) -> Unit) {
        viewModelScope.launch {
            val state = _uiState.value
            val exported = withContext(Dispatchers.IO) {
                LabReportExporter.saveToDownloads(
                    getApplication(),
                    state.results,
                    state.performanceProfile,
                    state.silentAudit
                )
            }
            _uiState.update {
                it.copy(
                    exportStatus = "保存完了: Downloads/BISTA_Lab/${exported.displayName}",
                    lastExportUri = exported.uri
                )
            }
            onReadyToShare(exported.uri, exported.displayName)
        }
    }
}
