package fr.niferx.sanspub

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

internal object SettingsIntents {
    private val msaPackages = listOf(
        "com.miui.systemAdSolution",
        "com.miui.msa.global",
        "com.miui.msa",
    )

    fun installedMsa(context: Context): String? {
        val manager = context.packageManager
        for (pkg in msaPackages) {
            try {
                manager.getPackageInfo(pkg, 0)
                return pkg
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }
        return null
    }

    fun openBattery(context: Context) {
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!start(context, request)) openApp(context, context.packageName)
    }

    fun openVpn(context: Context) {
        if (!start(context, Intent(Settings.ACTION_VPN_SETTINGS))) {
            start(context, Intent(Settings.ACTION_SETTINGS))
        }
    }

    fun openPrivateDns(context: Context) {
        val direct = Intent().setComponent(
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$PrivateDnsSettingsActivity",
            ),
        )
        if (!start(context, direct) && !start(context, Intent(Settings.ACTION_WIRELESS_SETTINGS))) {
            start(context, Intent(Settings.ACTION_SETTINGS))
        }
    }

    fun openAutostart(context: Context): Boolean {
        val component = ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity",
        )
        return start(context, Intent().setComponent(component))
    }

    fun openApp(context: Context, pkg: String) {
        start(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
            },
        )
    }

    private fun start(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
