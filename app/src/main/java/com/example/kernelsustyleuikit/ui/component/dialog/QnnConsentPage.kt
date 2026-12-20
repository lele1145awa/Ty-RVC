package com.example.kernelsustyleuikit.ui.component.dialog

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kernelsustyleuikit.engine.QnnRuntimePack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback

@Composable
internal fun QnnConsentPage(onDismiss: () -> Unit, onInstalled: () -> Unit) {
    var entered by remember { mutableStateOf(false) }
    var exitAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(Unit) { entered = true }
    LaunchedEffect(exitAction) {
        val action = exitAction ?: return@LaunchedEffect
        delay(250)
        action()
    }
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = false)) {
        AnimatedVisibility(entered && exitAction == null,
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            QnnConsentContent(false, { exitAction = onDismiss }, { exitAction = onInstalled })
        }
    }
}

/** Receives a navigation surface; the same consent and installation state serves all themes. */
@Composable
internal fun QnnConsentContent(miuix: Boolean, onDismiss: () -> Unit, onInstalled: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val supported = remember { QnnRuntimePack.supported() }
    var license by remember { mutableStateOf("") }
    var remaining by remember { mutableIntStateOf(5) }
    var accepted by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        license = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(QnnRuntimePack.LICENSE_ASSET).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        if (license.isEmpty()) return@LaunchedEffect
        while (remaining > 0) { delay(1000); remaining-- }
    }
    val atBottom = license.isNotEmpty() && scroll.maxValue != Int.MAX_VALUE && !scroll.canScrollForward
    androidx.activity.compose.BackHandler { if (!working) onDismiss() }
    val background = if (miuix) MiuixTheme.colorScheme.background else MaterialTheme.colorScheme.surface
    val foreground = if (miuix) MiuixTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurface
    Surface(Modifier.fillMaxSize(), color = background, contentColor = foreground) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("骁龙 NPU 运行库许可", style = MaterialTheme.typography.headlineSmall)
                Text("可选组件。点击「同意并下载」后，从 Maven Central 获取约 86 MB 的 Qualcomm 构件，校验后存入应用私有目录。不会上传录音或模型。")
                if (!supported) Text("当前设备不在此版本的支持列表内，可继续使用 CPU。")
                Text(license.ifEmpty { "正在读取许可；无法读取时不会启用下载。" }, Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (miuix) top.yukonga.miuix.kmp.basic.Checkbox(
                        state = if (accepted) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off,
                        onClick = { if (supported && !working && license.isNotEmpty()) accepted = !accepted },
                    )
                    else Checkbox(checked = accepted, onCheckedChange = { accepted = it }, enabled = supported && !working && license.isNotEmpty())
                    Text("我已阅读并同意此版本的 Qualcomm AI Stack License")
                }
                if (working) {
                    if (miuix) top.yukonga.miuix.kmp.basic.LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("下载和校验：$progress%")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "返回，保持当前设置",
                        modifier = Modifier.clickable(enabled = !working, role = androidx.compose.ui.semantics.Role.Button, onClick = onDismiss)
                            .padding(vertical = 12.dp),
                        color = (if (miuix) MiuixTheme.colorScheme.primary else MaterialTheme.colorScheme.primary)
                            .let { if (working) it.copy(alpha = 0.38f) else it },
                    )
                    val enabled = supported && atBottom && remaining == 0 && accepted && !working
                    val actionLabel = if (atBottom) "同意并下载" else "请滑动阅读到底部"
                    val label = if (remaining > 0) "$actionLabel（${remaining}s）" else actionLabel
                    val install: () -> Unit = install@{
                        if (!enabled || working) return@install
                        working = true
                        progress = 0
                        error = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    check(QnnRuntimePack.recordConsent(context)) { "无法保存同意记录" }
                                    QnnRuntimePack.install(context) { progress = it }
                                }
                                onInstalled()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = "安装未完成，仍可使用 CPU。${e.message.orEmpty()}"
                            } finally { working = false }
                        }
                    }
                    if (miuix) top.yukonga.miuix.kmp.basic.Button(enabled = enabled, indication = SinkFeedback(), onClick = install) {
                        top.yukonga.miuix.kmp.basic.Text(label)
                    } else Button(enabled = enabled, onClick = install) { Text(label) }
                }
            }
        }
}
