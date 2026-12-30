package com.fe.ota

import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext

/** Cầu nối để JS biết khi nào bundle mới tải xong, khai báo ở specs/NativeOtaUpdate.ts. */
class OtaUpdateModule(
    reactContext: ReactApplicationContext,
    private val otaService: OtaService?,
) : NativeOtaUpdateSpec(reactContext) {

    override fun waitForUpdate(promise: Promise) {
        otaService?.onUpdateReady { bundleId -> promise.resolve(bundleId) }
    }
}
