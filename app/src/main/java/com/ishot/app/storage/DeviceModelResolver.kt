package com.ishot.app.storage

import android.annotation.SuppressLint
import android.os.Build

object DeviceModelResolver {
    private val cachedModel: String by lazy { resolveInternal() }

    fun getMarketModel(): String = cachedModel

    private fun resolveInternal(): String {
        val propKeys = listOf(
            "ro.vendor.oplus.market.name",
            "ro.oplus.market.name",
            "ro.vendor.oplus.market.enname",
            "ro.product.marketname",
            "ro.config.marketing_name",
            "ro.vivo.market.name"
        )
        for (key in propKeys) {
            val value = getSystemProperty(key)?.trim()
            if (!value.isNullOrEmpty()) {
                return value
            }
        }
        return Build.MODEL
    }

    @SuppressLint("PrivateApi")
    private fun getSystemProperty(key: String): String? {
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val method = cls.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String)?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: runCatching {
            val proc = ProcessBuilder("/system/bin/getprop", key).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            out.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
