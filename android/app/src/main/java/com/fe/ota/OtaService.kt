package com.fe.ota

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.concurrent.thread

/**
 * Chọn bundle để chạy và tải bundle mới.
 *
 * Chỉ lưu 2 id: bundle đã tải và bundle bị crash. Dữ liệu tách theo native version nên
 * khi app lên native version mới thì không chạy nhầm bundle của bản cũ.
 */
class OtaService(context: Context, nativeVersionId: String, private val api: OtaApi) {
    private val prefs =
        context.getSharedPreferences("OTA_SERVICE_$nativeVersionId", Context.MODE_PRIVATE)
    private val bundleDir = File(context.filesDir, "ota/$nativeVersionId")

    // null nghĩa là đang chạy bundle có sẵn trong app
    @Volatile
    private var runningBundleId: String? = null
    private var isCrashHandled = false

    // Bundle tải xong trong lần mở app này và các nơi đang đợi nó
    private val updateLock = Any()
    private var readyBundleId: String? = null
    private val updateListeners = mutableListOf<(String) -> Unit>()

    /** Đường dẫn bundle đã tải, null thì chạy bundle có sẵn trong app. */
    fun getBundleFilePath(): String? {
        val bundleId = prefs.getString(BUNDLE_ID, null) ?: return null
        val bundleFile = getBundleFile(bundleId)
        if (bundleId == prefs.getString(CRASHED_BUNDLE_ID, null) || !bundleFile.exists()) {
            return null
        }

        // Dọn bundle cũ trước khi chạy bundle mới
        val currentDir = getBundleDir(bundleId)
        bundleDir.listFiles()?.filter { it != currentDir }?.forEach { it.deleteRecursively() }
        runningBundleId = bundleId
        return bundleFile.absolutePath
    }

    /** Kiểm tra và tải bundle mới, bundle tải xong được dùng ở lần mở app sau. */
    fun checkUpdateInBackground() {
        thread(name = "ota-update") {
            try {
                checkUpdate()
            } catch (e: Exception) {
                Log.e(TAG, "Check update fail", e)
            }
        }
    }

    internal fun checkUpdate() {
        val bundleId = api.getBundleId()
        // Id được dùng làm tên thư mục
        if (bundleId.isEmpty() || !bundleId.all { it in '0'..'9' }) {
            throw IOException("Bundle id is invalid: $bundleId")
        }

        if (bundleId == prefs.getString(CRASHED_BUNDLE_ID, null)) {
            Log.d(TAG, "Ignore bundle $bundleId, it crashed before")
            return
        }

        val bundleFile = getBundleFile(bundleId)
        if (bundleId == prefs.getString(BUNDLE_ID, null) && bundleFile.exists()) {
            Log.d(TAG, "Bundle $bundleId is up to date")
            return
        }

        // Có thư mục nghĩa là đã tải đủ từ trước, ví dụ target đổi qua bản khác rồi đổi lại
        if (!bundleFile.exists()) {
            downloadBundle(bundleId)
        }
        prefs.edit().putString(BUNDLE_ID, bundleId).commit()
        Log.d(TAG, "Bundle $bundleId is ready for the next launch")
        notifyUpdateReady(bundleId)
    }

    // Tải và giải nén ở chỗ tạm, đủ hết rồi mới đổi tên thành thư mục của bundle
    private fun downloadBundle(bundleId: String) {
        val links = api.getBundleLinks(bundleId)
        if (links.isEmpty()) {
            throw IOException("Bundle $bundleId has no links")
        }

        bundleDir.mkdirs()
        val tempFile = File(bundleDir, "download.tmp")
        tempFile.outputStream().use { output ->
            links.forEach { api.download(it, output) }
        }

        val tempDir = File(bundleDir, "$bundleId.tmp")
        extract(tempFile, tempDir)
        tempFile.delete()
        if (!tempDir.renameTo(getBundleDir(bundleId))) {
            throw IOException("Cannot save bundle $bundleId")
        }
    }

