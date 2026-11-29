package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Self-diagnosis for "the app doesn't show up in my car".
 *
 * Android Auto hides any media app that did not come from Play unless *Unknown sources*
 * is ticked in its developer settings, so the usual cause is on the phone, not in the
 * APK. This checks the parts we can actually verify from inside the app and tells the
 * user exactly which step is missing, instead of guessing.
 */
object AutoCheck {

    private const val GEARHEAD = "com.google.android.projection.gearhead"

    data class Report(
        val serviceDiscoverable: Boolean,
        val carMetaDataPresent: Boolean,
        val autoInstalled: Boolean,
        val autoVersion: String,
        val installerPackage: String,
        val sideloaded: Boolean
    ) {
        val appSideOk: Boolean get() = serviceDiscoverable && carMetaDataPresent
    }

    fun run(ctx: Context): Report {
        val pm = ctx.packageManager

        // 1. Is our MediaBrowserService visible to other apps the way Auto looks for it?
        val intent = Intent("android.media.browse.MediaBrowserService")
        val services = runCatching { pm.queryIntentServices(intent, 0) }.getOrDefault(emptyList())
        val discoverable = services.any { it.serviceInfo?.packageName == ctx.packageName }

        // 2. Is the com.google.android.gms.car.application meta-data really in the manifest?
        val meta = runCatching {
            pm.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA)
                .metaData?.containsKey("com.google.android.gms.car.application") == true
        }.getOrDefault(false)

        // 3. Android Auto itself
        val version = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(GEARHEAD, 0).versionName ?: "?"
        }.getOrNull()
        val installed = version != null

        // 4. Where did this APK come from? Play installs skip the Unknown-sources rule.
        val installer = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30)
                pm.getInstallSourceInfo(ctx.packageName).installingPackageName ?: "sideload"
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(ctx.packageName) ?: "sideload"
        }.getOrDefault("sideload")

        return Report(
            serviceDiscoverable = discoverable,
            carMetaDataPresent = meta,
            autoInstalled = installed,
            autoVersion = version ?: "not installed",
            installerPackage = installer,
            sideloaded = installer != "com.android.vending"
        )
    }

    /** Human summary, deliberately blunt about which side the problem is on. */
    fun explain(r: Report): String = buildString {
        appendLine(if (r.appSideOk) "✅ App side is correct:" else "⚠️ App side problem:")
        appendLine(" · media browse service visible to other apps: ${yn(r.serviceDiscoverable)}")
        appendLine(" · car manifest entry present: ${yn(r.carMetaDataPresent)}")
        appendLine(" · Android Auto on this phone: ${r.autoVersion}")
        appendLine()
        if (!r.autoInstalled) {
            appendLine("Android Auto is not installed — install it from Play first.")
            return@buildString
        }
        if (r.sideloaded) {
            appendLine("This APK was installed outside Play (installer: ${r.installerPackage}).")
            appendLine("Android Auto hides such apps until you allow them:")
            appendLine("1. Settings → Connected devices → Connection preferences → Android Auto")
            appendLine("2. Scroll to the bottom, tap \"Version\" / \"Version and permission info\" 10 times")
            appendLine("3. Confirm, then ⋮ menu → Developer settings")
            appendLine("4. Tick \"Unknown sources\"")
            appendLine("5. Force-stop Android Auto, reconnect the car, then look in Customize launcher")
            appendLine()
            appendLine("If it still hides: reinstall this APK AFTER step 4 and clear Android Auto's cache.")
        } else {
            appendLine("Installed from Play — no Unknown-sources step needed.")
        }
    }

    private fun yn(b: Boolean) = if (b) "yes" else "NO"

    /** Opens Android Auto's own settings page (where the developer menu lives). */
    fun openAutoSettings(ctx: Context) {
        val tries = listOf(
            Intent(Intent.ACTION_MAIN).setClassName(
                GEARHEAD, "com.google.android.projection.gearhead.frx.PhoneFrxActivity"
            ),
            ctx.packageManager.getLaunchIntentForPackage(GEARHEAD),
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:$GEARHEAD"))
        )
        for (i in tries) {
            if (i == null) continue
            val ok = runCatching {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
            }.getOrDefault(false)
            if (ok) return
        }
    }
}
