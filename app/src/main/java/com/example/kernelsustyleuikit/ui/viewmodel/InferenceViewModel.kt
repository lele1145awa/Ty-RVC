package com.example.kernelsustyleuikit.ui.viewmodel

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.example.kernelsustyleuikit.data.repository.SettingsRepository
import com.example.kernelsustyleuikit.data.repository.SettingsRepositoryImpl
import com.example.kernelsustyleuikit.ui.screen.inference.BACKEND_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.CHUNK_T_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.FP16_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.InferenceUiState
import com.example.kernelsustyleuikit.ui.screen.inference.OUTPUT_SR_OPTIONS

class InferenceViewModel(
    private val repo: SettingsRepository = SettingsRepositoryImpl(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(InferenceUiState())
    val uiState: StateFlow<InferenceUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _uiState.update {
            InferenceUiState(
                chunkT = repo.inferChunkT,
                backend = repo.inferBackend,
                fp16 = repo.inferFp16,
                burst = repo.inferBurst,
                outputSampleRate = repo.inferOutputSampleRate,
                rmsMixRate = repo.inferRmsMixRate,
                cpuThreads = repo.inferCpuThreads,
                f0UpKey = repo.inferF0UpKey,
                padSec = repo.inferPadSec,
                releaseExtractor = repo.inferReleaseExtractor,
                livePreferStability = repo.livePreferStability,
            )
        }
    }

    fun setChunkT(index: Int) {
        val v = CHUNK_T_OPTIONS.getOrElse(index) { 256 }
        repo.inferChunkT = v
        _uiState.update { it.copy(chunkT = v) }
    }

    fun setLiveLatency(index: Int) {
        if (index !in 0..1) return
        val stable = index == 1
        repo.livePreferStability = stable
        _uiState.update { it.copy(livePreferStability = stable) }
    }

    fun setBackend(index: Int) {
        val v = BACKEND_OPTIONS.getOrElse(index) { "cpu" }
        repo.inferBackend = v
        _uiState.update { it.copy(backend = v) }
    }

    fun setFp16(index: Int) {
        val v = FP16_OPTIONS.getOrElse(index) { "" }
        repo.inferFp16 = v
        _uiState.update { it.copy(fp16 = v) }
    }

    fun setBurst(enabled: Boolean) {
        repo.inferBurst = enabled
        _uiState.update { it.copy(burst = enabled) }
    }

    fun setOutputSampleRate(index: Int) {
        val v = OUTPUT_SR_OPTIONS.getOrElse(index) { 0 }
        repo.inferOutputSampleRate = v
        _uiState.update { it.copy(outputSampleRate = v) }
    }

    // round520 (设置项补齐): 响度跟随/线程数/变调/边缘填充/提取后释放

    fun setRmsMixRate(value: Float) {
        val v = value.coerceIn(0f, 1f)
        repo.inferRmsMixRate = v
        _uiState.update { it.copy(rmsMixRate = v) }
    }

    fun setCpuThreads(value: Int) {
        val v = value.coerceIn(0, 8)
        repo.inferCpuThreads = v
        _uiState.update { it.copy(cpuThreads = v) }
    }

    fun setF0UpKey(value: Int) {
        val v = value.coerceIn(-20, 20) // round524: ±12→±20
        repo.inferF0UpKey = v
        _uiState.update { it.copy(f0UpKey = v) }
    }

    fun setPadSec(value: Float) {
        val v = value.coerceIn(0f, 1f)
        repo.inferPadSec = v
        _uiState.update { it.copy(padSec = v) }
    }

    fun setReleaseExtractor(enabled: Boolean) {
        repo.inferReleaseExtractor = enabled
        _uiState.update { it.copy(releaseExtractor = enabled) }
    }
}
