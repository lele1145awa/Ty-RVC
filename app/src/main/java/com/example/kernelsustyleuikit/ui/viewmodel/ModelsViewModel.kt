package com.example.kernelsustyleuikit.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.example.kernelsustyleuikit.data.repository.ModelRepository
import com.example.kernelsustyleuikit.ui.screen.models.ModelsUiState

class ModelsViewModel(
    private val repo: ModelRepository = ModelRepository(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(ModelsUiState())
    val uiState: StateFlow<ModelsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val models = repo.list()
        _uiState.update { it.copy(models = models, selectedId = repo.selectedId) }
    }

    fun importModel(uri: Uri) {
        if (_uiState.value.importing) return
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, importStage = "开始导入…", message = null) }
            try {
                val m = repo.importFrom(uri) { stage ->
                    _uiState.update { it.copy(importStage = stage) }
                }
                refresh()
                _uiState.update {
                    it.copy(
                        importing = false,
                        importStage = "",
                        message = "已导入「${m.displayName}」 · ${m.sizeBytes / (1024 * 1024)} MB · ${m.sampleRate} Hz",
                        messageIsError = false,
                    )
                }
            } catch (e: Throwable) {
                Log.e("TyRVC/Models", "导入失败", e) // logcat留痕 (round212, 与round211同理)
                _uiState.update {
                    it.copy(
                        importing = false,
                        importStage = "",
                        message = "导入失败: ${e.message ?: e.javaClass.simpleName}",
                        messageIsError = true,
                    )
                }
            }
        }
    }

    fun select(id: String) {
        if (id == _uiState.value.selectedId) return
        repo.selectedId = id
        _uiState.update { it.copy(selectedId = id) }
    }

    fun requestDelete(id: String) {
        if (_uiState.value.importing) return
        _uiState.update { it.copy(deletingId = id) }
    }

    fun confirmDelete() {
        val id = _uiState.value.deletingId ?: return
        repo.delete(id)
        refresh()
        _uiState.update {
            it.copy(deletingId = null, message = "已删除模型", messageIsError = false)
        }
    }

    fun dismissDelete() {
        _uiState.update { it.copy(deletingId = null) }
    }
}
