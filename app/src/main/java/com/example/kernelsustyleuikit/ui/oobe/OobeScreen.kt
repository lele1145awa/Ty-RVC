package com.example.kernelsustyleuikit.ui.oobe

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelsustyleuikit.data.repository.SettingsRepository
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.component.miuix.effect.BgEffectBackground
import com.example.kernelsustyleuikit.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** 用户协议和隐私政策：进页即计时，仍须滑到底并勾选。 */
const val DISCLAIMER_LOCK_SECONDS = 5

// OOBE 七步 (round518 用户: 用户协议后再加隐私政策页): 欢迎→用户协议→隐私政策→
// 权限→模型导入→外观→完成
private const val STEP_WELCOME = 0
private const val STEP_DISCLAIMER = 1
private const val STEP_PRIVACY = 2
private const val STEP_PERMISSION = 3
internal const val STEP_MODEL = 4
internal const val STEP_APPEARANCE = 5
internal const val STEP_QNN_CONSENT = 6
private const val STEP_DONE = 7
private const val STEP_COUNT = 7

/** 欢迎页圆钮锚点 (root 坐标) — 箭头放大转场的圆心 (round337) */
internal val LocalOobeArrowAnchor = staticCompositionLocalOf { mutableStateOf(Offset.Unspecified) }

/** 辉光 backdrop (round338) — 欢迎页箭头钮/字标 textureBlur 与辉光动画同步混色 (同关于页) */
internal val LocalOobeGlowBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** OOBE 步骤状态 (向导读) */
data class OobeUiState(
    val step: Int,
    val lockRemaining: Int,
    val micGranted: Boolean,
    val storageGranted: Boolean,
    val notifyGranted: Boolean,
    /** 电池白名单 (可选项, round427 权限页新增卡片) */
    val batteryGranted: Boolean = false,
    val modelOne: String?,
    val modelTwo: String?,
    /** F0 模型 (rmvpe.onnx, 可选) — round427 模型导入页新增槽位 */
    val modelF0: String? = null,
    /** round526: F0 来源 — true=内置 FCPE / false=自定义 (下拉两选) */
    val f0SourceBuiltin: Boolean = true,
    /** 导入失败信息 (round386: 校验不过不标已导入, 错误显示在槽下) */
    val importError: String? = null,
    /** 导入进度 (round389: 与 RVC 设置模型导入同款 — 进度条 + 过程文本) */
    val importing: Boolean = false,
    val importStage: String = "",
    val uiMode: UiMode,
    val rvcBackend: String = "cpu",
)

/** OOBE 动作 (向导调) */
class OobeActions(
    val onStart: () -> Unit,
    val onAgree: () -> Unit,
    val onDecline: () -> Unit,
    val onBack: () -> Unit,
    val onRequestMic: () -> Unit,
    val onRequestStorage: () -> Unit,
    val onRequestNotify: () -> Unit,
    val onRequestBattery: () -> Unit,
    val onContinuePermissions: () -> Unit,
    val onImportModel: (Int) -> Unit,
    val onContinueModels: () -> Unit,
    val onSkipModels: () -> Unit,
    val onSelectUiMode: (UiMode) -> Unit,
    val onContinueAppearance: () -> Unit,
    val onFinish: () -> Unit,
    /** round523 (用户: 条款滑动到底才可继续) — TermsPage 上报"已滑到底" */
    val onTermsBottomReached: () -> Unit = {},
    /** round526: F0 来源切换 ("builtin"/"custom") */
    val onSetF0Source: (String) -> Unit = {},
    /** round518: 隐私政策步同意 → 下一步 */
    val onAgreePrivacy: () -> Unit = {},
    /** round518: PrivacyPage 上报"已滑到底" */
    val onPrivacyBottomReached: () -> Unit = {},
    val onSelectRvcBackend: (String) -> Unit = {},
    val onQnnInstalled: () -> Unit = {},
)

