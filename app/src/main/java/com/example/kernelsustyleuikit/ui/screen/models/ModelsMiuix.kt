package com.example.kernelsustyleuikit.ui.screen.models

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.component.miuix.pressFeedbackClick
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.kernelsustyleuikit.ui.component.miuix.GradientBlurTopBar
import com.example.kernelsustyleuikit.ui.component.miuix.PreferenceIcon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** 模型管理 — Miuix 实现 */
@Composable
fun ModelsMiuix(
    uiState: ModelsUiState,
    actions: ModelsScreenActions,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val listState = rememberLazyListState()

    val importSummary = stringResource(R.string.models_import_summary)
    val selectedLabel = stringResource(R.string.models_selected)
    val emptyText = stringResource(R.string.models_empty)
    val importTitle = stringResource(R.string.models_import)

    Scaffold(
        topBar = {
            GradientBlurTopBar(
                title = stringResource(R.string.models_title),
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
                isContentScrolled = listState.canScrollBackward,
                navigationIcon = {
                    // round455: GlassIconButton 全面替用 (行内删除钮仍为普通 IconButton)
                    GlassIconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = null,
                            tint = colorScheme.onBackground
                        )
                    }
                },
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    // 导入入口
                    Card(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = importTitle,
                            summary = importSummary,
                            startAction = { PreferenceIcon(Icons.Rounded.Add) },
                            onClick = actions.onImport,
                        )
                    }

                    // 导入进度 + 阶段
                    if (uiState.importing) {
                        Card(
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = uiState.importStage,
                                    fontSize = 13.sp,
                                    color = colorScheme.onBackground.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }

                    // 结果消息
                    uiState.message?.let { msg ->
                        Card(
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .fillMaxWidth(),
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                fontSize = 13.sp,
                                color = if (uiState.messageIsError) Color(0xFFD32F2F)
                                else colorScheme.onBackground
                            )
                        }
                    }

                    if (uiState.models.isEmpty()) {
                        Card(
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .fillMaxWidth(),
                        ) {
                            Text(
                                text = emptyText,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp, horizontal = 12.dp),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                color = colorScheme.onBackground.copy(alpha = 0.55f)
                            )
                        }
                    } else {
                        uiState.models.forEach { m ->
                            val selected = m.id == uiState.selectedId
                            val sub = buildString {
                                append("${m.sizeBytes / (1024 * 1024)} MB · ${m.sampleRate} Hz")
                                if (selected) append(" · ").append(selectedLabel)
                            }
                            Card(
                                modifier = Modifier
                                    .padding(top = 12.dp)
                                    .fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pressFeedbackClick(onClick = { actions.onSelect(m.id) })
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // 选中态反馈 (miuix 0.9.5): 勾/音符 弹跳切换 (spring)
                                    AnimatedContent(
                                        targetState = selected,
                                        transitionSpec = {
                                            (scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn()) togetherWith
                                                (scaleOut(spring(dampingRatio = Spring.DampingRatioNoBouncy)) + fadeOut())
                                        },
                                    ) { sel ->
                                        Icon(
                                            imageVector = if (sel) Icons.Rounded.Check else Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = colorScheme.onBackground
                                        )
                                    }
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = m.displayName,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = colorScheme.onBackground
                                        )
                                        Text(
                                            text = sub,
                                            fontSize = 12.sp,
                                            color = colorScheme.onBackground.copy(alpha = 0.6f)
                                        )
                                    }
                                    IconButton(onClick = { actions.onDeleteRequest(m.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = null,
                                            tint = colorScheme.onBackground.copy(alpha = 0.7f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}
