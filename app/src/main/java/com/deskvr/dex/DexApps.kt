package com.deskvr.dex

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.deskvr.core.dex.DexApp

/** The phone's launchable apps (what its home screen shows). Needs the LAUNCHER <queries> entry in the manifest. */
object DexApps {
    fun load(context: Context): List<DexApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = if (android.os.Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        return found.mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            if (!ai.exported || !ai.enabled) return@mapNotNull null
            DexApp(ri.loadLabel(pm).toString().trim().ifEmpty { ai.packageName }, "${ai.packageName}/${ai.name}")
        }
    }

    /**
     * The launcher entry of one installed app, or null. Asks only about [packageName], so it is quick
     * enough for the GL thread (the full [load] reads every app's label: hundreds of milliseconds).
     */
    fun launcherFor(context: Context, packageName: String, label: String): DexApp? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val found = if (android.os.Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        val ai = found.firstOrNull { it.activityInfo?.let { a -> a.exported && a.enabled } == true }?.activityInfo ?: return null
        return DexApp(label, "${ai.packageName}/${ai.name}")
    }
}
