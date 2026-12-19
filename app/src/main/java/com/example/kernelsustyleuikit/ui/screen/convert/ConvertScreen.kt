package com.example.kernelsustyleuikit.ui.screen.convert

import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.dropUnlessResumed
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.navigation3.Route
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import com.example.kernelsustyleuikit.ui.viewmodel.ConvertViewModel
import com.example.kernelsustyleuikit.ui.viewmodel.LiveViewModel
import java.io.File

/**
 * 变声转换: 选输入音频 → 导入内容模型(contentvec) → 选中变声模型 → 转换 → 播放/保存。
 * round315父子屏: 本页=【父屏】=RVC底栏tab落地页(asTab=true, 隐藏返回, 底栏留位);
 * RVC设置=其子屏, 经页内"RVC设置"行 push(Route.RvcSettings) 进入, 返回键回本页。
 */
@Composable
fun ConvertScreen(
    asTab: Boolean = false,
    bottomInnerPadding: Dp = 0.dp,
) {
    val navigator = LocalNavigator.current
    val viewModel = viewModel<ConvertViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    val inputLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.pickInput(uri)
    }
    val liveViewModel = viewModel<LiveViewModel>()
    val liveState by liveViewModel.uiState.collectAsStateWithLifecycle()
    // 批量结果与实时录音各用独立CreateDocument启动器 (round308): 早前共用一个+按recordedPath
    // 分派有歧义 — 暂存录音未导出时点批量"保存"会误存录音。两路独立=结构性消除歧义。
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) viewModel.saveTo(uri)
    }
    val liveSaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) liveViewModel.saveLiveTo(uri)
    }

    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            try {
                player?.release()
            } catch (_: Throwable) {
            }
            player = null
        }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) liveViewModel.startLive()
        else liveViewModel.micDenied()
    }

    val actions = ConvertScreenActions(
        onPickInput = {
            // audio/* + octet-stream: 部分文件管理器把音频标成二进制流, 只用audio/*会看不见
            if (!uiState.running) inputLauncher.launch(arrayOf("audio/*", "application/octet-stream"))
        },
        // round319: onImportContent已删 — 内容模型导入归子屏RVC设置 (父页卡片去重)
        onConvert = viewModel::convert,
        onCancel = viewModel::cancelConvert,
        onPlayToggle = {
            val path = uiState.resultPath
            if (path != null) {
                if (playing) {
                    try {
                        player?.stop()
                    } catch (_: Throwable) {
                    }
                    try {
                        player?.release()
                    } catch (_: Throwable) {
                    }
                    player = null
                    playing = false
                } else {
                    val p = MediaPlayer.create(context, Uri.fromFile(File(path)))
                    if (p != null) {
                        p.setOnCompletionListener {
                            playing = false
                            try {
                                p.release()
                            } catch (_: Throwable) {
                            }
                            if (player === p) player = null
                        }
                        p.start()
                        player = p
                        playing = true
                    }
                }
            }
        },
        onSave = {
            if (uiState.resultPath != null) saveLauncher.launch(suggestedSaveName(uiState.inputName))
        },
        onRefresh = viewModel::refresh,
        onBack = if (asTab) {
            { } // tab落地页无上级 (叶子在tab态本就不渲染返回键, 此处兜底防误pop根栈)
        } else dropUnlessResumed { navigator.pop() },
        onToggleLive = {
            if (liveState.running) {
                liveViewModel.stopLive()
            } else {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) liveViewModel.startLive() else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onSaveLive = {
            // 暂存录音导出: 独立启动器 (与批量保存互不干扰, 见上方round308注)
            if (liveViewModel.uiState.value.recordedPath != null) {
                val ts = java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US)
                    .format(java.util.Date())
                liveSaveLauncher.launch("TyRVC_live_$ts.wav")
            }
        },
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> ConvertMiuix(
            uiState, actions, playing, liveState, liveViewModel::onToggleForUi, actions.onSaveLive,
            showBack = !asTab,
            onOpenSettings = { navigator.push(Route.RvcSettings) },
            bottomInnerPadding = bottomInnerPadding,
        )
        UiMode.Material -> ConvertMaterial(
            uiState, actions, playing, liveState, liveViewModel::onToggleForUi, actions.onSaveLive,
            showBack = !asTab,
            onOpenSettings = { navigator.push(Route.RvcSettings) },
            bottomInnerPadding = bottomInnerPadding,
        )
    }
}

private fun suggestedSaveName(inputName: String?): String {
    val base = inputName?.substringBeforeLast('.')?.ifBlank { null } ?: "audio"
    return "TyRVC_$base.wav"
}