/**
 * 首次运行 OOBE 向导 (round329 建, round335 重写=provision 形态, round336/337 改版):
 *  欢迎 → 免责声明(5s锁+勾选门控) → 权限(可跳过) → 外观选择 → 完成。
 *  - 背景辉光 = 关于页同款 BgEffectBackground (术语规则: "辉光"默认指它);
 *  - 开场 = 正弦缓出 (sinOut) 入场;
 *  - 页面切换 = Slide-in-from-right (前进) / 镜像 (后退);
 *  - 欢迎→免责 = 箭头按钮【放大成屏】转场 (round337 顺序修正: ①黑色圆钮放大成
 *    白屏(浅色)/黑屏(深色) ②第二屏内容再淡入 — 用户报 round336 sharedBounds 版顺序反了,
 *    改为自绘放大层, 顺序确定可控);
 *  - [step] 由调用方 (MainActivity) 提升持有: 外观切换会整体重建主题子树;
 *  - 持久化: [SettingsRepository.oobeCompleted]; 键缺失且 disclaimer_accepted=true 的老安装
 *    走迁移逻辑直接进主界面 (不重看); 进入即写 false 防中途退出跳步;
 *  - 返回键/动作栏返回: 非欢迎步=上一步, 欢迎步=退出; 拒绝免责=退出;
 *  - 完成时一次性写 disclaimer_accepted + oobe_completed。
 *  全程 MiuixTemplateTheme (到主界面才切 M3); 渲染全 miuix (OOBE 前端禁安卓库)。
 */
