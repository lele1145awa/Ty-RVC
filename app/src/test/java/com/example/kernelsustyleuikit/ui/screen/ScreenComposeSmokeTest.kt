package com.example.kernelsustyleuikit.ui.screen

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.example.kernelsustyleuikit.data.repository.RvcModel
import com.example.kernelsustyleuikit.permission.PermissionState
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertMaterial
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertMiuix
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertScreenActions
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertUiState
import com.example.kernelsustyleuikit.ui.screen.colorpalette.ColorPaletteScreenActions
import com.example.kernelsustyleuikit.ui.screen.colorpalette.ColorPaletteScreenMaterial
import com.example.kernelsustyleuikit.ui.screen.colorpalette.ColorPaletteScreenMiuix
import com.example.kernelsustyleuikit.ui.screen.colorpalette.ColorPaletteUiState
import com.example.kernelsustyleuikit.ui.screen.about.AboutScreenActions
import com.example.kernelsustyleuikit.ui.screen.about.AboutScreenMaterial
import com.example.kernelsustyleuikit.ui.screen.about.AboutScreenMiuix
import com.example.kernelsustyleuikit.ui.screen.about.AboutUiState
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.navigation3.Route
import com.example.kernelsustyleuikit.ui.navigation3.rememberNavigator
import com.example.kernelsustyleuikit.ui.screen.permission.PermissionScreen
import com.example.kernelsustyleuikit.ui.screen.about.LicensesScreen
import com.example.kernelsustyleuikit.ui.screen.about.ThanksScreen
import com.example.kernelsustyleuikit.ui.screen.home.HomeActions
import com.example.kernelsustyleuikit.ui.screen.home.HomePagerMaterial
import com.example.kernelsustyleuikit.ui.screen.home.HomePagerMiuix
import com.example.kernelsustyleuikit.ui.screen.home.HomeUiState
import com.example.kernelsustyleuikit.ui.screen.home.SystemInfo
import com.example.kernelsustyleuikit.ui.screen.inference.InferenceUiState
// round520 父子页: RvcMiuix/RvcMaterial 整页重写为父页+四子页, 通配引入
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcScreenActions
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcAdvancedMaterial
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcAdvancedMiuix
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcModelsMaterial
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcModelsMiuix
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcOutputMaterial
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcOutputMiuix
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcParamsMaterial
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcParamsMiuix
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcSettingsMaterial
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcSettingsMiuix
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import com.example.kernelsustyleuikit.ui.LocalMainPagerState
import com.example.kernelsustyleuikit.ui.component.bottombar.NavigationRailMaterial
import com.example.kernelsustyleuikit.ui.component.bottombar.BottomBarMiuix
import com.example.kernelsustyleuikit.ui.component.bottombar.rememberMainPagerState
import com.example.kernelsustyleuikit.ui.component.bottombar.NavigationRailMiuix
import com.example.kernelsustyleuikit.ui.theme.LocalEnableFloatingBottomBar
import com.example.kernelsustyleuikit.ui.theme.LocalEnableFloatingBottomBarBlur
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.theme.LocalFloatingBottomBarStyle
import com.example.kernelsustyleuikit.ui.viewmodel.MainPagerConfig
import com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel
import com.example.kernelsustyleuikit.ui.screen.models.ModelsMaterial
import com.example.kernelsustyleuikit.ui.screen.models.ModelsMiuix
import com.example.kernelsustyleuikit.ui.screen.models.ModelsScreenActions
import com.example.kernelsustyleuikit.ui.screen.models.ModelsUiState
import com.example.kernelsustyleuikit.ui.screen.settings.SettingsUiState
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.example.kernelsustyleuikit.ui.util.LatestVersionInfo
import com.materialkolor.dynamiccolor.ColorSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/**
 * 双UI界面组合冒烟 (Robolectric + Compose): 这些叶子组件此前只编译从未被执行过 —
 * 首次组合即验证: 主题包裹、字符串引用、组件参数、分支渲染 (进行中/结果/删除对话框)。
 * LocalEnableBlur 默认 false → 无模糊路径 (Robolectric 无 GPU)。
 * 状态与动作为哑对象; 断言=不抛异常 + 关键文案存在 (round313起: 7个组合冒烟从"不崩"
 * 升级为"渲染对" — 状态字符串直接当断言锚, 与注入值同源不怕资源漂移)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ScreenComposeSmokeTest {

    @get:Rule
    val rule = createComposeRule()

    private val convertActions = ConvertScreenActions(
        onPickInput = {},
        onConvert = {},
        onCancel = {},
        onPlayToggle = {},
        onSave = {},
        onRefresh = {},
        onBack = {},
    )

    private val modelsActions = ModelsScreenActions(
        onImport = {},
        onSelect = {},
        onDeleteRequest = {},
        onDeleteConfirm = {},
        onDeleteDismiss = {},
        onBack = {},
    )

    private val sampleModel = RvcModel(
        id = "smoke_rvc",
        displayName = "冒烟模型",
        filePath = "/data/smoke.onnx",
        sizeBytes = 117_735_556,
        importedAt = 1L,
        inputNames = listOf("phone", "phone_lengths", "pitch", "sid", "nsff0"),
        outputNames = listOf("audio"),
        sampleRate = 48000,
    )

    // ---- Material ----

    @Test
    fun convertMaterialIdle() {
        rule.setContent {
            MaterialTheme {
                ConvertMaterial(ConvertUiState(), convertActions, playing = false)
            }
        }
        // round313: 补内容断言 — 空态必须真的渲染输入行 (此前只验"不崩")
        rule.onAllNodes(hasText("输入音频", substring = true)).onFirst().assertExists()
    }

    @Test
    fun convertMaterialRunningAndResult() {
        rule.setContent {
            MaterialTheme {
                ConvertMaterial(
                    uiState = ConvertUiState(
                        inputName = "a.wav",
                        inputInfo = "a.wav · 2.0 s · 44100 Hz",
                        voiceModelName = "冒烟模型",
                        contentReady = true,
                        settingsSummary = "T=256 · HTP (NPU) · burst · 输出原生",
                        running = true,
                        stage = "合成 (1/2)",
                        resultPath = "/tmp/x.wav",
                        canPlay = true,
                        message = "转换完成 · 2.0 s · 48000 Hz",
                    ),
                    actions = convertActions,
                    playing = true,
                )
            }
        }
        // round313: 进行中(阶段)与结果(消息)两条状态文案都必须在
        rule.onAllNodes(hasText("合成 (1/2)", substring = true)).onFirst().assertExists()
        rule.onAllNodes(hasText("转换完成", substring = true)).onFirst().assertExists()
    }

    @Test
    fun modelsMaterialWithDeleteDialog() {
        rule.setContent {
            MaterialTheme {
                ModelsMaterial(
                    uiState = ModelsUiState(
                        models = listOf(sampleModel),
                        selectedId = "smoke_rvc",
                        deletingId = "smoke_rvc",
                    ),
                    actions = modelsActions,
                )
            }
        }
        // round313: 列表行真的渲染 (对话框本体在ModelsScreen层, 叶子只到行级 — 见round191)
        rule.onAllNodes(hasText("冒烟模型", substring = true)).onFirst().assertExists()
    }

    @Test
    fun modelsMaterialImportingShowsProgress() {
        rule.setContent {
            MaterialTheme {
                ModelsMaterial(
                    uiState = ModelsUiState(
                        importing = true,
                        importStage = "试运行校验 (CPU)…",
                    ),
                    actions = modelsActions,
                )
            }
        }
        // round313: 导入中的阶段文案必须真的渲染
        rule.onAllNodes(hasText("试运行校验", substring = true)).onFirst().assertExists()
    }

    /** round315父子屏: 变声转换页带"RVC设置"子屏入口行 (onOpenSettings非null才渲染) */
    @Test
    fun convertMaterialShowsSettingsRowWhenProvided() {
        rule.setContent {
            MaterialTheme {
                ConvertMaterial(
                    uiState = ConvertUiState(),
                    actions = convertActions,
                    playing = false,
                    showBack = false, // tab落地形态: 无返回键
                    onOpenSettings = {},
                )
            }
        }
        rule.onAllNodesWithText("RVC设置").onFirst().assertExists()
    }

    // ---- Miuix ----

    @Test
    fun convertMiuixIdleWithResult() {
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(
                        inputName = "a.wav",
                        inputInfo = "a.wav · 2.0 s · 44100 Hz",
                        voiceModelName = "冒烟模型",
                        contentReady = false,
                        settingsSummary = "T=256 · CPU · 输出44100 Hz",
                        canPlay = true,
                        message = "已取消转换",
                    ),
                    actions = convertActions,
                    playing = false,
                )
            }
        }
        // round313: 输入行 + 取消消息都必须真的渲染
        rule.onAllNodes(hasText("输入音频", substring = true)).onFirst().assertExists()
        rule.onAllNodes(hasText("已取消转换", substring = true)).onFirst().assertExists()
    }

    @Test
    fun convertMiuixRunning() {
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(running = true, stage = "编译 NPU 模型 (首次约60秒)…"),
                    actions = convertActions,
                    playing = false,
                )
            }
        }
        // round313: 进行中阶段文案必须真的渲染
        rule.onAllNodes(hasText("编译 NPU 模型", substring = true)).onFirst().assertExists()
    }

    @Test
    fun modelsMaterialMiuixWithDeleting() {
        rule.setContent {
            MiuixTheme {
                ModelsMiuix(
                    uiState = ModelsUiState(
                        models = listOf(sampleModel),
                        selectedId = "",
                        deletingId = "smoke_rvc",
                        message = "导入失败: 输入不兼容: 缺少 sid",
                        messageIsError = true,
                    ),
                    actions = modelsActions,
                )
            }
        }
        // round313: 错误消息必须真的渲染 (叶子ModelsMiuix为单item懒柱, 顶层即组合)
        rule.onAllNodes(hasText("导入失败", substring = true)).onFirst().assertExists()
    }

    // ---- Home (变声转换入口卡, 双UI) ----

    private fun homeState() = HomeUiState(
        checkUpdateEnabled = true,
        latestVersionInfo = LatestVersionInfo(),
        currentAppVersionCode = 100060,
        systemInfo = SystemInfo(appVersion = "0.0.60"),
    )

    private val homeActions = HomeActions(
        onPermissionsClick = {},
        onOpenUrl = {},
    )

    /** round304: 变声转换入口卡移入RVC页 → 主页不再组合该卡 (回归: 防止入口两处重复) */
    @Test
    fun homeMaterialNoConvertEntry() {
        rule.setContent {
            MaterialTheme {
                HomePagerMaterial(
                    state = homeState(),
                    permissionState = PermissionState(), // 全未授权 → 权限卡警示分支
                    actions = homeActions,
                    bottomInnerPadding = 0.dp,
                )
            }
        }
        assertTrue(
            "主页不应再有变声转换入口卡 (round304已移入RVC页)",
            rule.onAllNodesWithText("Voice conversion").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun homeMiuixNoConvertEntry() {
        rule.setContent {
            MiuixTheme {
                HomePagerMiuix(
                    state = homeState(),
                    permissionState = PermissionState(),
                    actions = homeActions,
                    bottomInnerPadding = 0.dp,
                )
            }
        }
        assertTrue(
            "主页不应再有变声转换入口卡 (round304已移入RVC页)",
            rule.onAllNodesWithText("Voice conversion").fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * RVC页交互闭环 (round311: 原为Inference页, 该页整页删除后改指RVC页同组件):
     * 内联开关点击 → 回调 (UI→action 这一跳; action→prefs→引擎 已由 InferenceViewModelTest /
     * ConvertViewModelTest.nonDefaultSettingsReachEngine 覆盖)。
     * 下拉选项在 Robolectric 下测不了 — 诊断实证: OverlayDropdownPreference 的行文本含
     * "标题|summary|当前值", 行点击前后语义树完全一致 (选项在独立窗口, 不进组合树) → 只能真机验。
     */
    @Test
    fun rvcBurstSwitchToggleReachesActionCallback() {
        var gotBurst: Boolean? = null
        rule.setContent {
            MiuixTheme {
                // round520 父子页: 爆发开关/滑条在转换参数子页
                RvcParamsMiuix(
                    rvcState = RvcViewModel.RvcUiState(),
                    uiState = InferenceUiState(), // burst 默认 true
                    actions = rvcActions.copy(onSetBurst = { gotBurst = it }),
                )
            }
        }
        // "Burst mode" 行在转换参数分区 (懒组合可能首屏外) → 先滚到再点 (round268同法)
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("爆发模式"))
        rule.onNode(hasText("爆发模式", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("开关回调应收到 false", false, gotBurst)
        // round520 新设置项渲染锚 (滑条行: 变调/响度跟随/线程数)
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("响度跟随"))
        rule.onAllNodesWithText("响度跟随").onFirst().assertExists()
        rule.onAllNodesWithText("CPU 线程数").onFirst().assertExists()
    }

    /** 错误横幅分支: messageIsError=true → 红色错误文案 (此前两UI的该分支从未组合过) */
    @Test
    fun convertErrorBannerRenders() {
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(message = "转换失败: boom", messageIsError = true),
                    actions = ConvertScreenActions(
                        onPickInput = {},
                                onConvert = {},
                        onCancel = {},
                        onPlayToggle = {},
                        onSave = {},
                        onRefresh = {},
                        onBack = {},
                    ),
                    playing = false,
                )
            }
        }
        assertTrue(
            "错误横幅文案应在树中",
            rule.onAllNodesWithText("转换失败: boom").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    /** 模型页交互: 导入行("导入模型") + 模型行(选中) 点击 → onImport/onSelect 回调 (单语言中文 round390) */
    @Test
    fun modelsImportAndSelectRowsReachCallbacks() {
        var imported = false
        var selected: String? = null
        rule.setContent {
            MiuixTheme {
                ModelsMiuix(
                    uiState = ModelsUiState(models = listOf(sampleModel), selectedId = ""),
                    actions = ModelsScreenActions(
                        onImport = { imported = true },
                        onSelect = { selected = it },
                        onDeleteRequest = {},
                        onDeleteConfirm = {},
                        onDeleteDismiss = {},
                        onBack = {},
                    ),
                )
            }
        }
        rule.onNode(hasText("导入模型", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("导入应回调", true, imported)

        rule.onNode(hasText("冒烟模型", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("选中应回调", "smoke_rvc", selected)
    }

    /** 结果区交互: 播放行("播放结果")/保存行("保存 WAV")点击 → onPlayToggle/onSave 回调 */
    @Test
    fun convertResultActionsReachCallbacks() {
        var played = false
        var saved = false
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(canPlay = true),
                    actions = ConvertScreenActions(
                        onPickInput = {},
                                onConvert = {},
                        onCancel = {},
                        onPlayToggle = { played = true },
                        onSave = { saved = true },
                        onRefresh = {},
                        onBack = {},
                    ),
                    playing = false,
                )
            }
        }
        rule.onNode(hasText("播放结果", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("播放应回调", true, played)

        rule.onNode(hasText("保存 WAV", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("保存应回调", true, saved)
    }

    /** 转换页交互: 开始行点击 → onConvert 回调 (UI→action) */
    @Test
    fun convertStartRowClickReachesAction() {
        var started = false
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(inputInfo = "a.wav · 1.0 s · 16000 Hz"),
                    actions = ConvertScreenActions(
                        onPickInput = {},
                                onConvert = { started = true },
                        onCancel = {},
                        onPlayToggle = {},
                        onSave = {},
                        onRefresh = {},
                        onBack = {},
                    ),
                    playing = false,
                )
            }
        }
        rule.onNode(hasText("开始转换", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("开始转换应回调", true, started)
    }

    /** 转换页交互: 运行中取消行点击 → onCancel 回调 */
    @Test
    fun convertCancelRowClickReachesAction() {
        var cancelled = false
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(running = true, stage = "推理中…"),
                    actions = ConvertScreenActions(
                        onPickInput = {},
                                onConvert = {},
                        onCancel = { cancelled = true },
                        onPlayToggle = {},
                        onSave = {},
                        onRefresh = {},
                        onBack = {},
                    ),
                    playing = false,
                )
            }
        }
        rule.onNode(hasText("取消", substring = true) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("取消应回调", true, cancelled)
    }

    /** round305: 暂存录音存在 → 实时区块出现"保存录音"导出行 (Material) */
    @Test
    fun convertMaterialLiveSaveRowAppears() {
        rule.setContent {
            MaterialTheme {
                ConvertMaterial(
                    uiState = ConvertUiState(),
                    actions = convertActions,
                    playing = false,
                    liveState = com.example.kernelsustyleuikit.ui.viewmodel.LiveViewModel.LiveUiState(
                        recordedPath = "/data/data/x/files/live_rec/live_out.wav",
                    ),
                    onToggleLive = {},
                    onSaveLive = {},
                )
            }
        }
        rule.onAllNodesWithText("保存录音").onFirst().assertExists()
    }

    /** round305: 同上 (Miuix — live Card内ArrowPreference) */
    @Test
    fun convertMiuixLiveSaveRowAppears() {
        rule.setContent {
            MiuixTheme {
                ConvertMiuix(
                    uiState = ConvertUiState(),
                    actions = convertActions,
                    playing = false,
                    liveState = com.example.kernelsustyleuikit.ui.viewmodel.LiveViewModel.LiveUiState(
                        recordedPath = "/data/data/x/files/live_rec/live_out.wav",
                    ),
                    onToggleLive = {},
                    onSaveLive = {},
                )
            }
        }
        rule.onAllNodesWithText("保存录音").onFirst().assertExists()
    }

    /** round307: 实时运行态带滑窗均/峰读数 (⑤延迟埋点 — 真机<500ms判读文案) */
    @Test
    fun convertMaterialLiveRunningShowsHopStats() {
        rule.setContent {
            MaterialTheme {
                ConvertMaterial(
                    uiState = ConvertUiState(),
                    actions = convertActions,
                    playing = false,
                    liveState = com.example.kernelsustyleuikit.ui.viewmodel.LiveViewModel.LiveUiState(
                        running = true,
                        lastConvertMs = 320,
                        avgConvertMs = 300,
                        maxConvertMs = 410,
                    ),
                    onToggleLive = {},
                    onSaveLive = {},
                )
            }
        }
        rule.onAllNodes(hasText("峰410", substring = true)).onFirst().assertExists()
        // round427: "（目标<500）"按用户指示删去 → 不应再出现该片段
        assertTrue(
            "实时小字不应再带 目标<500",
            rule.onAllNodes(hasText("目标<500", substring = true)).fetchSemanticsNodes().isEmpty(),
        )
    }

    /** round320: 内容模型导入先弹说明弹窗 (格式/后缀/不支持什么), 确认才进选择器 */
    @Test
    fun rvcContentImportShowsInfoDialog() {
        rule.setContent {
            MaterialTheme {
                // round520 父子页: 内容模型导入弹窗在模型管理子页
                RvcModelsMaterial(
                    rvcState = RvcViewModel.RvcUiState(),
                    uiState = InferenceUiState(),
                    actions = rvcActions,
                )
            }
        }
        rule.onAllNodes(hasText("未导入", substring = true) and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        rule.onAllNodesWithText("导入内容模型").onFirst().assertExists() // 弹窗标题 (translatable=false)
        rule.onAllNodesWithText("去选择文件").onFirst().assertExists()   // 确认钮
        rule.onAllNodesWithText(".onnx", substring = true).onFirst().assertExists() // 格式说明
        // round526: F0 来源下拉渲染锚 (内置 FCPE 默认)
        rule.onAllNodesWithText("F0 来源").onFirst().assertExists()
    }

    private val rvcActions = RvcScreenActions(
        onBack = {},
        onImportContent = {},
        onImportF0 = {},
        onRefresh = {},
        onOpenModels = {},
        onSetChunkT = {},
        onSetBackend = {},
        onSetFp16 = {},
        onSetBurst = {},
        onSetOutputSampleRate = {},
        // round520 新设置项与父子页跳转
        onSetZNoise = {},
        onSetF0UpKey = {},
        onSetRmsMixRate = {},
        onSetCpuThreads = {},
        onSetPadSec = {},
        onSetReleaseExtractor = {},
        onOpenRvcModels = {},
        onOpenRvcParams = {},
        onOpenRvcOutput = {},
        onOpenRvcAdvanced = {},
    )

    /** RVC设置父页 (round520 父子页): Material 四分类入口渲染 + 顶栏标题断言 */
    @Test
    fun rvcMaterialSectionsRender() {
        rule.setContent {
            MaterialTheme {
                RvcSettingsMaterial(
                    rvcState = RvcViewModel.RvcUiState(
                        contentReady = true,
                        contentName = "contentvec_v2.onnx",
                        modelReady = true,
                        modelName = "冒烟模型",
                        modelDetail = "48000 Hz · 112 MB",
                    ),
                    uiState = InferenceUiState(),
                    actions = rvcActions,
                )
            }
        }
        // 顶栏标题 (round520 父页: RVC设置)
        rule.onAllNodesWithText("RVC设置").onFirst().assertExists()
        // 四分类入口直接断言
        rule.onAllNodesWithText("模型管理").onFirst().assertExists()
        rule.onAllNodesWithText("转换参数").onFirst().assertExists()
        rule.onAllNodesWithText("输出").onFirst().assertExists()
        rule.onAllNodesWithText("高级选项").onFirst().assertExists()
    }

    /** RVC设置父页: Miuix 四分类入口渲染 (懒组合须滚动) */
    @Test
    fun rvcMiuixSectionsRender() {
        rule.setContent {
        MiuixTheme {
            RvcSettingsMiuix(
                rvcState = RvcViewModel.RvcUiState(),
                uiState = InferenceUiState(),
                actions = rvcActions,
            )
        }
        }
        rule.onAllNodesWithText("RVC设置").onFirst().assertExists()
        rule.onAllNodes(hasScrollAction()).onFirst()
            .performScrollToNode(hasText("高级选项"))
        rule.onAllNodesWithText("高级选项").onFirst().assertExists()
    }

    /** round520: 输出子页 (Miuix) 渲染锚 */
    @Test
    fun rvcOutputSectionRenders() {
        rule.setContent {
            MiuixTheme {
                RvcOutputMiuix(
                    rvcState = RvcViewModel.RvcUiState(),
                    uiState = InferenceUiState(),
                    actions = rvcActions,
                )
            }
        }
        rule.onAllNodesWithText("输出采样率").onFirst().assertExists()
    }

    /** round520: 高级选项子页 (Miuix) 渲染锚 — 边缘填充滑条 + 提取后释放开关 */
    @Test
    fun rvcAdvancedSectionRenders() {
        rule.setContent {
            MiuixTheme {
                RvcAdvancedMiuix(
                    rvcState = RvcViewModel.RvcUiState(),
                    uiState = InferenceUiState(),
                    actions = rvcActions,
                )
            }
        }
        rule.onAllNodesWithText("边缘填充").onFirst().assertExists()
        rule.onAllNodesWithText("提取后释放").onFirst().assertExists()
    }
    /** 导航栏(rail, 横屏形态)也含RVC tab — NavigationRailMaterial的items编辑(round266)此前零覆盖 */
    @Test
    fun navigationRailMaterialShowsAllTabs() {
        rule.setContent {
            val pagerState = rememberPagerState(pageCount = { MainPagerConfig.PAGE_COUNT })
            val mainPagerState = rememberMainPagerState(pagerState)
            CompositionLocalProvider(LocalMainPagerState provides mainPagerState) {
                MaterialTheme { NavigationRailMaterial() }
            }
        }
        rule.onAllNodesWithText("主页").onFirst().assertExists()
        rule.onAllNodesWithText("RVC").onFirst().assertExists()
        rule.onAllNodesWithText("设置").onFirst().assertExists()
    }

    /** Miuix导航栏(共用BottomBarDestination enum)同验 — enum插入(round266)的消费端覆盖 */
    @Test
    fun navigationRailMiuixShowsAllTabs() {
        rule.setContent {
            val pagerState = rememberPagerState(pageCount = { MainPagerConfig.PAGE_COUNT })
            val mainPagerState = rememberMainPagerState(pagerState)
            CompositionLocalProvider(LocalMainPagerState provides mainPagerState) {
                MiuixTheme { NavigationRailMiuix(blurBackdrop = null) }
            }
        }
        rule.onAllNodesWithText("主页").onFirst().assertExists()
        rule.onAllNodesWithText("RVC").onFirst().assertExists()
        rule.onAllNodesWithText("设置").onFirst().assertExists()
    }

    // ---- 主题设置页 (round452: 0.0.196 用户批改契约锁 — 删行墓碑 + 悬浮底栏开关门控) ----

    private fun themeState(floating: Boolean, monet: Boolean = false, glass: Boolean = true, style: Int = 0) = ColorPaletteUiState(
        uiState = SettingsUiState(
            miuixMonet = monet,
            enableFloatingBottomBar = floating,
            floatingBottomBarStyle = style,
            enableFloatingBottomBarBlur = glass,
        ),
        currentColorMode = ColorMode.SYSTEM,
        currentPaletteStyle = PaletteStyle.TonalSpot,
        currentColorSpec = ColorSpec.SpecVersion.Default,
    )

    private fun themeActions(onFloating: (Boolean) -> Unit = {}) = ColorPaletteScreenActions(
        onBack = {},
        onSetThemeMode = {},
        onSetMiuixMonet = {},
        onSetKeyColor = {},
        onSetColorMode = {},
        onSetColorStyle = {},
        onSetColorSpec = {},
        onSetEnableBlur = {},
        onSetEnableFloatingBottomBar = onFloating,
        onSetEnableFloatingBottomBarBlur = {},
        onSetFloatingBottomBarStyle = {},
        onSetEnablePredictiveBack = {},
        onSetPageScale = {},
    )

    /** 0.0.196 用户批改删除的行 — 墓碑断言 (防回潮); 两形态同锁 */
    private fun assertDeletedThemeRowsGone() {
        for (gone in listOf("纯黑背景", "导航角标", "描述最大行数", "滑动返回手势", "页面手势拦截模式")) {
            assertTrue("$gone 应已删除 (0.0.196 用户批改)", rule.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun colorPaletteMiuixRowsRenderAndDeletedRowsGone() {
        rule.setContent { MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = false), themeActions()) } }
        // 锚: 界面缩放 (界面分组常显行; "色彩风格"在 Monet 门控块内, 哑状态不开 Monet)
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("界面缩放"))
        rule.onAllNodesWithText("界面缩放").onFirst().assertExists()
        // LazyColumn 视口: 导航分组在折叠线下 → 先滚到 (顺带让列表尾部进组合, 墓碑断言才够力)
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("悬浮底栏"))
        rule.onAllNodesWithText("悬浮底栏").onFirst().assertExists()
        assertDeletedThemeRowsGone()
        // round470 (用户选定: 点悬浮底栏卡片弹出两子卡) — 收起态两子卡隐藏
        assertTrue("收起态样式卡应隐藏", rule.onAllNodesWithText("样式").fetchSemanticsNodes().isEmpty())
        assertTrue("收起态液态玻璃卡应隐藏", rule.onAllNodesWithText("液态玻璃").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun colorPaletteMiuixFloatingBarCardsShowWhenEnabled() {
        // round500: 液态玻璃开关仅样式=玻璃显示 (style=1)
        rule.setContent { MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = true, style = 1), themeActions()) } }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("样式"))
        // round472: 开关已开 → 两卡自动弹出 (Monet 同款门控)
        rule.onAllNodesWithText("样式").onFirst().assertExists()
        rule.onAllNodesWithText("液态玻璃").onFirst().assertExists()
    }

    @Test
    fun colorPaletteMiuixFloatingSwitchReachesAction() {
        var got: Boolean? = null
        rule.setContent {
            MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = false), themeActions(onFloating = { got = it })) }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("悬浮底栏"))
        // round470: 启停开关移至卡右端 (行点击=展开) — 按祖先文本定位开关 (页面另有
        // Monet 开关同为 toggleable, 直接 isToggleable().onFirst() 会误撞它)
        rule.onAllNodes(isToggleable() and hasAnyAncestor(hasText("悬浮底栏", substring = true)))
            .onFirst().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("悬浮底栏开关应回调 true", true, got)
    }

    @Test
    fun colorPaletteMaterialRowsRenderAndDeletedRowsGone() {
        rule.setContent { MaterialTheme { ColorPaletteScreenMaterial(themeState(floating = false), themeActions()) } }
        rule.onAllNodesWithText("色彩风格").onFirst().assertExists()
        assertDeletedThemeRowsGone()
    }

    /**
     * round456: 0.0.197 悬浮底栏三态组合覆盖 (素色胶囊 / 平玻璃 / 液态玻璃) —
     * 主 UI 关键件此前零测试; 四态遍历含非悬浮旧样式 (用户: 默认态)。图形路径
     * (drawBackdrop/edgeStroke) 在 Robolectric 软件画布上须不崩 — 崩=此测即警报。
     */
    @Test
    fun bottomBarMiuixAllFourStatesCompose() {
        val states = listOf(
            Triple(false, 0, true), // 默认态: 非悬浮旧样式 (用户批改)
            Triple(true, 0, true),  // 素色胶囊
            Triple(true, 1, false), // 平玻璃 (样式iOS + 液态玻璃关)
            Triple(true, 1, true),  // 液态玻璃全套
        )
        rule.setContent {
            MiuixTheme {
                androidx.compose.foundation.layout.Column {
                    for ((floating, style, glass) in states) {
                        CompositionLocalProvider(
                            LocalMainPagerState provides rememberMainPagerState(rememberPagerState(pageCount = { MainPagerConfig.PAGE_COUNT })),
                            LocalEnableFloatingBottomBar provides floating,
                            LocalEnableFloatingBottomBarBlur provides glass,
                            LocalFloatingBottomBarStyle provides style,
                        ) {
                            BottomBarMiuix(blurBackdrop = null, backdrop = rememberLayerBackdrop(), modifier = Modifier)
                        }
                    }
                }
            }
        }
        // 每态一条底栏 → 四个"主页"标签 = 四态全部组合成功 (含玻璃图形路径不崩)
        assertEquals("四态都应渲染 (每态一条底栏)", 4, rule.onAllNodesWithText("主页").fetchSemanticsNodes().size)
    }

    /**
     * round462: Monet 门控块组合覆盖 — 键色/色式/色规 (0.0.196 icon 批 + 0.0.459 键色
     * 推导标签) 在 miuixMonet=false 的既有冒烟里从不组合, 本测开 Monet 让推导路径真跑。
     */
    @Test
    fun colorPaletteMiuixMonetBlockRendersWithDerivedLabels() {
        rule.setContent {
            MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = false, monet = true), themeActions()) }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("强调色"))
        rule.onAllNodesWithText("强调色").onFirst().assertExists()
        rule.onAllNodesWithText("色彩风格").onFirst().assertExists()
        rule.onAllNodesWithText("色彩标准").onFirst().assertExists()
        // 推导标签哨兵: 强调色下拉首项=默认标签 (推导循环产出, 非硬编码清单)
        rule.onAllNodesWithText("默认").onFirst().assertExists()
    }

    /** round472 (用户: 做成 Monet 同款开关门控) — 开关开→自动弹出两卡, 关→收回 */
    @Test
    fun colorPaletteMiuixBottomBarCardsFollowSwitch() {
        // uiState 须可变: 点开关回调改 state 驱动 AnimatedVisibility 弹收 (静态死值永不弹)
        // round500: 液态玻璃开关仅样式=玻璃显示 → style=1 (两卡断言)
        val state = androidx.compose.runtime.mutableStateOf(themeState(floating = false, style = 1))
        val actions = themeActions(onFloating = {
            state.value = state.value.copy(uiState = state.value.uiState.copy(enableFloatingBottomBar = it))
        })
        rule.setContent {
            MiuixTheme { ColorPaletteScreenMiuix(state.value, actions) }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("悬浮底栏"))
        assertTrue("关→两卡隐藏", rule.onAllNodesWithText("液态玻璃").fetchSemanticsNodes().isEmpty())
        // 点行开开关 → 自动弹出 (Monet 同款)
        rule.onAllNodes(hasText("悬浮底栏") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onAllNodesWithText("液态玻璃").onFirst().assertExists()
        // 再点关开关 → 收回
        rule.onAllNodes(hasText("悬浮底栏") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        assertTrue("关→收回", rule.onAllNodesWithText("液态玻璃").fetchSemanticsNodes().isEmpty())
    }

    /** round472 (两子卡独立互不包括) — 开关开 (glass=false) 两卡都在 */
    @Test
    fun colorPaletteMiuixGlassAndStyleIndependent() {
        rule.setContent {
            MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = true, glass = false, style = 1), themeActions()) }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("液态玻璃"))
        rule.onAllNodesWithText("液态玻璃").onFirst().assertExists()
        rule.onAllNodesWithText("样式").onFirst().assertExists()
    }

    /** round472: 顶栏 KSU 原生渐进模糊组合哨兵 (progressiveBlur=true) */
    @Test
    fun topBarGlassBlurComposesWithBlurEnabled() {
        rule.setContent {
            CompositionLocalProvider(LocalEnableBlur provides true) {
                MiuixTheme { ColorPaletteScreenMiuix(themeState(floating = false), themeActions()) }
            }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("界面缩放"))
        rule.onAllNodesWithText("界面缩放").onFirst().assertExists()
    }

    /**
     * round465: About 家族组合锁 — 0.0.196 两卡上移批改 + round433 子页入口是用户指令屏,
     * 此前唯一无冒烟覆盖的屏族 (布局/色相无法语义断言, 行渲染锚定到位即可)。
     */
    @Test
    fun aboutMaterialRendersEntryRows() {
        rule.setContent {
            MaterialTheme {
                AboutScreenMaterial(
                    AboutUiState(title = "关于", appName = "Ty RVC", versionName = "0.0.0"),
                    AboutScreenActions(onBack = {}, onOpenLink = {}),
                )
            }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("项目引用"))
        rule.onAllNodesWithText("项目引用").onFirst().assertExists()
        rule.onAllNodesWithText("感谢名单").onFirst().assertExists()
    }

    @Test
    fun aboutMiuixRendersEntryRows() {
        rule.setContent {
            MiuixTheme {
                AboutScreenMiuix(
                    AboutUiState(title = "关于", appName = "Ty RVC", versionName = "0.0.0"),
                    AboutScreenActions(onBack = {}, onOpenLink = {}),
                )
            }
        }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("项目引用"))
        rule.onAllNodesWithText("项目引用").onFirst().assertExists()
        rule.onAllNodesWithText("感谢名单").onFirst().assertExists()
    }

    /**
     * round466: PermissionScreen 组合锁 — 全 app 最后一个无冒烟屏 (双形态+真实接线:
     * PermissionManager 状态源 + 权限行)。双形态单组合堆叠 (setContent 每测一次)。
     */
    @Test
    fun permissionScreenComposesInBothUiModes() {
        rule.setContent {
            val navigator = rememberNavigator(Route.Permissions)
            Column {
                CompositionLocalProvider(LocalNavigator provides navigator, LocalUiMode provides UiMode.Miuix) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().height(400.dp)
                    ) { PermissionScreen() }
                }
                CompositionLocalProvider(LocalNavigator provides navigator, LocalUiMode provides UiMode.Material) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().height(400.dp)
                    ) { PermissionScreen() }
                }
            }
        }
        assertEquals("双形态各一条权限屏 (存储访问×2)", 2, rule.onAllNodesWithText("存储访问").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("权限授权状态").onFirst().assertExists()
    }

    /**
     * round467: 开源许可/感谢名单 子页本体组合锁 — 用户指令所在 (round433 人物卡格式 /
     * round437 去颜色) 此前只测了入口行; 感谢标题真值带全角冒号 → 子串锚。
     */
    @Test
    fun licensesSubPageComposesInBothUiModes() {
        rule.setContent {
            val navigator = rememberNavigator(Route.Licenses)
            Column {
                for (mode in listOf(UiMode.Miuix, UiMode.Material)) {
                    CompositionLocalProvider(LocalNavigator provides navigator, LocalUiMode provides mode) {
                        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(400.dp)) {
                            LicensesScreen()
                        }
                    }
                }
            }
        }
        assertEquals(
            "双形态各一条许可屏 (首条许可行×2)",
            2,
            rule.onAllNodesWithText("KernelSU Style UI Kit", substring = true).fetchSemanticsNodes().size,
        )
        // round470 (用户: 名称不带协议, 下方小字=协议类型)
        rule.onAllNodesWithText("GPL-3.0").onFirst().assertExists()
        rule.onAllNodesWithText("Apache-2.0").onFirst().assertExists()
        assertTrue(
            "名称不应再拼协议类型",
            rule.onAllNodesWithText("KernelSU Style UI Kit — GPL-3.0").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun thanksSubPageComposesInBothUiModes() {
        rule.setContent {
            val navigator = rememberNavigator(Route.Thanks)
            Column {
                for (mode in listOf(UiMode.Miuix, UiMode.Material)) {
                    CompositionLocalProvider(LocalNavigator provides navigator, LocalUiMode provides mode) {
                        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(400.dp)) {
                            ThanksScreen()
                        }
                    }
                }
            }
        }
        assertEquals(
            "双形态各一条感谢屏 (人物卡×2)",
            2,
            rule.onAllNodesWithText("@bilibili_花米花生米").fetchSemanticsNodes().size,
        )
        rule.onAllNodes(hasText("排名不分先后顺序", substring = true)).onFirst().assertExists()
    }
}
