package com.example.kernelsustyleuikit.ui.screen.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.component.dialog.rememberConfirmDialog
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.viewmodel.ModelsViewModel

/**
 * BYO 模型管理 (Plan B): 导入用户自备的 RVC v2 整模型 ONNX, 校验、列表、选中、删除。
 * Material / Miuix 双实现; 导入走 SAF (OpenDocument), 拷入应用私有目录后做 ORT 试运行校验。
 */
@Composable
fun ModelsScreen() {
    val navigator = LocalNavigator.current
    val viewModel = viewModel<ModelsViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }

    val deleteTitle = stringResource(R.string.models_delete_title)
    val deleteMsg = stringResource(R.string.models_delete_msg)
    val deleteConfirm = stringResource(R.string.models_delete_confirm)
    val deleteCancel = stringResource(R.string.models_cancel)
    // round320导入说明弹窗: 先讲清"这里该导什么格式/后缀", 再进SAF选择器 (用户指示)
    val importInfoTitle = stringResource(R.string.import_voice_info_title)
    val importInfoMsg = stringResource(R.string.import_voice_info_msg)
    val importInfoPick = stringResource(R.string.import_info_pick)
    val importInfoDialog = rememberConfirmDialog(
        onConfirm = { if (!uiState.importing) importLauncher.launch(arrayOf("*/*")) },
    )
    val confirmDialog = rememberConfirmDialog(
        onConfirm = { viewModel.confirmDelete() },
        onDismiss = { viewModel.dismissDelete() },
    )
    LaunchedEffect(uiState.deletingId) {
        val id = uiState.deletingId ?: return@LaunchedEffect
        val m = uiState.models.find { it.id == id } ?: return@LaunchedEffect
        confirmDialog.showConfirm(
            title = deleteTitle,
            content = "$deleteMsg\n\n${m.displayName}",
            confirm = deleteConfirm,
            dismiss = deleteCancel,
        )
    }

    val actions = ModelsScreenActions(
        onImport = {
            // round320: 点导入 → 先弹说明(格式/后缀/不支持什么), 确认后才开选择器
            importInfoDialog.showConfirm(
                title = importInfoTitle,
                content = importInfoMsg,
                confirm = importInfoPick,
                dismiss = deleteCancel,
            )
        },
        onSelect = viewModel::select,
        onDeleteRequest = viewModel::requestDelete,
        onDeleteConfirm = viewModel::confirmDelete,
        onDeleteDismiss = viewModel::dismissDelete,
        onBack = dropUnlessResumed { navigator.pop() },
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> ModelsMiuix(uiState, actions)
        UiMode.Material -> ModelsMaterial(uiState, actions)
    }
}
