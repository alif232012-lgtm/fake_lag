package com.pingrem.sim

import android.content.Context
import android.content.Intent

object PingRemPrefs {
    private const val PREFS_NAME = "pingrem_prefs"
    private const val KEY_TARGET_PACKAGE = "target_package"
    private const val KEY_OPACITY_PERCENT = "opacity_percent"
    private const val KEY_REM_ACTIVE = "rem_active"
    private const val KEY_OVERLAY_VISIBLE = "overlay_visible"

    const val ACTION_STATE_CHANGED = "com.pingrem.sim.ACTION_STATE_CHANGED"
    const val ACTION_OPACITY_CHANGED = "com.pingrem.sim.ACTION_OPACITY_CHANGED"
    const val EXTRA_REM_ACTIVE = "extra_rem_active"
    const val EXTRA_OPACITY = "extra_opacity"

    fun getTargetPackage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TARGET_PACKAGE, "com.contoh.kasseninpro")?.trim().orEmpty()
    }

    fun setTargetPackage(context: Context, pkg: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TARGET_PACKAGE, pkg.trim())
            .apply()
    }

    fun getOpacityPercent(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_OPACITY_PERCENT, 85).coerceIn(25, 100)
    }

    fun setOpacityPercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(25, 100)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_OPACITY_PERCENT, clamped)
            .apply()
        context.sendBroadcast(Intent(ACTION_OPACITY_CHANGED).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_OPACITY, clamped)
        })
    }

    fun isRemActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_REM_ACTIVE, false)
    }

    fun setRemActive(context: Context, active: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REM_ACTIVE, active)
            .apply()
        context.sendBroadcast(Intent(ACTION_STATE_CHANGED).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_REM_ACTIVE, active)
        })
    }

    fun isOverlayVisible(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_OVERLAY_VISIBLE, false)
    }

    fun setOverlayVisible(context: Context, visible: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_OVERLAY_VISIBLE, visible)
            .apply()
    }
}