@Composable
fun OobeScreen(
    repo: SettingsRepository,
    step: Int,
    onStepChange: (Int) -> Unit,
    onCompleted: () -> Unit,
    onExit: () -> Unit,
) {
    var lockRemaining by remember { mutableIntStateOf(DISCLAIMER_LOCK_SECONDS) }
    val context = LocalContext.current
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    // 标记 OOBE 进行中 (见 oobeCompleted 键的迁移语义)
    LaunchedEffect(Unit) { repo.oobeCompleted = false }

    // 两个协议步骤各自计时，返回重进时重新检查阅读门槛。
    var termsBottomReached by remember { mutableStateOf(false) }
    var privacyBottomReached by remember { mutableStateOf(false) }
    LaunchedEffect(step) {
        if (step == STEP_DISCLAIMER) {
            termsBottomReached = false
        }
        if (step == STEP_PRIVACY) {
            privacyBottomReached = false
        }
        if (step == STEP_DISCLAIMER || step == STEP_PRIVACY) {
            lockRemaining = DISCLAIMER_LOCK_SECONDS
            while (lockRemaining > 0) {
                delay(1000)
                lockRemaining--
            }
        }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted -> micGranted = granted
    }
    // 通知申请 (POST_NOTIFICATIONS, API33+; 低版本恒已授予) (round338)
    var notifyGranted by remember {
        mutableStateOf(
            android.os.Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted -> notifyGranted = granted
    }
    // 模型导入 (round341): SAF 两槽。round386 修复: 判定与 RVC 页同链 —
    // 内容槽=ModelRepository.importContentModel (Hubert 输入形状校验),
    // 变声槽=importFrom (ModelValidator 五输入/拆分契约校验);
    // 【校验通过才标已导入】, 失败写 importError 显示在槽下 —
    // 旧实现无条件把 uri 名写进槽 = 坏模型假成功, 进应用后无任何模型
    val importScope = rememberCoroutineScope()
    val modelRepo = remember { com.example.kernelsustyleuikit.data.repository.ModelRepository() }
    var importError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importStage by remember { mutableStateOf("") }
    var modelOne by remember { mutableStateOf<String?>(null) }
    var modelTwo by remember { mutableStateOf<String?>(null) }
    var modelF0 by remember { mutableStateOf<String?>(null) } // round427: F0 可选槽
    // round526: F0 来源 (内置 FCPE / 自定义) — 下拉两选, 导入成功自动切自定义
    var f0SourceBuiltin by remember { mutableStateOf(modelRepo.inferF0Source != "custom") }
    var pendingSlot by remember { mutableIntStateOf(0) }
    val modelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val slot = pendingSlot
            importError = null
            importing = true // round389: 导入进度 (与 RVC 设置模型导入同款进度条+过程显示)
            importStage = "开始导入…"
            importScope.launch {
                try {
                    val name = when (slot) {
                        0 -> java.io.File(modelRepo.importContentModel(uri) { s -> importStage = s }).name
                        // round427: F0 槽与 RVC 设置同管道 (importF0Model, 内含 rmvpe 冒烟)
                        2 -> java.io.File(modelRepo.importF0Model(uri) { s -> importStage = s }).name
                        else -> modelRepo.importFrom(uri) { s -> importStage = s }.displayName
                    }
                    when (slot) {
                        0 -> modelOne = name
                        1 -> modelTwo = name
                        else -> {
                            modelF0 = name
                            f0SourceBuiltin = false // round526: 导入即切自定义 (repo 已同切)
                        }
                    }
                } catch (e: Throwable) {
                    importError = "导入失败: ${e.message ?: e.javaClass.simpleName}"
                }
                importing = false
            }
        }
    }
    // 存储 = 所有文件访问 (MANAGE_EXTERNAL_STORAGE 跳设置页), 返回时刷新 (round338)
    var storageGranted by remember { mutableStateOf(allFilesAccessGranted()) }
    // 电池白名单 (round427): 加入白名单状态, 返回设置页后刷新
    var batteryGranted by remember { mutableStateOf(batteryWhitelistGranted(context)) }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageGranted = allFilesAccessGranted()
                batteryGranted = batteryWhitelistGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val settingsVm = viewModel<SettingsViewModel>()

    BackHandler {
        if (step > STEP_WELCOME) onStepChange(if (step == STEP_DONE) STEP_APPEARANCE else step - 1) else onExit()
    }

    var rvcBackend by remember { mutableStateOf(repo.inferBackend) }
    val state = OobeUiState(
        step = step,
        lockRemaining = lockRemaining,
        micGranted = micGranted,
        storageGranted = storageGranted,
        notifyGranted = notifyGranted,
        batteryGranted = batteryGranted,
        modelOne = modelOne,
        modelTwo = modelTwo,
        modelF0 = modelF0,
        f0SourceBuiltin = f0SourceBuiltin,
        importError = importError,
        importing = importing,
        importStage = importStage,
        uiMode = LocalUiMode.current,
        rvcBackend = rvcBackend,
    )

    // 箭头放大转场 (round337/338): 点击圆钮 → 黑钮放大成白屏(浅色)/黑屏(深色) → 切步,
    // 第二屏内容淡入 (顺序: ①放大成屏 ②内容淡入)。
    // round338 闪屏修复: ①放大层从【黑】起步且颜色随进度插值到白/黑 (点击瞬间无跳变);
    // ②落定后放大层【再慢淡出】(底下整版同色板已就位, 无缝); ③箭头 glyph 随放大淡出
    val anchor = remember { mutableStateOf(Offset.Unspecified) }
    // round342 展开转场重做 (用户: "不是放大到白屏/黑屏, 只是单纯放大, 也没有曲线"):
    // ①展开层=白(浅色)/黑(深色)整色 (不再色变) ②驱动=【miuix SpringEngine】弹簧
    //   (runSettleAnimation 同源引擎, 非线性沉降) ③自按钮位置非线性展开至全屏
    // 幂等状态机保留 (round339 黑屏根治): 请求计数 + 每次清零重启
    var zoomPhase by remember { mutableIntStateOf(0) } // 0=待机 1=展开中 2=落定(淡出)
    var zoomRequest by remember { mutableIntStateOf(0) }
    var zoomBusy by remember { mutableStateOf(false) } // 同步连点门 (round344)
    var zoomToComplete by remember { mutableStateOf(false) }
    val zoomProgress = remember { mutableFloatStateOf(0f) }
    val zoomFade = remember { Animatable(1f) }
    LaunchedEffect(zoomRequest) {
        if (zoomRequest == 0) return@LaunchedEffect
        zoomPhase = 1
        zoomProgress.floatValue = 0f
        zoomFade.snapTo(1f)
        delay(120) // round346: 先让按钮按压反馈 (Sink 回弹) 播完再展开 — 防盖住
        // miuix 动画函数: 弹簧沉降 (帧钟驱动, Robolectric 可推进) —
        // 同式复刻 miuix SpringEngine/SpringMath (Apache-2.0 compose-miuix-ui; 原类 internal)
        val engine = OobeSpringEngine()
        engine.start(0f, 1f, 0f)
        var lastNanos = 0L
        var elapsed = 0f
        // round389 放慢3倍; round392 ×2; round393 ×2.5 (时标0.6);
        // round396 用户定档: 时标=1.3 (较原速慢 1.3 倍)
        while (isActive && elapsed < 3.9f) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    elapsed += ((now - lastNanos) / 1e9f).coerceIn(0.001f, 0.016f)
                }
                lastNanos = now
            }
            engine.step(0.016f / 1.3f)
            zoomProgress.floatValue = engine.currentPos.toFloat().coerceAtLeast(0f)
            if (abs(1.0 - engine.currentPos) < 0.002 && abs(engine.velocity) < 0.01) break
        }
        zoomProgress.floatValue = 1f
        zoomPhase = 2
        if (zoomToComplete) {
            // 展开成屏 → 主界面 (主页元素入场由 MainActivity 接棒)
            repo.disclaimerAccepted = true
            repo.oobeCompleted = true
            onCompleted()
        } else {
            onStepChange(STEP_DISCLAIMER)
        }
        // round347 闪屏修复: 覆盖层下【瞬时】换页完成后再淡出 — 旧版换页淡入淡出(90ms)
        // 与覆盖层淡出(180ms)重叠 → 欢迎页透出几帧 ("跳回欢迎页")
        delay(60)
        zoomFade.animateTo(0f, tween(220))
        zoomPhase = 0
        zoomBusy = false
    }
    val darkTheme = com.example.kernelsustyleuikit.ui.theme.isInDarkTheme()
    val zoomColor = if (darkTheme) Color.Black else Color.White

    val actions = OobeActions(
        onStart = {
            // 欢迎页圆钮 → 放大成屏 → 免责步 (round339: 请求计数触发, 幂等重启)。
            // round344 连点修复: zoomBusy 同步门 — 转场进行中忽略新点击 (否则每次点击
            // 重启 LaunchedEffect = 动画反复重播)
            if (!zoomBusy && zoomPhase == 0) {
                zoomBusy = true
                zoomToComplete = false
                if (anchor.value != Offset.Unspecified) zoomRequest++ else {
                    zoomBusy = false
                    onStepChange(STEP_DISCLAIMER)
                }
            }
        },
        onAgree = { onStepChange(STEP_PRIVACY) },
        onDecline = onExit,
        onBack = {
            if (step > STEP_WELCOME) {
                if (step == STEP_DISCLAIMER) zoomPhase = 0 // 回欢迎页后重置, 可再次放大
                onStepChange(if (step == STEP_DONE) STEP_APPEARANCE else step - 1)
            } else onExit()
        },
        onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        onRequestStorage = {
            // 所有文件访问 (round338): 跳系统设置页, ON_RESUME 回来刷新状态
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                try {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Exception) {
                }
            }
        },
        onRequestNotify = { notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        onRequestBattery = {
            // 电池白名单 (round427): REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (manifest 已声明),
            // 打不开则退回系统省电设置列表页
            try {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                )
            } catch (e: Exception) {
                try {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {
                }
            }
        },
        onContinuePermissions = { onStepChange(STEP_MODEL) },
        onSelectRvcBackend = { backend ->
            if (backend == "htp" && com.example.kernelsustyleuikit.engine.QnnRuntimePack.readyDir(context) == null) {
                onStepChange(STEP_QNN_CONSENT)
            } else { repo.inferBackend = backend; rvcBackend = backend }
        },
        onQnnInstalled = { repo.inferBackend = "htp"; rvcBackend = "htp"; onStepChange(STEP_APPEARANCE) },
        onImportModel = { slot ->
            pendingSlot = slot
            modelLauncher.launch(arrayOf("*/*"))
        },
        onContinueModels = { onStepChange(STEP_APPEARANCE) },
        onSkipModels = { onStepChange(STEP_APPEARANCE) },
        onSelectUiMode = { settingsVm.setUiMode(it.value) },
        onContinueAppearance = { onStepChange(STEP_DONE) },
        onFinish = {
            // 完成页「开始使用」→ 放大成屏 → 主界面 (round338/339; 写键在放大完成回调)。
            // round344 连点修复: 同 onStart
            if (!zoomBusy && zoomPhase == 0) {
                zoomBusy = true
                zoomToComplete = true
                if (anchor.value != Offset.Unspecified) {
                    zoomRequest++
                } else {
                    zoomBusy = false
                    repo.disclaimerAccepted = true
                    repo.oobeCompleted = true
                    onCompleted()
                }
            }
        },
        onTermsBottomReached = { termsBottomReached = true },
        onAgreePrivacy = { onStepChange(STEP_PERMISSION) },
        onPrivacyBottomReached = { privacyBottomReached = true },
        onSetF0Source = { src ->
            f0SourceBuiltin = src == "builtin"
            modelRepo.inferF0Source = src
        },
    )

    // OOBE 整体: 关于页同款 OS3 渐变辉光背景 + 正弦缓出入场
    // 辉光开关与关于页【完全同源】: isRuntimeShaderSupported && enableBlur && API35+
    // (Robolectric sdk33 天然关 → 无 BgEffect 无限色彩动画循环, 测试不挂)
    val appSettings = remember {
        com.example.kernelsustyleuikit.ui.theme.ThemeController.getAppSettings(
            com.example.kernelsustyleuikit.templateApp
        )
    }
    val enableBlur = com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur.current
    val effectBackground = remember(enableBlur) {
        top.yukonga.miuix.kmp.material.isRuntimeShaderSupported() && enableBlur &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM
    }

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enterAlpha by animateFloatAsState(
        if (entered) 1f else 0f, tween(600, easing = OobeSinOut), label = "enterAlpha",
    )
    // round360 用户: "把oobe的入场改回去" — 撤销 round358 的由上至下, 恢复【自下上浮】
    // (初值为正 = 自底部上方 48dp 上浮归位)
    val enterYBase = with(LocalDensity.current) { 48.dp.toPx() }
    val enterY by animateFloatAsState(
        if (entered) 0f else enterYBase, tween(600, easing = OobeSinOut), label = "enterY",
    )

    com.example.kernelsustyleuikit.ui.theme.MiuixTemplateTheme(appSettings = appSettings) {
        // 辉光 backdrop (round338): 关于页同款 — 辉光注册为 backdrop 层, 欢迎页
        // 箭头钮/字标 textureBlur 与辉光动画同步混色
        val glowBackdrop = rememberLayerBackdrop()
        BgEffectBackground(
            dynamicBackground = effectBackground,
            modifier = Modifier.fillMaxSize(),
            bgModifier = Modifier.layerBackdrop(glowBackdrop),
            isFullSize = true,
            effectBackground = effectBackground,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = enterAlpha
                        translationY = enterY
                    },
            ) {
                CompositionLocalProvider(
                    LocalOobeArrowAnchor provides anchor,
                    LocalOobeGlowBackdrop provides glowBackdrop,
                ) {
                    // 页面切换: Slide-in-from-right (前进) / 镜像 (后退);
                    // 欢迎→免责 = 放大转场接管几何, 内容纯淡入淡出
                    AnimatedContent(
                        targetState = state.step,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            if (initialState == STEP_WELCOME && targetState == STEP_DISCLAIMER) {
                                // round347: 覆盖层下瞬时换页 (板色一致无感); 内容淡入由
                                // TermsPage 自身做 (顺序: ①放大成屏 ②内容淡入)
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                oobePageTransition()
                            }
                        },
                    ) { s ->
                        OobeWizard(state.copy(step = s), actions)
                    }
                }
                // 白(浅色)/黑(深色)屏展开层 (round342): 自按钮位置非线性展开至全屏,
                // 落定后慢淡出 (底下条款页整版同色板接棒, 无缝)
                if (zoomPhase != 0 && zoomFade.value > 0f) {
                    val density = LocalDensity.current
                    val zp = zoomProgress.value
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .offset {
                                    val a = anchor.value
                                    if (a == Offset.Unspecified) IntOffset.Zero
                                    else IntOffset(
                                        (a.x - with(density) { 35.dp.toPx() }).roundToInt(),
                                        (a.y - with(density) { 35.dp.toPx() }).roundToInt(),
                                    )
                                }
                                .size(70.dp)
                                .graphicsLayer {
                                    // round345 闪屏修复: 从钮心【小点】起长;
                                    // round346 覆盖修复: 从 ~0 起长 — 展开层任何时刻
                                    // 不盖住按钮自身的按压反馈动画
                                    val s = 0.02f + 39.98f * zp
                                    scaleX = s
                                    scaleY = s
                                    alpha = zoomFade.value
                                }
                                .clip(CircleShape)
                                .background(zoomColor),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 所有文件访问状态 (round338): API30+ 读 MANAGE_EXTERNAL_STORAGE; 低版本无此概念按已授予;
 * Robolectric 的 Environment.isExternalStorageManager 会 ArrayIndexOutOfBounds → 防御 false
 */
private fun allFilesAccessGranted(): Boolean = try {
    android.os.Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
} catch (e: Throwable) {
    false
}

/**
 * 电池白名单状态 (round427): 读 isIgnoringBatteryOptimizations;
 * 任何异常 (含 Robolectric shadow 缺口) 保守按未加入。
 */
private fun batteryWhitelistGranted(context: android.content.Context): Boolean = try {
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
    pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
} catch (e: Throwable) {
    false
}

/** 步骤进度点 (miuix 主色) */
@Composable
fun OobeStepIndicator(current: Int, modifier: Modifier = Modifier) {
    val active = MiuixTheme.colorScheme.primary
    val inactive = active.copy(alpha = 0.25f)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(STEP_COUNT) { i ->
            val selected = i == current
            Box(
                modifier = Modifier
                    .size(if (selected) 10.dp else 6.dp)
                    .background(if (selected) active else inactive, CircleShape),
            )
        }
    }
}

