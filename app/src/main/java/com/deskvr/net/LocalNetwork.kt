package com.deskvr.net

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17 (API 37) "local network" permission. Without it, apps that target 37 get EPERM on every
 * UDP send to the LAN (so "Find my PC" finds nothing) and time out on TCP to Wi-Fi addresses. Seen on
 * Dylan's Galaxy S23 on Android 17: `discovery send ... failed: EPERM`. Older Android grants it implicitly.
 * Part of the Nearby devices group. The USB cable (127.0.0.1 through adb) does not need the LAN.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** The permission to ask for, or empty when there is nothing to ask. */
    fun needed(ctx: Context): List<String> =
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(ctx, PERMISSION) != PackageManager.PERMISSION_GRANTED
        ) listOf(PERMISSION) else emptyList()

    fun granted(ctx: Context): Boolean = needed(ctx).isEmpty()
}
