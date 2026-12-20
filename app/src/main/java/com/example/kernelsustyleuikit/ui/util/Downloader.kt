package com.example.kernelsustyleuikit.ui.util

import com.example.kernelsustyleuikit.templateApp
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

internal const val PROJECT_GITHUB = "https://github.com/lele1145awa/Ty-RVC"
private const val RELEASES_API = "https://api.github.com/repos/lele1145awa/Ty-RVC/releases?per_page=20"
private val releaseApk = Regex("TyRVC_([A-Za-z0-9][A-Za-z0-9.+-]{0,63})_(\\d{1,10})-release\\.apk")
private val releaseTag = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,100}")

fun checkNewVersion(): LatestVersionInfo {
    val request = Request.Builder().url(RELEASES_API)
        .header("Accept", "application/vnd.github+json").build()
    return runCatching {
        val call = templateApp.okhttpClient.newCall(request)
        call.timeout().timeout(12, TimeUnit.SECONDS)
        call.execute().use { response ->
            if (!response.isSuccessful || response.body.contentLength() > 512_000) return@use LatestVersionInfo()
            val source = response.body.source()
            if (source.request(512_001)) return@use LatestVersionInfo()
            selectLatestRelease(JSONArray(source.readUtf8()))
        }
    }.getOrDefault(LatestVersionInfo())
}

// Include public pre-releases; prefer the greatest Android build code, not lexical tags.
internal fun selectLatestRelease(releases: JSONArray): LatestVersionInfo {
    var best = LatestVersionInfo()
    for (i in 0 until releases.length()) {
        val release = releases.optJSONObject(i) ?: continue
        if (release.optBoolean("draft")) continue
        val tag = release.optString("tag_name").takeIf(releaseTag::matches) ?: continue
        val assets = release.optJSONArray("assets") ?: continue
        for (j in 0 until assets.length()) {
            val name = assets.optJSONObject(j)?.optString("name") ?: continue
            val match = releaseApk.matchEntire(name) ?: continue
            val code = match.groupValues[2].toIntOrNull() ?: continue
            if (code <= best.versionCode) continue
            best = LatestVersionInfo(
                versionCode = code,
                downloadUrl = "$PROJECT_GITHUB/releases/tag/$tag",
                changelog = release.optString("body").trim().take(4000),
                versionName = match.groupValues[1],
                tag = tag,
            )
        }
    }
    return best
}