/**
 * miuix 弹簧引擎 (round342, 用户指定"调用miuix的动画函数"): 同式复刻
 * top.yukonga.miuix.kmp.utils.SpringEngine + SpringMath 沉降数学
 * (原类 internal 不可外用; Copyright 2025 compose-miuix-ui, SPDX Apache-2.0;
 *  参数取其 SpringMath 常数: STANDARD_SPRING_PERIOD=0.4s, CRITICAL_DAMPING_RATIO=1.0)。
 * 半隐式欧拉积分的临界阻尼弹簧 — 非线性沉降曲线。
 */
internal class OobeSpringEngine {
    var currentPos: Double = 0.0
        private set
    var velocity: Double = 0.0
        private set
    private var target: Double = 1.0
    // round346 用户指定展开动画 0.33x: 弹簧周期 0.4s→1.2s (速率 1/3; 原 miuix
    // STANDARD_SPRING_PERIOD=0.4s, 此处按用户观感调整, 欢迎圆钮/开始使用长钮同机)
    private val omega = 2.0 * Math.PI / 1.2
    private val stiffness = omega * omega
    private val damping = 2.0 * omega // CRITICAL_DAMPING_RATIO = 1.0

    fun start(from: Float, to: Float, initialVelocity: Float) {
        currentPos = from.toDouble()
        target = to.toDouble()
        velocity = initialVelocity.toDouble()
    }

