package com.ipomonitor.app.utils

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

data class BrokerOption(
    val id: String,
    val name: String,
    val packageName: String,
    val ipoWebUrl: String,
    val isPrimary: Boolean,
    val description: String
)

object BrokerLauncher {
    val brokers: List<BrokerOption> = listOf(
        BrokerOption(
            id = "zerodha",
            name = "Zerodha",
            packageName = "com.zerodha.kite3",
            ipoWebUrl = "https://kite.zerodha.com/ipo",
            isPrimary = true,
            description = "Opens Zerodha Kite IPO section"
        ),
        BrokerOption(
            id = "groww",
            name = "Groww",
            packageName = "com.nextbillion.groww",
            ipoWebUrl = "https://groww.in/ipo",
            isPrimary = true,
            description = "Opens Groww IPO section"
        ),
        BrokerOption(
            id = "upstox",
            name = "Upstox",
            packageName = "in.upstox.app",
            ipoWebUrl = "https://upstox.com/ipo/",
            isPrimary = true,
            description = "Opens Upstox IPO section"
        ),
        BrokerOption(
            id = "angelone",
            name = "Angel One",
            packageName = "com.msf.angelmobile",
            ipoWebUrl = "https://www.angelone.in/ipo",
            isPrimary = false,
            description = "Opens Angel One IPO section"
        ),
        BrokerOption(
            id = "dhan",
            name = "Dhan",
            packageName = "com.dhan.live",
            ipoWebUrl = "https://dhan.co/ipo/",
            isPrimary = false,
            description = "Opens Dhan IPO section"
        ),
        BrokerOption(
            id = "fivepaisa",
            name = "5paisa",
            packageName = "com.fivepaisa.trade",
            ipoWebUrl = "https://www.5paisa.com/ipo",
            isPrimary = false,
            description = "Opens 5paisa IPO section"
        ),
        BrokerOption(
            id = "kotakneo",
            name = "Kotak Neo",
            packageName = "com.kotak.neo",
            ipoWebUrl = "https://www.kotaksecurities.com/ipo/",
            isPrimary = false,
            description = "Opens Kotak Securities IPO section"
        ),
        BrokerOption(
            id = "icicidirect",
            name = "ICICI Direct",
            packageName = "com.icici.direct",
            ipoWebUrl = "https://www.icicidirect.com/ipo",
            isPrimary = false,
            description = "Opens ICICI Direct IPO section"
        )
    )

    fun primaryBrokers(): List<BrokerOption> = brokers.filter { it.isPrimary }
    fun overflowBrokers(): List<BrokerOption> = brokers.filter { !it.isPrimary }

    /**
     * Attempts to open the broker's official IPO section URL in the installed broker app if supported,
     * falling back to the broker's installed app or official IPO web page in the browser.
     */
    fun openBrokerIpoSection(context: Context, broker: BrokerOption): Boolean {
        val webUri = Uri.parse(broker.ipoWebUrl)
        val appTargetedIntent = Intent(Intent.ACTION_VIEW, webUri).apply {
            setPackage(broker.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(appTargetedIntent)
            return true
        } catch (_: ActivityNotFoundException) {
            // Broker app does not handle direct HTTPS IPO deep link; try launching app or browser.
        }

        val launchAppIntent = context.packageManager.getLaunchIntentForPackage(broker.packageName)
        if (launchAppIntent != null) {
            launchAppIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(launchAppIntent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall back to browser below.
            }
        }

        return openUrl(context, broker.ipoWebUrl)
    }

    fun openUrl(context: Context, url: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
