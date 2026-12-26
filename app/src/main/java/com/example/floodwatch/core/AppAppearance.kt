package com.example.floodwatch.core

import androidx.core.content.edit
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.example.floodwatch.R

enum class AppAppearance(val label: Int, private val mode: Int) {
    SYSTEM(R.string.fw_system_default, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(R.string.fw_light_mode, AppCompatDelegate.MODE_NIGHT_NO),
    DARK(R.string.fw_dark_mode, AppCompatDelegate.MODE_NIGHT_YES);

    fun select(context: Context) {
        preferences(context).edit { putString("theme", name) }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

        fun current(context: Context): AppAppearance {
            val saved = preferences(context).getString("theme", null)
            return entries.firstOrNull { it.name == saved } ?: SYSTEM
        }

        fun restore(context: Context) {
            AppCompatDelegate.setDefaultNightMode(current(context).mode)
        }
    }
}
