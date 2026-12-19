package com.example.kernelsustyleuikit.ui.screen.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.dropUnlessResumed
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.component.material.SegmentedColumn
import com.example.kernelsustyleuikit.ui.component.material.SegmentedListItem
import com.example.kernelsustyleuikit.ui.component.miuix.GradientBlurTopBar
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.example.kernelsustyleuikit.ui.util.blurFollowAnchor
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * round433 关于页子页: 开源许可 / 感谢名单 (用户: "开源许可做成子页, 其下方做感谢名单子页,
 * 人物卡片格式同开源许可卡片, 左侧头像, 上 @昵称, 下 个人空间:网址")。
 * 双形态 (Miuix=GradientBlurTopBar 渐变模糊顶栏, Material=LargeFlexibleTopAppBar)。
 */

@Composable
fun LicensesScreen() {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val onBack = dropUnlessResumed { navigator.pop() }
    when (LocalUiMode.current) {
        UiMode.Miuix -> SubPageMiuix(stringResource(R.string.credits_title), onBack) {
            item {
                MiuixCard(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    aboutCredits.forEach { credit ->
                        ArrowPreference(
                            // round470 (用户: 名称不带协议, 下方小字=协议类型)
                            title = credit.title,
                            summary = credit.license,
                            onClick = { uriHandler.openUri(credit.url) },
                        )
                    }
                }
            }
        }
        UiMode.Material -> SubPageMaterial(stringResource(R.string.credits_title), onBack) {
            item {
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    content = aboutCredits.map { credit ->
                        {
                            SegmentedListItem(
                                onClick = { uriHandler.openUri(credit.url) },
                                headlineContent = { Text(credit.title) },
                                supportingContent = { Text(credit.license) },
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * round518 (用户: 关于页开源许可卡上方加用户协议/隐私政策卡片) — 协议文本子页,
 * 与 OOBE 协议/隐私页同一文本源 (strings)。
 */
@Composable
fun TermsScreen() {
    AgreementTextScreen(titleRes = R.string.disclaimer_title, contentRes = R.string.disclaimer_content)
}

@Composable
fun PrivacyScreen() {
    AgreementTextScreen(titleRes = R.string.privacy_title, contentRes = R.string.privacy_content)
}

@Composable
private fun AgreementTextScreen(titleRes: Int, contentRes: Int) {
    val navigator = LocalNavigator.current
    val onBack = dropUnlessResumed { navigator.pop() }
    val title = stringResource(titleRes)
    val text = stringResource(contentRes)
    when (LocalUiMode.current) {
        UiMode.Miuix -> SubPageMiuix(title, onBack) {
            item {
                MiuixCard(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text(
                        text = text,
                        fontSize = 13.8.sp,
                        // round520 插话修复 (用户: miuix 深色下子页字体仍黑) — material3
                        // Text 默认色不适配 miuix 主题, 显式取 miuix 语义色
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }
        UiMode.Material -> SubPageMaterial(title, onBack) {
            item {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
fun ThanksScreen() {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val onBack = dropUnlessResumed { navigator.pop() }
    when (LocalUiMode.current) {
        UiMode.Miuix -> SubPageMiuix(stringResource(R.string.thanks_title), onBack) {
            item {
                // round435: 两卡归入"排名不分先后顺序"分类
                // round437/468 (用户: 去色后改灰色; 标题去全角冒号)
                Text(
                    text = stringResource(R.string.thanks_order_title),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = androidx.compose.ui.graphics.Color.Gray,
                )
                MiuixCard(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    aboutThanks.forEach { p ->
                        ArrowPreference(
                            title = p.name,
                            summary = "${stringResource(R.string.thanks_space_prefix)}${p.spaceUrl}",
                            startAction = {
                                Image(
                                    painter = painterResource(p.avatarRes),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                            },
                            onClick = { uriHandler.openUri(p.spaceUrl) },
                        )
                    }
                }
            }
        }
        UiMode.Material -> SubPageMaterial(stringResource(R.string.thanks_title), onBack) {
            item {
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    title = stringResource(R.string.thanks_order_title),
                    // round437/468 (用户: 去色后改灰色)
                    titleColor = androidx.compose.ui.graphics.Color.Gray,
                    content = aboutThanks.map { p ->
                        {
                            SegmentedListItem(
                                onClick = { uriHandler.openUri(p.spaceUrl) },
                                headlineContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Image(
                                            painter = painterResource(p.avatarRes),
                                            contentDescription = null,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(10.dp)),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(p.name)
                                            Text(
                                                text = "${stringResource(R.string.thanks_space_prefix)}${p.spaceUrl}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    },
                )
            }
        }
    }
}

/** Miuix 子页壳: 渐变模糊顶栏 (阶段①) + 可采样列表 */
@Composable
private fun SubPageMiuix(
    title: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val listState = rememberLazyListState()
    MiuixScaffold(
        topBar = {
            // round515 (用户: "把关于页回弹动画模糊修一下") — 锚① (绘制期读弹性位移
            // → 模糊带重采样), 锚② 在下方 capture 层
            androidx.compose.foundation.layout.Box(
                Modifier.blurFollowAnchor { scrollBehavior.state.visualContentOffset },
            ) {
                GradientBlurTopBar(
                    title = title,
                    scrollBehavior = scrollBehavior,
                    backdrop = backdrop,
                    // round470 (用户: 感谢名单页顶栏模糊没了) — 内容不满一屏时永不滚动,
                    // canScrollBackward 恒 false → 模糊带永不出现; 补"不满屏即常显"判定
                    isContentScrolled = listState.canScrollBackward || !listState.canScrollForward,
                    navigationIcon = {
                        // round455: GlassIconButton 全面替用 (M3 分支不动)
                        GlassIconButton(onClick = onBack) {
                            MiuixIcon(MiuixIcons.Symbol.ChevronBackward.toImageVector(), contentDescription = null)
                        }
                    },
                )
            }
        },
        popupHost = { },
        contentWindowInsets =
            WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .scrollEndHaptic()
                .overScrollTopAppBar(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(horizontal = 12.dp)
                // round515: 锚② (绘制期读弹性位移 → backdrop 录制层逐帧重录)
                .then(if (backdrop != null) Modifier.blurFollowAnchor { scrollBehavior.state.visualContentOffset }.layerBackdrop(backdrop) else Modifier),
            contentPadding = innerPadding,
            overscrollEffect = null,
        ) {
            item { Spacer(Modifier.height(8.dp)) }
            content()
            item {
                Spacer(
                    Modifier.height(
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                            WindowInsets.captionBar.asPaddingValues().calculateBottomPadding()
                    )
                )
            }
        }
    }
}

/** Material 子页壳: LargeFlexibleTopAppBar + 列表 */
@Composable
private fun SubPageMaterial(
    title: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            content()
            item {
                Spacer(
                    Modifier.height(
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                            WindowInsets.captionBar.asPaddingValues().calculateBottomPadding()
                    )
                )
            }
        }
    }
}
