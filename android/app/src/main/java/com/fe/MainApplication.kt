package com.fe

import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.facebook.react.PackageList
import com.facebook.react.ReactApplication
import com.facebook.react.ReactHost
import com.facebook.react.ReactNativeApplicationEntryPoint.loadReactNative
import com.facebook.react.defaults.DefaultReactHost.getDefaultReactHost
import com.fe.ota.OtaApi
import com.fe.ota.OtaService
import com.fe.ota.OtaUpdatePackage

class MainApplication : Application(), ReactApplication {

    // null khi chưa cấu hình OTA trong local.properties
    private val otaService: OtaService? by lazy { createOtaService() }

    override val reactHost: ReactHost by lazy {
        val bundleFilePath = otaService?.getBundleFilePath()
        Log.d("OtaService", "Run bundle: ${bundleFilePath ?: "built-in"}")
        otaService?.checkUpdateInBackground()

        getDefaultReactHost(
            context = applicationContext,
            packageList = PackageList(this).packages.apply {
                add(OtaUpdatePackage(otaService))
            },
            jsBundleFilePath = bundleFilePath,
            useDevSupport = false,
            exceptionHandler = { e ->
                // Bundle có sẵn trong app bị lỗi thì để crash bình thường, nếu không
                // app sẽ tự khởi động lại mãi
                if (otaService?.handleCrash(e) != true) {
                    throw e
                }
                restartApp()
            }
        )
    }

    // ANDROID_ID giữ nguyên khi cài lại app và khác nhau giữa các app
    @SuppressLint("HardwareIds")
    private fun createOtaService(): OtaService? {
        val serverUrl = BuildConfig.OTA_SERVER_URL
        val nativeVersionId = BuildConfig.OTA_NATIVE_VERSION_ID
        val password = BuildConfig.OTA_APP_PASSWORD
        if (serverUrl.isEmpty() || nativeVersionId.isEmpty() || password.isEmpty()) {
            Log.w("OtaService", "OTA is disabled, missing config in local.properties")
            return null
        }

        val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        return OtaService(this, nativeVersionId, OtaApi(serverUrl, nativeVersionId, password, deviceId))
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun onCreate() {
        super.onCreate()
        loadReactNative(this);
    }
}
