package com.viruchith.shredder

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * ShredderPreferences manages storage and retrieval of application-specific configurations,
 * such as the selected shredding algorithm and customized buffer sizes.
 */
class ShredderPreferences private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("shredder_prefs", Context.MODE_PRIVATE)

    fun getSelectedAlgorithm(): ShredAlgorithm {
        val name = prefs.getString("selected_algorithm", ShredAlgorithm.Standard.name)
            ?: ShredAlgorithm.Standard.name
        return ShredAlgorithm.fromName(name)
    }

    fun setSelectedAlgorithm(algorithm: ShredAlgorithm) {
        prefs.edit(commit = true) {
            putString("selected_algorithm", algorithm.name)
        }
    }

    fun getBufferSize(): Int {
        return prefs.getInt("buffer_size", 1024 * 1024) // Default 1MB buffer
    }

    fun setBufferSize(size: Int) {
        prefs.edit(commit = true) {
            putInt("buffer_size", size)
        }
    }

    fun isDeleteAfterShredEnabled(): Boolean {
        return prefs.getBoolean(KEY_DELETE_AFTER_SHRED, false)
    }

    fun setDeleteAfterShredEnabled(enabled: Boolean) {
        prefs.edit(commit = true) {
            putBoolean(KEY_DELETE_AFTER_SHRED, enabled)
        }
    }

    fun isAllowHighRiskOverrideEnabled(): Boolean {
        return prefs.getBoolean(KEY_ALLOW_HIGH_RISK_OVERRIDE, false)
    }

    fun setAllowHighRiskOverrideEnabled(enabled: Boolean) {
        prefs.edit(commit = true) {
            putBoolean(KEY_ALLOW_HIGH_RISK_OVERRIDE, enabled)
        }
    }

    fun isAutoUpdateCheckEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_UPDATE_CHECK, true)
    }

    fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        prefs.edit(commit = true) {
            putBoolean(KEY_AUTO_UPDATE_CHECK, enabled)
        }
    }

    fun getLastUpdateCheckTime(): Long {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK_TIME, 0L)
    }

    fun setLastUpdateCheckTime(time: Long) {
        prefs.edit(commit = true) {
            putLong(KEY_LAST_UPDATE_CHECK_TIME, time)
        }
    }

    companion object {
        private const val KEY_DELETE_AFTER_SHRED = "delete_after_shred"
        private const val KEY_ALLOW_HIGH_RISK_OVERRIDE = "allow_high_risk_override"
        private const val KEY_AUTO_UPDATE_CHECK = "auto_update_check"
        private const val KEY_LAST_UPDATE_CHECK_TIME = "last_update_check_time"

        @Volatile
        private var INSTANCE: ShredderPreferences? = null

        fun getInstance(context: Context): ShredderPreferences {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ShredderPreferences(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
