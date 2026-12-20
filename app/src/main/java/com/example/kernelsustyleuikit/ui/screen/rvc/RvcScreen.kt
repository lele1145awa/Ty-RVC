package com.example.kernelsustyleuikit.ui.screen.rvc

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.navigation3.Route
import com.example.kernelsustyleuikit.ui.screen.inference.InferenceUiState
import com.example.kernelsustyleuikit.ui.viewmodel.InferenceViewModel
import com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel
import com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState

/** RVC设置子页的动作集: 返回 + 内容/f0/模型状态 + 设置项 + 父子页跳转 */
data class RvcScreenActions(
    val onBack: () -> Unit,
    val onImportContent: (Uri) -> Unit,
    val onImportF0: (Uri) -> Unit,
    val onRefresh: () -> Unit,
    val onOpenModels: () -> Unit,
    val onSetChunkT: (Int) -> Unit,
    val onSetBackend: (Int) -> Unit,
    val onSetFp16: (Int) -> Unit,
    val onSetBurst: (Boolean) -> Unit,
    val onSetOutputSampleRate: (Int) -> Unit,
    /** round433: z 采样噪声档 (off/half/ref) — .pth 导入时烘焙 (默认 {} 兼容旧构造) */
    val onSetZNoise: (String) -> Unit = {},
    // round520 (设置项补齐): 变调/响度跟随/线程数/边缘填充/提取后释放 (默认 {} 兼容旧构造)
    val onSetF0UpKey: (Int) -> Unit = {},
    val onSetRmsMixRate: (Float) -> Unit = {},
    val onSetCpuThreads: (Int) -> Unit = {},
    val onSetPadSec: (Float) -> Unit = {},
    val onSetReleaseExtractor: (Boolean) -> Unit = {},
    // round520 (父子页): 四分类子页跳转 (默认 {} 兼容旧构造)
    val onOpenRvcModels: () -> Unit = {},
    val onOpenRvcParams: () -> Unit = {},
    val onOpenRvcOutput: () -> Unit = {},
    val onOpenRvcAdvanced: () -> Unit = {},
    /** round526: F0 来源切换 ("builtin"/"custom", 默认 {} 兼容旧构造) */
    val onSetF0Source: (String) -> Unit = {},
    val onSetLiveLatency: (Int) -> Unit = {},
)

/**
 * round520 (用户: "把 rvc 设置页重新分类, 分成父子页") — RVC 设置【父页】:
 * 四分类入口 (模型管理/转换参数/输出/高级选项) → 各子页 (Route.RvcModels/Params/
 * Output/Advanced)。本页仍从变声转换页"RVC设置"行 push 进来 (round315)。
 */
@Composable
fun RvcSettingsScreen() {
    RvcScreenHost { rvcState, inferState, actions ->
        when (LocalUiMode.current) {
            UiMode.Miuix -> RvcSettingsMiuix(rvcState, inferState, actions)
            UiMode.Material -> RvcSettingsMaterial(rvcState, inferState, actions)
        }
    }
}

/** 模型管理子页 (内容模型/F0 模型/变声模型/采样噪声) */
@Composable
fun RvcModelsScreen() {
    RvcScreenHost { rvcState, inferState, actions ->
        when (LocalUiMode.current) {
            UiMode.Miuix -> RvcModelsMiuix(rvcState, inferState, actions)
            UiMode.Material -> RvcModelsMaterial(rvcState, inferState, actions)
        }
    }
}

/** 转换参数子页 (分块/后端/fp16/爆发 + 变调/响度跟随/线程数滑条) */
@Composable
fun RvcParamsScreen() {
    RvcScreenHost { rvcState, inferState, actions ->
        when (LocalUiMode.current) {
            UiMode.Miuix -> RvcParamsMiuix(rvcState, inferState, actions)
            UiMode.Material -> RvcParamsMaterial(rvcState, inferState, actions)
        }
    }
}

