package com.example.kernelsustyleuikit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.UserManager
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.File
import java.util.Locale

lateinit var templateApp: TemplateApplication

class TemplateApplication : Application(), ViewModelStoreOwner {

    companion object {
        fun setEnableOnBackInvokedCallback(appInfo: ApplicationInfo, enable: Boolean) {
            runCatching {
                val applicationInfoClass = ApplicationInfo::class.java
                val method = applicationInfoClass.getDeclaredMethod("setEnableOnBackInvokedCallback", Boolean::class.javaPrimitiveType)
                method.isAccessible = true
                method.invoke(appInfo, enable)
            }
        }
    }

    lateinit var okhttpClient: OkHttpClient
    private val appViewModelStore by lazy { ViewModelStore() }

    private fun isUserUnlocked(): Boolean =
        getSystemService(UserManager::class.java)?.isUserUnlocked == true

    override fun onCreate() {
        super.onCreate()
        templateApp = this
        // Set before any ORT/QNN session, including ordinary (non-probe) conversion.
        val adsp = listOf(applicationInfo.nativeLibraryDir, "/odm/lib/rfsa/adsp",
            "/vendor/lib/rfsa/adsp/", "/system/lib/rfsa/adsp", "/system/vendor/lib/rfsa/adsp", "/dsp")
            .joinToString(";")
        runCatching { android.system.Os.setenv("ADSP_LIBRARY_PATH", adsp, true) }
            .onFailure { android.util.Log.w("TyRVC/Engine", "ADSP_LIBRARY_PATH setup failed", it) }

        if (!isUserUnlocked()) {
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val prefs = this.getSharedPreferences("settings", MODE_PRIVATE)
            val enable = prefs.getBoolean("enable_predictive_back", false)
            // HiddenApiBypass 内部走 ArtMethod/Unsafe — 未来 Android (主测机已是 API37) 可能继续
            // 硬化导致其抛错; 此处失败只损失 predictive-back 开关能力, 绝不能拖垮 onCreate
            // (启动即崩 = 探针/转换全盘不可用)。豁免失败后, 下行反射调用自身也有 runCatching 兜底。
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/content/pm/ApplicationInfo;->setEnableOnBackInvokedCallback")
            }.onFailure {
                android.util.Log.w("TemplateApp", "HiddenApiBypass豁免失败(仅predictive-back降级): $it")
            }
            setEnableOnBackInvokedCallback(applicationInfo, enable)
        }

        okhttpClient =
            OkHttpClient.Builder().cache(Cache(File(cacheDir, "okhttp"), 10 * 1024 * 1024))
                .addInterceptor { block ->
                    block.proceed(
                        block.request().newBuilder()
                            .header("User-Agent", "KernelSUStyleUIKit/${BuildConfig.VERSION_CODE}")
                            .header("Accept-Language", Locale.getDefault().toLanguageTag()).build()
                    )
                }.build()
    }

    override val viewModelStore: ViewModelStore
        get() = appViewModelStore
}
