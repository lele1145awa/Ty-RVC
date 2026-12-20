package com.example.kernelsustyleuikit.engine

import android.content.Context
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Fetch only the pinned Maven Central artifacts, after the user explicitly accepts their terms. */
internal object QnnRuntimePack {
    const val LICENSE_ASSET = "licenses/QNN-AI-Stack-2.53.0.txt"
    const val TERMS = "qnn-runtime:2.53.0/onnxruntime-android-qnn:2.9.0/AI-Stack/6a6d339ad3eada1c89865bd8373ed900db2e0de399a9af2d27d9fdc37b9963"
    const val PROVIDER = "libonnxruntime_providers_qnn.so"
    private const val MAVEN = "https://repo.maven.apache.org/maven2/com/qualcomm/qti/"
    private const val LIMIT = 140L * 1024 * 1024
    private data class Artifact(val name: String, val version: String, val bytes: Long, val sha: String)
    private val runtime = Artifact("qnn-runtime", "2.53.0", 84395958, "19145be81c2a0d9d067a8b9570dbda29686946757f482337cff25fd8126bccb7")
    private val plugin = Artifact("onnxruntime-android-qnn", "2.9.0", 1856669, "a232f448629c0207532193d72d16640c6f46eb5712cc5cdcfb63681278b2133a")
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()

    internal fun arch(soc: String?): String? = when (soc) {
        "SM8450", "SM8475" -> "69"
        "SM8550" -> "73"
        "SM8650" -> "75"
        "SM8750" -> "79"
        "SM8850" -> "81"
        else -> null
    }

    fun supported() = Build.SUPPORTED_ABIS.contains("arm64-v8a") && arch(Build.SOC_MODEL) != null
    private fun runtimeNames(arch: String) = listOf("libQnnHtp.so", "libQnnHtpPrepare.so", "libQnnSystem.so",
        "libQnnHtpV${arch}Stub.so", "libQnnHtpV${arch}Skel.so")
    private fun target(context: Context, arch: String) = File(context.noBackupFilesDir, "qnn-2.53.0-ep-2.9.0-v$arch")
    private fun prefs(context: Context) = context.getSharedPreferences("qnn_runtime", Context.MODE_PRIVATE)

    fun recordConsent(context: Context): Boolean = prefs(context).edit()
        .putString("terms", TERMS).putLong("accepted_at", System.currentTimeMillis()).commit()

    fun readyDir(context: Context): File? {
        if (!supported() || prefs(context).getString("terms", null) != TERMS) return null
        val arch = arch(Build.SOC_MODEL) ?: return null
        return target(context, arch).takeIf { dir -> (runtimeNames(arch) + PROVIDER).all {
            File(dir, it).let { lib -> lib.isFile && lib.length() > 0 && !lib.canWrite() }
        } }
    }

    suspend fun install(context: Context, onProgress: (Int) -> Unit) {
        check(supported() && prefs(context).getString("terms", null) == TERMS) { "当前设备不支持此运行库或尚未同意许可" }
        installationLock.lock()
        try {
            if (readyDir(context) != null) return
            val arch = checkNotNull(arch(Build.SOC_MODEL))
            val target = target(context, arch)
            val stage = java.nio.file.Files.createTempDirectory(context.noBackupFilesDir.toPath(), "qnn-stage-").toFile()
            try {
                fetch(runtime, File(stage, "runtime.aar")) { onProgress(it * 97 / 100) }
                fetch(plugin, File(stage, "provider.aar")) { onProgress(97 + it * 3 / 100) }
                val libs = File(stage, "libs").apply { check(mkdir()) }
                extract(File(stage, "runtime.aar"), libs, runtimeNames(arch))
                extract(File(stage, "provider.aar"), libs, listOf(PROVIDER))
                coroutineContext.ensureActive()
                if (target.exists()) check(target.deleteRecursively())
                check(libs.renameTo(target)) { "无法启用下载的运行库" }
                onProgress(100)
            } finally { stage.deleteRecursively() }
        } finally { installationLock.unlock() }
    }

    private val installationLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun fetch(artifact: Artifact, file: File, progress: (Int) -> Unit) {
        val base = "${MAVEN}${artifact.name}/${artifact.version}"
        val request = Request.Builder().url("$base/${artifact.name}-${artifact.version}.aar").build()
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "官方下载失败（HTTP ${response.code}）" }
            var total = 0L
            response.body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var last = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= artifact.bytes) { "下载大小异常" }
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        val percent = (total * 100 / artifact.bytes).toInt()
                        if (percent != last) { last = percent; progress(percent) }
                    }
                }
            }
            check(total == artifact.bytes && digest.digest().joinToString("") { "%02x".format(it) } == artifact.sha) {
                "运行库完整性校验失败"
            }
        }
    }

    private suspend fun extract(artifact: File, dir: File, names: List<String>) {
        ZipFile(artifact).use { zip ->
            for (name in names) {
                val entry = zip.getEntry("jni/arm64-v8a/$name") ?: error("缺少运行库组件")
                check(!entry.isDirectory && entry.size in 1..LIMIT)
                val dest = File(dir, name)
                // Mark the file read-only before writing via the already opened descriptor.
                dest.outputStream().use { output ->
                    check(dest.setReadOnly())
                    zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            check(total <= entry.size)
                            output.write(buffer, 0, n)
                        }
                        check(total == entry.size)
                    }
                }
            }
        }
    }
}