/** 输出子页 (输出采样率) */
@Composable
fun RvcOutputScreen() {
    RvcScreenHost { rvcState, inferState, actions ->
        when (LocalUiMode.current) {
            UiMode.Miuix -> RvcOutputMiuix(rvcState, inferState, actions)
            UiMode.Material -> RvcOutputMaterial(rvcState, inferState, actions)
        }
    }
}

/** 高级选项子页 (边缘填充/提取后释放) */
@Composable
fun RvcAdvancedScreen() {
    RvcScreenHost { rvcState, inferState, actions ->
        when (LocalUiMode.current) {
            UiMode.Miuix -> RvcAdvancedMiuix(rvcState, inferState, actions)
            UiMode.Material -> RvcAdvancedMaterial(rvcState, inferState, actions)
        }
    }
}

/**
 * 父页/子页共用宿主 (round520): 双 ViewModel + 统一 actions 接线 (含四子页跳转与
 * 模型管理页返回回读 LifecycleResume), 各页只做形态分发。
 */
@Composable
private fun RvcScreenHost(
    content: @Composable (rvcState: RvcUiState, inferState: InferenceUiState, actions: RvcScreenActions) -> Unit,
) {
    val navigator = LocalNavigator.current
    val rvcViewModel = viewModel<RvcViewModel>()
    val inferViewModel = viewModel<InferenceViewModel>()
    val rvcState by rvcViewModel.uiState.collectAsStateWithLifecycle()
    val inferState by inferViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val miuix = LocalUiMode.current == UiMode.Miuix
    var showQnnConsent by remember { mutableStateOf(false) }
    if (showQnnConsent) {
        com.example.kernelsustyleuikit.ui.component.dialog.QnnConsentPage(
            onDismiss = { showQnnConsent = false },
            onInstalled = { inferViewModel.setBackend(1); showQnnConsent = false },
        )
    }

    // 从模型管理页返回时回读选中状态
    // round525 插话修 (用户: 设置已改但下方小字同步不及时, 要回父页再进才刷新) —
    // nav3 各 entry 有独立 ViewModelStore: 各子页 inferViewModel 实例不同步, 仅
    // 创建时 refresh 一次 → 改设置只写 repo+本实例, 兄弟页/父页实例仍是旧值。
    // 修: resume 时双 VM 都 refresh (repo=唯一真源, 进入即读最新)
    LifecycleResumeEffect(Unit) {
        rvcViewModel.refresh()
        inferViewModel.refresh()
        onPauseOrDispose { }
    }

    val actions = RvcScreenActions(
        onBack = { navigator.pop() },
        onImportContent = rvcViewModel::importContent,
        onImportF0 = rvcViewModel::importF0,
        onRefresh = rvcViewModel::refresh,
        onOpenModels = { navigator.push(Route.Models) },
        onSetChunkT = inferViewModel::setChunkT,
        onSetBackend = { index ->
            if (index == 1 && com.example.kernelsustyleuikit.engine.QnnRuntimePack.readyDir(context) == null) {
                if (miuix) navigator.push(Route.QnnConsent) else showQnnConsent = true
            } else inferViewModel.setBackend(index)
        },
        onSetFp16 = inferViewModel::setFp16,
        onSetBurst = inferViewModel::setBurst,
        onSetOutputSampleRate = inferViewModel::setOutputSampleRate,
        onSetZNoise = rvcViewModel::setZNoise,
        onSetF0UpKey = inferViewModel::setF0UpKey,
        onSetRmsMixRate = inferViewModel::setRmsMixRate,
        onSetCpuThreads = inferViewModel::setCpuThreads,
        onSetPadSec = inferViewModel::setPadSec,
        onSetReleaseExtractor = inferViewModel::setReleaseExtractor,
        onOpenRvcModels = { navigator.push(Route.RvcModels) },
        onOpenRvcParams = { navigator.push(Route.RvcParams) },
        onOpenRvcOutput = { navigator.push(Route.RvcOutput) },
        onOpenRvcAdvanced = { navigator.push(Route.RvcAdvanced) },
        onSetF0Source = rvcViewModel::setF0Source,
        onSetLiveLatency = inferViewModel::setLiveLatency,
    )

    content(rvcState, inferState, actions)
}
