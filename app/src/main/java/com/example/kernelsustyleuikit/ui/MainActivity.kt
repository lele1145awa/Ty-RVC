package com.example.kernelsustyleuikit.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.MutableStateFlow
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.data.repository.SettingsRepositoryImpl
import com.example.kernelsustyleuikit.ui.oobe.OobeScreen
import com.example.kernelsustyleuikit.ui.component.bottombar.BottomBar
import com.example.kernelsustyleuikit.ui.component.bottombar.MainPagerState
import com.example.kernelsustyleuikit.ui.component.bottombar.SideRail
import com.example.kernelsustyleuikit.ui.component.bottombar.rememberMainPagerState
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.navigation3.Navigator
import com.example.kernelsustyleuikit.ui.navigation3.Route
import com.example.kernelsustyleuikit.ui.navigation3.rememberNavigator
import com.example.kernelsustyleuikit.ui.screen.about.AboutScreen
import com.example.kernelsustyleuikit.ui.screen.about.LicensesScreen
import com.example.kernelsustyleuikit.ui.screen.about.PrivacyScreen
import com.example.kernelsustyleuikit.ui.screen.about.TermsScreen
import com.example.kernelsustyleuikit.ui.screen.about.ThanksScreen
import com.example.kernelsustyleuikit.ui.screen.colorpalette.ColorPaletteScreen
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertScreen
import com.example.kernelsustyleuikit.ui.screen.models.ModelsScreen
import com.example.kernelsustyleuikit.ui.screen.home.HomePager
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcAdvancedScreen
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcModelsScreen
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcOutputScreen
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcParamsScreen
import com.example.kernelsustyleuikit.ui.screen.rvc.RvcSettingsScreen
import com.example.kernelsustyleuikit.ui.screen.permission.PermissionScreen
import com.example.kernelsustyleuikit.ui.screen.settings.SettingPager
import com.example.kernelsustyleuikit.ui.theme.TemplateTheme
import com.example.kernelsustyleuikit.ui.theme.LocalColorMode
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.theme.LocalEnableFloatingBottomBar
import com.example.kernelsustyleuikit.ui.theme.LocalEnableFloatingBottomBarBlur
import com.example.kernelsustyleuikit.ui.theme.LocalFloatingBottomBarStyle
import com.example.kernelsustyleuikit.ui.util.LocalPageBackdrop
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import com.example.kernelsustyleuikit.ui.util.rememberContentReady
import com.example.kernelsustyleuikit.ui.viewmodel.MainActivityViewModel
import com.example.kernelsustyleuikit.ui.viewmodel.MainPagerConfig
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainActivity : ComponentActivity() {

    private val intentState = MutableStateFlow(0)

    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val viewModel = viewModel<MainActivityViewModel>()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val selectedMainPage by viewModel.selectedMainPage.collectAsStateWithLifecycle()
            val appSettings = uiState.appSettings
            val uiMode = uiState.uiMode
            val darkMode = appSettings.colorMode.isDark || (appSettings.colorMode.isSystem && isSystemInDarkTheme())

            // 首次运行 OOBE (round329): 未完成→全屏向导; 老安装(disclaimer_accepted)经迁移跳过
            val settingsRepo = remember { SettingsRepositoryImpl() }
            val checkUpdateAtLaunch = remember { settingsRepo.oobeCompleted && settingsRepo.checkUpdate }
            var oobeDone by remember { mutableStateOf(settingsRepo.oobeCompleted) }
            // 步骤提升到 TemplateTheme 之外: 外观切换会重建主题子树, remember 放里面会被重置
            var oobeStep by remember { mutableIntStateOf(0) }
            // OOBE 完成 → 主页入场 (round338): 白/黑覆盖层承接放大转场末端, 淡出同时
            // 主页元素由下到上淡入 (LocalHomeEntrance)。
            // round339 (用户: "每次打开应用时激活一次"): homeEntrance 初值 true — 冷启动进
            // 主界面即播一次卡片入场; homeCover 仅 OOBE→主界面衔接时为 true (遮罩不跟车冷启动)
            var homeEntrance by remember { mutableStateOf(true) }
            var homeCover by remember { mutableStateOf(false) }
            // 一次性消费: 播完即清 (2.0s > 180ms错峰+520ms动画), 导航切页不重播
            LaunchedEffect(homeEntrance) {
                if (homeEntrance) {
                    kotlinx.coroutines.delay(2000)
                    homeEntrance = false
                }
            }

            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                )
                window.isNavigationBarContrastEnforced = false
                onDispose { }
            }

            val navigator = rememberNavigator(Route.Main)
            val systemDensity = LocalDensity.current
            val density = remember(systemDensity, uiState.pageScale) {
                Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
            }

            CompositionLocalProvider(
                LocalNavigator provides navigator,
                LocalDensity provides density,
                LocalColorMode provides appSettings.colorMode.value,
                LocalEnableBlur provides uiState.enableBlur,
                LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
                LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
                LocalFloatingBottomBarStyle provides uiState.floatingBottomBarStyle,
                LocalUiMode provides uiMode,
            ) {
                TemplateTheme(appSettings = appSettings, uiMode = uiMode) {
                    val mainScreenEntry = @Composable {
                        MainScreen(
                            initialPage = selectedMainPage,
                            onPageChanged = viewModel::setSelectedMainPage,
                        )
                    }

                    val navDisplay = @Composable {
                        NavDisplay(
                            backStack = navigator.backStack,
                            entryDecorators = listOf(
                                rememberSaveableStateHolderNavEntryDecorator(),
                                rememberViewModelStoreNavEntryDecorator()
                            ),
                            onBack = {
                                navigator.pop()
                            },
                            entryProvider = entryProvider {
                                entry<Route.Main> { mainScreenEntry() }
                                entry<Route.About> { AboutScreen() }
                                entry<Route.Licenses> { LicensesScreen() }
                                entry<Route.Thanks> { ThanksScreen() }
                                entry<Route.Terms> { TermsScreen() }
                                entry<Route.Privacy> { PrivacyScreen() }
                                entry<Route.ColorPalette> { ColorPaletteScreen() }
                                entry<Route.Models> { ModelsScreen() }
                                entry<Route.RvcSettings> { RvcSettingsScreen() }
                                // round520: RVC 设置父子页 — 四分类子页
                                entry<Route.RvcModels> { RvcModelsScreen() }
                                entry<Route.RvcParams> { RvcParamsScreen() }
                                entry<Route.QnnConsent> {
                                    com.example.kernelsustyleuikit.ui.component.dialog.QnnConsentContent(
                                        miuix = true,
                                        onDismiss = { navigator.pop() },
                                        onInstalled = { settingsRepo.inferBackend = "htp"; navigator.pop() },
                                    )
                                }
                                entry<Route.RvcOutput> { RvcOutputScreen() }
                                entry<Route.RvcAdvanced> { RvcAdvancedScreen() }
                                entry<Route.Convert> { ConvertScreen() }
                                entry<Route.Permissions> { PermissionScreen() }
                                entry<Route.Home> { mainScreenEntry() }
                                entry<Route.Settings> { mainScreenEntry() }
                            }
                        )
                    }

                    if (!oobeDone) {
                        OobeScreen(
                            repo = settingsRepo,
                            step = oobeStep,
                            onStepChange = { oobeStep = it },
                            onCompleted = { homeCover = true; homeEntrance = true; oobeDone = true },
                            onExit = { finish() },
                        )
                    } else {
                        com.example.kernelsustyleuikit.ui.component.dialog.StartupUpdateNotice(checkUpdateAtLaunch)
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            CompositionLocalProvider(LocalHomeEntrance provides homeEntrance) {
                                when (uiMode) {
                                    UiMode.Material -> androidx.compose.material3.Scaffold { navDisplay() }
                                    UiMode.Miuix -> Scaffold { navDisplay() }
                                }
                            }
                            // 入场覆盖层: 与放大转场末端同色 (白/黑), 淡出后主页元素入场完成
                            if (homeCover) {
                                val coverAlpha = remember {
                                    androidx.compose.animation.core.Animatable(1f)
                                }
                                LaunchedEffect(Unit) {
                                    coverAlpha.animateTo(
                                        0f,
                                        androidx.compose.animation.core.tween(650, delayMillis = 250),
                                    )
                                    homeCover = false
                                }
                                androidx.compose.foundation.layout.Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = coverAlpha.value }
                                        .background(
                                            if (darkMode) androidx.compose.ui.graphics.Color.Black
                                            else androidx.compose.ui.graphics.Color.White
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Increment intentState to trigger LaunchedEffect re-execution
        intentState.value += 1
    }
}

val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> { error("LocalMainPagerState not provided") }

@SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
@Composable
fun MainScreen(
    initialPage: Int = 0,
    onPageChanged: (Int) -> Unit = {},
) {
    val navController = LocalNavigator.current
    val enableBlur = LocalEnableBlur.current
    val enableFloatingBottomBar = LocalEnableFloatingBottomBar.current
    val enableFloatingBottomBarBlur = LocalEnableFloatingBottomBarBlur.current
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { MainPagerConfig.PAGE_COUNT })
    val mainPagerState = rememberMainPagerState(pagerState)
    var userScrollEnabled by remember { mutableStateOf(true) }
    val uiMode = LocalUiMode.current
    val surfaceColor = when (uiMode) {
        UiMode.Material -> MaterialTheme.colorScheme.surface // Blur is not used in Material, this is just a placeholder
        UiMode.Miuix -> MiuixTheme.colorScheme.surface
    }
    val blurBackdrop = rememberBlurBackdrop(enableBlur)
    // round473 (KSU 同款, MainActivity 统一 provides): 页面级 backdrop 供玻璃组件
    // (GlassDropdownPreference 等) 采样 — 此前无处 provides, 玻璃弹层恒为纯色填充
    val pageBackdrop = rememberBlurBackdrop(enableBlur)

    val backdrop = rememberLayerBackdrop(backgroundColor = surfaceColor)

    val settledPage = mainPagerState.pagerState.settledPage
    LaunchedEffect(settledPage) {
        onPageChanged(settledPage)
    }

    val currentPage = mainPagerState.pagerState.currentPage
    LaunchedEffect(currentPage) {
        mainPagerState.syncPage()
    }

    MainScreenBackHandler(mainPagerState, navController)

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val useNavigationRail = isLandscape && !(uiMode == UiMode.Miuix && enableFloatingBottomBar)

    CompositionLocalProvider(
        LocalMainPagerState provides mainPagerState,
        LocalPageBackdrop provides pageBackdrop,
    ) {
        val contentReady = rememberContentReady()
        val pagerContent = @Composable { bottomInnerPadding: Dp ->
            // round504 (用户: "下拉弹层背景没了") — 根因: LocalPageBackdrop provides 但
            // 无录制层 (round473 漏挂载) → 弹层玻璃采样空纹理=透明。补挂 (KSU MainActivity
            // line 317 同款: 内容 Box 挂 layerBackdrop(pageBackdrop))
            Box(modifier = Modifier
                .then(if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier)
                .then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier)) {
                HorizontalPager(
                    modifier = Modifier
                        .then(if (enableFloatingBottomBar && enableFloatingBottomBarBlur) Modifier.layerBackdrop(backdrop) else Modifier),
                    state = mainPagerState.pagerState,
                    beyondViewportPageCount = if (contentReady) 1 else 0,
                    userScrollEnabled = userScrollEnabled,
                ) { page ->
                    val isCurrentPage = page == settledPage
                    when (page) {
                        0 -> if (isCurrentPage || contentReady) HomePager(navController, bottomInnerPadding, isCurrentPage)
                        // round315父子屏: RVC底栏tab落地页=变声转换(父); RVC设置=其子屏(Route.RvcSettings)
                        1 -> if (isCurrentPage || contentReady) ConvertScreen(asTab = true, bottomInnerPadding = bottomInnerPadding)
                        2 -> if (isCurrentPage || contentReady) SettingPager(navController, bottomInnerPadding)
                    }
                }
            }
        }

        if (useNavigationRail) {
            val startInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                .only(WindowInsetsSides.Start)
            val navBarBottomPadding = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()

            when (uiMode) {
                UiMode.Material -> androidx.compose.material3.Scaffold {
                    Row {
                        SideRail(
                            blurBackdrop = blurBackdrop,
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .consumeWindowInsets(startInsets)
                        ) {
                            pagerContent(navBarBottomPadding)
                        }
                    }
                }

                UiMode.Miuix -> Scaffold { _ ->
                    Row {
                        SideRail(
                            blurBackdrop = blurBackdrop,
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .consumeWindowInsets(startInsets)
                        ) {
                            pagerContent(navBarBottomPadding)
                        }
                    }
                }
            }
        } else {
            val bottomBar = @Composable {
                Box(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BottomBar(
                        blurBackdrop = blurBackdrop,
                        backdrop = backdrop,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }

            when (uiMode) {
                UiMode.Material -> androidx.compose.material3.Scaffold(bottomBar = bottomBar) { innerPadding ->
                    pagerContent(innerPadding.calculateBottomPadding())
                }

                UiMode.Miuix -> Scaffold(bottomBar = bottomBar) { innerPadding ->
                    pagerContent(innerPadding.calculateBottomPadding())
                }
            }
        }
    }
}

@Composable
private fun MainScreenBackHandler(
    mainState: MainPagerState,
    navController: Navigator,
) {
    val isPagerBackHandlerEnabled by remember {
        derivedStateOf {
            navController.current() is Route.Main && navController.backStackSize() == 1 && mainState.selectedPage != 0
        }
    }

    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)

    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = isPagerBackHandlerEnabled,
        onBackCompleted = {
            mainState.animateToPage(0)
        }
    )
}
