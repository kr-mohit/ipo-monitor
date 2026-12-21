package com.ipomonitor.app.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ipomonitor.app.utils.HttpsUrlValidator
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class HttpFetchResult {
    data class Success(
        val body: String,
        val finalUrl: String,
        val statusCode: Int
    ) : HttpFetchResult()

    data class HttpError(
        val statusCode: Int,
        val retryAfterSeconds: Long?,
        val message: String
    ) : HttpFetchResult()

    data class NetworkFailure(
        val message: String,
        val isTimeout: Boolean = false
    ) : HttpFetchResult()
}

class NetworkClient(
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) {
    suspend fun fetchHtml(url: String): HttpFetchResult = withContext(Dispatchers.IO) {
        if (!HttpsUrlValidator.isValid(url)) {
            return@withContext HttpFetchResult.NetworkFailure("A valid HTTPS URL with a hostname is required")
        }

        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-IN,en;q=0.9")
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response: Response ->
                if (!response.request.url.isHttps) {
                    return@withContext HttpFetchResult.NetworkFailure("Redirected URL did not use HTTPS")
                }
                val code = response.code
                if (code == 429 || code in 500..599) {
                    val retryAfter = response.header("Retry-After")?.toLongOrNull()
                    return@withContext HttpFetchResult.HttpError(
                        statusCode = code,
                        retryAfterSeconds = retryAfter,
                        message = "HTTP $code ${response.message}"
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext HttpFetchResult.HttpError(
                        statusCode = code,
                        retryAfterSeconds = null,
                        message = "HTTP $code ${response.message}"
                    )
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext HttpFetchResult.HttpError(
                        statusCode = code,
                        retryAfterSeconds = null,
                        message = "Empty response body"
                    )
                }
                HttpFetchResult.Success(
                    body = body,
                    finalUrl = response.request.url.toString(),
                    statusCode = code
                )
            }
        } catch (e: java.net.SocketTimeoutException) {
            HttpFetchResult.NetworkFailure("Request timed out: ${e.message ?: "timeout"}", isTimeout = true)
        } catch (e: IOException) {
            HttpFetchResult.NetworkFailure(e.message ?: "Network error")
        } catch (e: Exception) {
            HttpFetchResult.NetworkFailure(e.message ?: "Unexpected network failure")
        }
    }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
