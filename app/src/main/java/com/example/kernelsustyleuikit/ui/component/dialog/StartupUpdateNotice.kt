package com.example.kernelsustyleuikit.ui.component.dialog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.example.kernelsustyleuikit.BuildConfig
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.util.checkNewVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Call only after onboarding, with the setting captured at launch. */
@Composable
internal fun StartupUpdateNotice(enabled: Boolean) {
    var checked by rememberSaveable { mutableStateOf(false) }
    var releaseUrl by rememberSaveable { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    val title = stringResource(R.string.github_update_title)
    val versions = stringResource(R.string.github_update_versions)
    val noNotes = stringResource(R.string.github_update_no_notes)
    val openRelease = stringResource(R.string.github_update_release)
    val later = stringResource(R.string.github_update_later)
    val dialog = rememberConfirmDialog(onConfirm = {
        if (releaseUrl.isNotEmpty()) runCatching { uriHandler.openUri(releaseUrl) }
    })
    LaunchedEffect(enabled) {
        if (!enabled || checked) return@LaunchedEffect
        checked = true
        val latest = withContext(Dispatchers.IO) { checkNewVersion() }
        if (latest.versionCode <= BuildConfig.VERSION_CODE || latest.downloadUrl.isEmpty()) return@LaunchedEffect
        releaseUrl = latest.downloadUrl
        val details = versions.format(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, latest.versionName, latest.versionCode)
        // Release notes are untrusted text. Do not render them as executable HTML.
        dialog.showConfirm(title, "$details\n\n${latest.changelog.ifBlank { noNotes }}", confirm = openRelease, dismiss = later)
    }
}
