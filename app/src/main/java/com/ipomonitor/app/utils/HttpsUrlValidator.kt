package com.ipomonitor.app.utils

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object HttpsUrlValidator {
    fun isValid(value: String): Boolean {
        val url = value.trim().toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host.isNotBlank() && url.username.isEmpty() && url.password.isEmpty()
    }
}
