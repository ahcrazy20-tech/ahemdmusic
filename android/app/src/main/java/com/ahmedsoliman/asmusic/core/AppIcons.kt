package com.ahmedsoliman.asmusic.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Home-screen icon choice, done with launcher aliases (only one is enabled at a time). */
object AppIcons {
    val CHOICES = listOf("Default" to "IconDefault", "Gold" to "IconGold", "Ocean" to "IconOcean", "Mono" to "IconMono")

    fun current(ctx: Context): String =
        ctx.getSharedPreferences("asmusic_icon", Context.MODE_PRIVATE).getString("alias", "IconDefault") ?: "IconDefault"

    fun set(ctx: Context, alias: String) {
        val pm = ctx.packageManager
        // enable the new one first so the app never has no launcher entry
        pm.setComponentEnabledSetting(
            ComponentName(ctx.packageName, "com.ahmedsoliman.asmusic.$alias"),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP
        )
        CHOICES.map { it.second }.filter { it != alias }.forEach {
            pm.setComponentEnabledSetting(
                ComponentName(ctx.packageName, "com.ahmedsoliman.asmusic.$it"),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
            )
        }
        ctx.getSharedPreferences("asmusic_icon", Context.MODE_PRIVATE).edit().putString("alias", alias).apply()
    }
}
