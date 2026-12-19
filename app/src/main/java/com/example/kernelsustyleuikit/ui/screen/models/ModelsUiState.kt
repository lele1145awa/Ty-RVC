package com.example.kernelsustyleuikit.ui.screen.models

import androidx.compose.runtime.Immutable
import com.example.kernelsustyleuikit.data.repository.RvcModel

@Immutable
data class ModelsUiState(
    val models: List<RvcModel> = emptyList(),
    val selectedId: String = "",
    val importing: Boolean = false,
    val importStage: String = "",
    val message: String? = null,
    val messageIsError: Boolean = false,
    val deletingId: String? = null,
)

@Immutable
data class ModelsScreenActions(
    val onImport: () -> Unit,
    val onSelect: (String) -> Unit,
    val onDeleteRequest: (String) -> Unit,
    val onDeleteConfirm: () -> Unit,
    val onDeleteDismiss: () -> Unit,
    val onBack: () -> Unit,
)
