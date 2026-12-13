// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.app.ActivityManager
import android.content.Context

object DeviceMemory {
    @Volatile private var cached: Boolean? = null

    fun isLow(context: Context): Boolean {
        cached?.let { return it }
        val manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val low = manager != null && (manager.isLowRamDevice || manager.memoryClass <= 96)
        cached = low
        return low
    }

    fun scale(context: Context): Float = if (isLow(context)) 0.7f else 1f
}
