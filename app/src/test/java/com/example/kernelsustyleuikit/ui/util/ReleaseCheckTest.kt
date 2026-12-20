package com.example.kernelsustyleuikit.ui.util

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReleaseCheckTest {
    @Test fun findsNewestPublicReleaseApkByBuildCode() {
        val releases = JSONArray("""
            [
              {"tag_name":"old","assets":[{"name":"TyRVC_a0.1.0_100295-release.apk"}]},
              {"tag_name":"draft","draft":true,"assets":[{"name":"TyRVC_a0.1.0_100299-release.apk"}]},
              {"tag_name":"pre-296","prerelease":true,"body":"测试更新","assets":[{"name":"TyRVC_a0.1.0_100296-release.apk"},{"name":"TyRVC_a0.1.0_100298-debug.apk"}]}
            ]
        """.trimIndent())
        val latest = selectLatestRelease(releases)
        assertEquals(100296, latest.versionCode)
        assertEquals("a0.1.0", latest.versionName)
        assertEquals("测试更新", latest.changelog)
        assertEquals("$PROJECT_GITHUB/releases/tag/pre-296", latest.downloadUrl)
    }
}