    fun step(dt: Float) {
        val h = dt.toDouble()
        val accel = -stiffness * (currentPos - target) - damping * velocity
        velocity += accel * h
        currentPos += velocity * h
    }
}

/** cubicOut 缓动 (0.33, 1, 0.68, 1) */
internal val OobeCubicOut = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

/** sinOut 缓动 (正弦缓出, 0.39, 0.575, 0.565, 1) */
internal val OobeSinOut = CubicBezierEasing(0.39f, 0.575f, 0.565f, 1f)

/**
 * miuix-nav NavTransitions 预设曲线 (round339, 用户指定: 共享元素转场换此曲线) —
 * 复刻自 miuix-navigation3-ui 0.9.3 NavDisplay.kt: NavAnimationEasing =
 * NavTransitionEasing(0.8f, 0.95f) (阻尼弹簧: response=0.8, damping=0.95;
 * 原类 internal 不可外用, 公式同式复刻 — Copyright 2025 compose-miuix-ui, SPDX Apache-2.0)。
 */
internal val OobeNavEasing = object : androidx.compose.animation.core.Easing {
    private val omega = 2.0 * Math.PI / 0.8
    private val k = omega * omega
    private val c = 0.95 * 4.0 * Math.PI / 0.8
    private val w = (Math.sqrt(4.0 * k - c * c) / 2.0)
    private val r = (-c / 2.0)
    private val c2 = (r / w)

    override fun transform(fraction: Float): Float {
        val t = fraction.toDouble()
        val decay = Math.exp(r * t)
        return (decay * (-Math.cos(w * t) + c2 * Math.sin(w * t)) + 1.0).toFloat()
    }
}

/**
 * 页面转场 — 前进 = 新页自右滑入+淡入, 旧页左滑出+淡出; 后退镜像 (Slide-in-from-right)。
 */
internal fun AnimatedContentTransitionScope<Int>.oobePageTransition(): ContentTransform {
    val enterX = if (targetState > initialState) 1 else -1
    return (slideInHorizontally(tween(420, easing = OobeCubicOut)) { it * enterX } +
            fadeIn(tween(320, delayMillis = 60))) togetherWith
            (slideOutHorizontally(tween(300, easing = OobeSinOut)) { -it * enterX } +
                    fadeOut(tween(180)))
}
