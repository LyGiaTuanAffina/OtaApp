package com.fe.ota

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** File tải về từ backend: zip gồm bundle và ảnh, hoặc chỉ là file bundle (bản không kèm ảnh). */
internal object BundleArchive {
    const val BUNDLE_NAME = "bundle"

    /** Đưa nội dung file tải về vào [targetDir], ảnh nằm cạnh bundle để React Native tìm thấy. */
    fun extract(file: File, targetDir: File) {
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
}