    // File tải về là zip gồm bundle và ảnh, hoặc chỉ là file bundle (bản cũ không kèm ảnh).
    // Ảnh nằm cạnh bundle để React Native tìm thấy
    private fun extract(file: File, targetDir: File) {
        targetDir.deleteRecursively()
        if (!targetDir.mkdirs()) {
            throw IOException("Cannot create $targetDir")
        }

        if (isZip(file)) {
            unzip(file, targetDir)
        } else {
            file.copyTo(File(targetDir, BUNDLE_NAME))
        }

        if (!File(targetDir, BUNDLE_NAME).isFile) {
            throw IOException("Bundle file is missing in the archive")
        }
    }

    // File zip luôn bắt đầu bằng "PK", còn file bundle thì không
    private fun isZip(file: File): Boolean {
        return file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
    }

    private fun unzip(file: File, targetDir: File) {
        val rootPath = targetDir.canonicalPath + File.separator
        ZipFile(file).use { zip ->
            for (entry in zip.entries()) {
                val output = File(targetDir, entry.name)
                // Tên file trong zip không được trỏ ra ngoài thư mục của bundle
                if (!output.canonicalPath.startsWith(rootPath)) {
                    throw IOException("Archive entry is invalid: ${entry.name}")
                }
                if (entry.isDirectory) {
                    continue
                }
                output.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    output.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    /** Gọi listener một lần khi bundle mới tải xong, đã tải xong từ trước thì gọi ngay. */
    fun onUpdateReady(listener: (String) -> Unit) {
        val bundleId = synchronized(updateLock) {
            if (readyBundleId == null) {
                updateListeners.add(listener)
            }
            readyBundleId
        }
        bundleId?.let(listener)
    }

    private fun notifyUpdateReady(bundleId: String) {
        val listeners = synchronized(updateLock) {
            readyBundleId = bundleId
            updateListeners.toList().also { updateListeners.clear() }
        }
        listeners.forEach { it(bundleId) }
    }

    /**
     * Ghi nhớ bundle vừa crash để không chạy lại và báo lỗi về backend. Trả về false nếu
     * đang chạy bundle có sẵn trong app, khi đó khởi động lại cũng không hết lỗi.
     *
     * Một lần crash có thể gọi hàm này nhiều lần từ nhiều thread, các lần sau phải đợi lần
     * đầu báo lỗi xong.
     */
    @Synchronized
    fun handleCrash(e: Exception): Boolean {
        val bundleId = runningBundleId ?: return false
        if (isCrashHandled) {
            return true
        }
        isCrashHandled = true

        Log.e(TAG, "Bundle $bundleId crashed", e)
        prefs.edit().putString(CRASHED_BUNDLE_ID, bundleId).commit()
        reportCrash(bundleId, e)
        return true
    }

    // App sắp bị tắt để khởi động lại nên phải đợi gửi xong, nhưng không đợi quá lâu
    private fun reportCrash(bundleId: String, e: Exception) {
        val reportThread = thread(name = "ota-report") {
            try {
                api.reportError(bundleId, e.stackTraceToString().take(MAX_MESSAGE_LENGTH))
                Log.d(TAG, "Report crash of bundle $bundleId success")
            } catch (ex: Exception) {
                Log.e(TAG, "Report crash fail", ex)
            }
        }
        reportThread.join(REPORT_TIMEOUT)
    }

    // Mỗi bundle một thư mục, ảnh nằm cạnh file bundle
    private fun getBundleDir(bundleId: String) = File(bundleDir, bundleId)

    private fun getBundleFile(bundleId: String) =
        File(getBundleDir(bundleId), BUNDLE_NAME)

    private companion object {
        const val TAG = "OtaService"
        const val BUNDLE_NAME = "bundle"
        const val BUNDLE_ID = "bundleId"
        const val CRASHED_BUNDLE_ID = "crashedBundleId"
        const val MAX_MESSAGE_LENGTH = 4000
        const val REPORT_TIMEOUT = 3000L
    }
}
