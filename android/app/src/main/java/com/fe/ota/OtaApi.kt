package com.fe.ota

import android.os.SystemClock
import android.util.Base64
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Gọi API OTA của backend. Các hàm chạy đồng bộ nên phải gọi ở background thread. */
class OtaApi(
    serverUrl: String,
    private val nativeVersionId: String,
    private val password: String,
    private val deviceId: String,
) {
    private class ApiException(val status: Int, message: String) : IOException(message)

    private val baseUrl: HttpUrl = serverUrl.toHttpUrl()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var token: String? = null
    private var tokenExpireAt = 0L

    fun getBundleId(): String {
        val data = executeWithToken(Request.Builder().url(urlOf("bundle/id")))
        return data.asJsonObject.get("bundleId").asString
    }

    /** Bundle được backend cắt thành nhiều phần, phải ghép đúng theo thứ tự trả về. */
    fun getBundleLinks(bundleId: String): List<String> {
        val url = urlOf("bundle").newBuilder().addQueryParameter("bundleId", bundleId).build()
        return executeWithToken(Request.Builder().url(url))
            .asJsonObject.getAsJsonArray("links").map { it.asString }
    }

    /** Báo bundle bị crash, thông tin máy được backend lấy từ token. */
    fun reportError(bundleId: String, message: String) {
        val body = JsonObject().apply {
            addProperty("bundleId", bundleId)
            addProperty("message", message)
        }
        executeWithToken(Request.Builder().url(urlOf("bundle/report-error")).post(jsonBody(body)))
    }

    /** Link tải đã có chữ ký sẵn nên không gửi kèm token. */
    fun download(link: String, output: OutputStream) {
        client.newCall(Request.Builder().url(link).build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Download fail, status: ${response.code}")
            }
            response.body!!.byteStream().copyTo(output)
        }
    }

    private fun executeWithToken(request: Request.Builder): JsonElement {
        return try {
            execute(request.withToken(getValidToken()))
        } catch (e: ApiException) {
            if (e.status != 401) {
                throw e
            }
            // Token còn hạn nhưng bị backend từ chối, login lại một lần
            execute(request.withToken(login()))
        }
    }

    private fun Request.Builder.withToken(token: String): Request {
        return header("Authorization", "Bearer $token").build()
    }

    private fun jsonBody(body: JsonObject): RequestBody {
        return body.toString().toRequestBody("application/json".toMediaType())
    }

    // Báo crash có thể chạy cùng lúc với tải bundle nên phải khóa khi dùng token
    @Synchronized
    private fun getValidToken(): String {
        val currentToken = token
        if (currentToken != null && SystemClock.elapsedRealtime() < tokenExpireAt) {
            return currentToken
        }
        return login()
    }

    @Synchronized
    private fun login(): String {
        val body = JsonObject().apply {
            addProperty("deviceId", deviceId)
            addProperty("nativeVersionId", nativeVersionId)
            addProperty("password", password)
            addProperty("platform", "android")
        }
        val request = Request.Builder()
            .url(urlOf("auth/app/login"))
            .post(jsonBody(body))
            .build()

        val newToken = execute(request).asJsonObject.get("token").asString
        token = newToken
        tokenExpireAt = SystemClock.elapsedRealtime() + getLifetime(newToken) - EXPIRE_MARGIN
        return newToken
    }

    // Tính theo exp - iat để không phụ thuộc đồng hồ của máy
    private fun getLifetime(token: String): Long {
        val payload = String(Base64.decode(token.split(".")[1], Base64.URL_SAFE))
        val claims = JsonParser.parseString(payload).asJsonObject
        return (claims.get("exp").asLong - claims.get("iat").asLong) * 1000
    }

    private fun execute(request: Request): JsonElement {
        client.newCall(request).execute().use { response ->
            val body = response.body!!.string()
            if (!response.isSuccessful) {
                throw ApiException(
                    response.code,
                    "${request.method} ${request.url.encodedPath} fail, status: ${response.code}, body: $body",
                )
            }
            return JsonParser.parseString(body).asJsonObject.get("data")
        }
    }

    private fun urlOf(path: String): HttpUrl {
        return baseUrl.newBuilder().addPathSegments(path).build()
    }

    private companion object {
        // Đổi token sớm hơn một chút để không hết hạn giữa chừng
        const val EXPIRE_MARGIN = 30_000L
    }
}
