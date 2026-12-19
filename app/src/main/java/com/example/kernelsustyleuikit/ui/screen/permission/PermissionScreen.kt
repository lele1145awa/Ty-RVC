package com.example.kernelsustyleuikit.ui.screen.permission

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.WebAsset
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.permission.PermissionManager
import com.example.kernelsustyleuikit.permission.PermissionState
import com.example.kernelsustyleuikit.ui.LocalUiMode
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.navigation3.LocalNavigator
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.kernelsustyleuikit.ui.component.miuix.GradientBlurTopBar
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.input.nestedscroll.nestedScroll

@Composable
fun PermissionScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val manager = remember(context) { PermissionManager(context) }
    val state by manager.state.collectAsStateWithLifecycle()
    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { manager.refresh() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { manager.refresh() }

    LifecycleResumeEffect(manager) {
        manager.refresh()
        onPauseOrDispose { }
    }

    val actions = PermissionActions(
        onStorage = {
            manager.legacyStoragePermission()?.let(permissionLauncher::launch)
                ?: settingsLauncher.launch(manager.storageSettingsIntent())
        },
        onNotification = {
            manager.notificationRuntimePermission()?.let(permissionLauncher::launch)
                ?: settingsLauncher.launch(manager.notificationSettingsIntent())
        },
        onMicrophone = { permissionLauncher.launch(manager.microphonePermission()) },
        onBattery = { settingsLauncher.launch(manager.batteryWhitelistIntent()) },
        onOverlay = { settingsLauncher.launch(manager.overlaySettingsIntent()) },
    )
    val onBack = dropUnlessResumed { navigator.pop() }

    when (LocalUiMode.current) {
        UiMode.Miuix -> PermissionScreenMiuix(state, actions, onBack)
        UiMode.Material -> PermissionScreenMaterial(state, actions, onBack)
    }
}

private data class PermissionActions(
    val onStorage: () -> Unit,
    val onNotification: () -> Unit,
    val onMicrophone: () -> Unit,
    val onBattery: () -> Unit,
    val onOverlay: () -> Unit,
)

@Composable
private fun PermissionScreenMiuix(
    state: PermissionState,
    actions: PermissionActions,
    onBack: () -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val listState = rememberLazyListState()
    MiuixScaffold(
        topBar = {
            GradientBlurTopBar(
                title = stringResource(R.string.permission_section),
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
                isContentScrolled = listState.canScrollBackward,
                navigationIcon = {
                    // round455: GlassIconButton 全面替用 (M3 分支不动)
                    GlassIconButton(onClick = onBack) {
                        MiuixIcon(MiuixIcons.Symbol.ChevronBackward.toImageVector(), contentDescription = null)
                    }
                },
            )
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
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
            contentPadding = innerPadding,
            overscrollEffect = null,
        ) {
            item { Spacer(Modifier.height(8.dp)) }
            item {
                MiuixCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    PermissionRowMiuix(
                        stringResource(R.string.permission_storage),
                        state.storage,
                        Icons.Default.Folder,
                        actions.onStorage,
                    )
                    PermissionRowMiuix(
                        stringResource(R.string.permission_notification),
                        state.notification,
                        Icons.Default.Notifications,
                        actions.onNotification,
                    )
                    PermissionRowMiuix(
                        stringResource(R.string.permission_microphone),
                        state.microphone,
                        Icons.Default.Mic,
                        actions.onMicrophone,
                    )
                    PermissionRowMiuix(
                        stringResource(R.string.permission_battery),
                        state.batteryWhitelist,
                        Icons.Default.BatterySaver,
                        actions.onBattery,
                    )
                    PermissionRowMiuix(
                        stringResource(R.string.permission_overlay),
                        state.overlay,
                        Icons.Default.WebAsset,
                        actions.onOverlay,
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun PermissionRowMiuix(
    title: String,
    granted: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = title,
        summary = if (granted) {
            stringResource(R.string.permission_granted)
        } else {
            // round427: 本页各卡片小字一律"可选"口径 (原"必需"按用户指示改)
            stringResource(R.string.permission_optional)
        },
        startAction = {
            MiuixIcon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
        },
        endActions = {
            MiuixText(
                text =
                    if (granted) {
                        stringResource(R.string.permission_granted)
                    } else {
                        stringResource(R.string.permission_grant_action)
                    },
                color =
                    if (granted) MiuixTheme.colorScheme.primary
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontWeight = FontWeight.Medium,
            )
        },
        onClick = onClick,
        holdDownState = false,
        enabled = true,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PermissionScreenMaterial(
    state: PermissionState,
    actions: PermissionActions,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.permission_section)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PermissionRowMaterial(
                            stringResource(R.string.permission_storage),
                            state.storage,
                            Icons.Default.Folder,
                            actions.onStorage,
                        )
                        PermissionRowMaterial(
                            stringResource(R.string.permission_notification),
                            state.notification,
                            Icons.Default.Notifications,
                            actions.onNotification,
                        )
                        PermissionRowMaterial(
                            stringResource(R.string.permission_microphone),
                            state.microphone,
                            Icons.Default.Mic,
                            actions.onMicrophone,
                        )
                        PermissionRowMaterial(
                            stringResource(R.string.permission_battery),
                            state.batteryWhitelist,
                            Icons.Default.BatterySaver,
                            actions.onBattery,
                        )
                        PermissionRowMaterial(
                            stringResource(R.string.permission_overlay),
                            state.overlay,
                            Icons.Default.WebAsset,
                            actions.onOverlay,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRowMaterial(
    title: String,
    granted: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) {
                    stringResource(R.string.permission_granted)
                } else {
                    // round427: 本页各卡片小字一律"可选"口径 (原"必需"按用户指示改)
                    stringResource(R.string.permission_optional)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (granted) {
            AssistChip(
                onClick = { },
                label = { Text(stringResource(R.string.permission_granted)) },
                leadingIcon = {
                    Icon(Icons.Default.CheckCircle, contentDescription = null)
                },
            )
        } else {
            OutlinedButton(onClick = onClick) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Text(stringResource(R.string.permission_grant_action))
            }
        }
    }
}
