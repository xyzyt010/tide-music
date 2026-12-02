package com.example.tidemusic.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

object BatteryOptimizationHelper {

    private const val PREFS_NAME = "app_settings"
    private const val KEY_BATTERY_PROMPTED = "battery_optimization_prompted"

    /**
     * Checks if Tide Music is exempted from Android's background battery restrictions / Doze mode.
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasPrompted(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BATTERY_PROMPTED, false)
    }

    fun markPrompted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
    }

    /**
     * Launches the system dialog or settings to allow unrestricted background execution.
     */
    fun requestIgnoreBatteryOptimizations(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                context.startActivity(fallbackIntent)
            } catch (_: Exception) {}
        }
    }

    fun shouldShowBackgroundPermissionPrompt(context: Context): Boolean {
        return !isIgnoringBatteryOptimizations(context) && !hasPrompted(context)
    }

    /**
     * Legacy AlertDialog helper preserved for compatibility.
     */
    fun promptIfNeeded(activity: Activity) {
        if (!shouldShowBackgroundPermissionPrompt(activity)) return
        markPrompted(activity)
        android.app.AlertDialog.Builder(activity)
            .setTitle("Keep Music Playing in Background")
            .setMessage("Android power saving can pause playback when you remove Tide Music from Recent Apps or lock your screen.\n\nAllow unrestricted background playback so music keeps playing cleanly (and stops cleanly when paused after closing)?")
            .setPositiveButton("Allow") { _, _ ->
                requestIgnoreBatteryOptimizations(activity)
            }
            .setNegativeButton("Not now", null)
            .show()
    }
}
