package com.bista.app

import android.app.Application
import android.content.Intent
import android.util.Log
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bista.cinema.BistaCinemaController
import com.bista.cinema.BistaLens
import com.bista.cinema.CinemaConfig
import com.bista.cinema.CinemaTelemetry
import com.bista.cinema.CinemaVideoMode
import com.bista.cinema.ColorScienceMode
import com.bista.cinema.HyperGimbalMode
import com.bista.fgs.BistaCaptureForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class BistaCinemaViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "BistaCinemaVM"
    }

    private val appContext = application.applicationContext
    private val controller = BistaCinemaController.getInstance(appContext)
    private val startedViaFgs = AtomicBoolean(false)

    val config: StateFlow<CinemaConfig> = controller.config
    val telemetry: StateFlow<CinemaTelemetry> = controller.telemetry

    private val _waveformBins = MutableStateFlow(IntArray(64 * 32))
    val waveformBins: StateFlow<IntArray> = _waveformBins.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val scratch = IntArray(64 * 32)
            while (isActive) {
                if (telemetry.value.isCameraActive && config.value.showWaveform) {
                    if (controller.copyLatestWaveform(scratch)) {
                        _waveformBins.value = scratch.copyOf()
                    }
                }
                delay(66L)
            }
        }
    }

    fun setNativeDiagnosticPath(path: String) = controller.setNativeDiagnosticPath(path)

    fun setDisplayRotation(rotationDeg: Int) = controller.setDisplayRotation(rotationDeg)

    fun startCamera() = controller.startCamera()

    fun pauseCameraIfNotRecording() = controller.stopCameraIfNotRecording()

    fun forceStopCamera() = controller.forceStopEverything()

    fun attachPreviewSurface(surface: Surface) = controller.attachPreviewSurface(surface)

    fun detachPreviewSurface() = controller.detachPreviewSurface()

    fun clearError() = controller.clearError()

    fun selectLens(lens: BistaLens, zoom: Float = 1.0f) {
        controller.updateConfig { cfg ->
            val mode = if (lens != BistaLens.MAIN_1X && cfg.mode.isHighSpeedSession) {
                CinemaVideoMode.UHD_4K_60
            } else cfg.mode
            cfg.copy(
                lens = lens,
                mode = mode,
                zoomFactor = zoom.coerceIn(1.0f, 4.0f),
                frontSoftboxOn = if (lens.isFront) cfg.frontSoftboxOn else false
            )
        }
    }

    fun setZoom(zoom: Float) {
        controller.updateConfig { it.copy(zoomFactor = zoom.coerceIn(1.0f, 4.0f)) }
    }

    fun multiplyZoom(multiplier: Float) {
        controller.updateConfig { cfg ->
            cfg.copy(zoomFactor = (cfg.zoomFactor * multiplier).coerceIn(1.0f, 4.0f))
        }
    }

    fun cycleVideoMode() {
        controller.updateConfig { cfg ->
            val modes = if (cfg.lens == BistaLens.MAIN_1X) {
                CinemaVideoMode.entries
            } else {
                listOf(CinemaVideoMode.UHD_4K_60, CinemaVideoMode.UHD_4K_30_RAW)
            }
            val nextIdx = (modes.indexOf(cfg.mode) + 1) % modes.size
            val nextMode = modes[nextIdx]
            cfg.copy(mode = nextMode, bitrateMbps = nextMode.defaultBitrateMbps)
        }
    }

    fun setVideoMode(mode: CinemaVideoMode) {
        controller.updateConfig { cfg ->
            val lens = if (mode.isHighSpeedSession && cfg.lens != BistaLens.MAIN_1X) {
                BistaLens.MAIN_1X
            } else cfg.lens
            cfg.copy(lens = lens, mode = mode, bitrateMbps = mode.defaultBitrateMbps)
        }
    }

    fun cycleColorMode() {
        controller.updateConfig { cfg ->
            val all = ColorScienceMode.entries
            val next = all[(all.indexOf(cfg.colorMode) + 1) % all.size]
            cfg.copy(colorMode = next)
        }
    }

    fun cycleBitrate() {
        val steps = listOf(60, 100, 120, 160)
        controller.updateConfig { cfg ->
            val idx = steps.indexOf(cfg.bitrateMbps)
            val next = steps[(idx + 1) % steps.size]
            cfg.copy(bitrateMbps = next)
        }
    }

    fun cycleGimbalMode() {
        controller.updateConfig { cfg ->
            val all = HyperGimbalMode.entries
            val next = all[(all.indexOf(cfg.gimbalMode) + 1) % all.size]
            cfg.copy(gimbalMode = next)
        }
    }

    fun setGimbalMode(mode: HyperGimbalMode) {
        controller.updateConfig { it.copy(gimbalMode = mode) }
    }

    fun togglePreviewLut() = controller.updateConfig { it.copy(previewLutOn = !it.previewLutOn) }
    fun togglePeaking() = controller.updateConfig { it.copy(peakingOn = !it.peakingOn) }
    fun toggleZebra() = controller.updateConfig { it.copy(zebraOn = !it.zebraOn) }
    fun toggleWaveform() = controller.updateConfig { it.copy(showWaveform = !it.showWaveform) }
    fun togglePreRecord() = controller.updateConfig { it.copy(preRecordEnabled = !it.preRecordEnabled) }
    fun toggleScreenOffRec() = controller.updateConfig { it.copy(screenOffRecordAllowed = !it.screenOffRecordAllowed) }
    fun toggleFrontSoftbox() = controller.updateConfig { it.copy(frontSoftboxOn = !it.frontSoftboxOn) }
    fun toggleOisRequested() = controller.updateConfig { it.copy(oisRequested = !it.oisRequested) }
    fun toggleAutoExposure() = controller.updateConfig { it.copy(autoExposure = !it.autoExposure) }
    fun toggleAutoFocus() = controller.updateConfig { it.copy(autoFocus = !it.autoFocus) }
    fun toggleAudio() = controller.updateConfig { it.copy(audioEnabled = !it.audioEnabled) }

    fun setManualIso(iso: Int) = controller.updateConfig { it.copy(autoExposure = false, manualIso = iso.coerceIn(50, 3200)) }
    fun setManualShutterNs(ns: Long) = controller.updateConfig { it.copy(autoExposure = false, manualShutterNs = ns) }
    fun setEvComp(ev: Float) = controller.updateConfig { it.copy(evComp = ev.coerceIn(-3f, 3f)) }
    fun setFocusDiopters(d: Float) = controller.updateConfig { it.copy(autoFocus = false, focusDiopters = d.coerceIn(0f, 10f)) }
    fun setWbTemp(t: Float) = controller.updateConfig { it.copy(wbTemp = t.coerceIn(-1f, 1f)) }
    fun setWbTint(t: Float) = controller.updateConfig { it.copy(wbTint = t.coerceIn(-1f, 1f)) }

    fun tapToFocus(normX: Float, normY: Float) = controller.tapToFocus(normX, normY)

    fun captureSilentDng() = controller.captureSilentDng()

    fun toggleRecording() {
        val isRec = telemetry.value.isRecording
        if (isRec) {
            if (startedViaFgs.compareAndSet(true, false)) {
                try {
                    val stopIntent = Intent(appContext, BistaCaptureForegroundService::class.java).apply {
                        action = BistaCaptureForegroundService.ACTION_STOP_CINEMA_REC
                    }
                    appContext.startService(stopIntent)
                } catch (t: Throwable) {
                    Log.w(TAG, "FGS stopService failed (${t.message}); stopping locally")
                    viewModelScope.launch(Dispatchers.IO) { controller.stopRecording() }
                }
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    controller.stopRecording()
                }
            }
        } else {
            if (config.value.screenOffRecordAllowed) {
                try {
                    val startIntent = Intent(appContext, BistaCaptureForegroundService::class.java).apply {
                        action = BistaCaptureForegroundService.ACTION_START_CINEMA_REC
                    }
                    appContext.startForegroundService(startIntent)
                    startedViaFgs.set(true)
                } catch (t: Throwable) {
                    // Graceful Android 17 / HyperOS 4 fallback if FGS start is blocked
                    Log.w(TAG, "startForegroundService rejected (${t.message}); falling back to direct local recorder")
                    startedViaFgs.set(false)
                    viewModelScope.launch(Dispatchers.IO) {
                        controller.startRecording()
                    }
                }
            } else {
                startedViaFgs.set(false)
                viewModelScope.launch(Dispatchers.IO) {
                    controller.startRecording()
                }
            }
        }
    }
}
