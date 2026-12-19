package com.example.kernelsustyleuikit.engine.pthkit

import android.content.Context
import com.example.kernelsustyleuikit.BuildConfig
import java.io.File

/** Keep imports and probes on the template bundled with the running APK. */
internal object PthKitAsset {
    @Synchronized
    fun cached(context: Context): File {
        val target = File(context.cacheDir, "pthkit-${BuildConfig.VERSION_CODE}.zip")
        if (target.isFile && target.length() > 0L) return target
        val staging = File.createTempFile("pthkit-", ".partial", context.cacheDir)
        try {
            context.assets.open("pthkit.zip").use { input ->
                staging.outputStream().use { output -> input.copyTo(output, 1 shl 18) }
            }
            check(staging.length() > 0L && staging.renameTo(target)) { "无法缓存模型转换模板" }
            return target
        } finally {
            staging.delete()
        }
    }
}
