package com.deskvr.core.dex

import kotlin.math.roundToInt

/**
 * The phone's apps in VR (once a separate "DeX mode"): Android apps on the phone's own virtual displays, shown as screens in VR.
 * Pure logic (no Android types) so it is unit-tested on the build machine.
 *
 * How it works on the phone (app module): a helper running with Android's "shell" rights (started
 * through Shizuku) creates a virtual display whose picture goes straight into a DeskVR texture, opens
 * apps on it in desktop (freeform) windows, and injects touches and keys there. Samsung's own DeX
 * desktop can't be used: it only starts on a physical (HDMI/USB-C) or Miracast display.
 */
object Dex {
    /** Android's windowing mode for free-floating, resizable windows (WindowConfiguration.WINDOWING_MODE_FREEFORM). */
    const val WINDOWING_MODE_FREEFORM = 5
    /** Intent flags: FLAG_ACTIVITY_NEW_TASK. */
    const val FLAG_NEW_TASK = 0x10000000
    /** FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK. */
    const val FLAG_NEW_TASK_MULTIPLE = 0x18000000

    /** Most phone displays at once: the desktop plus three app windows (each one is rendered by the phone's GPU). */
    const val MAX_DISPLAYS = 4
    /** Package of the Shizuku app (free, open source) that gives DeskVR the shell rights it needs. */
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHIZUKU_PAGE = "https://github.com/RikkaApps/Shizuku/releases/latest"
    const val SHIZUKU_STORE = "market://details?id=moe.shizuku.privileged.api"
    /** Lowest Shizuku service version with user services that get a Context (v13). */
    const val MIN_SHIZUKU_VERSION = 13

    /** Source strings stored in a screen's state. */
    const val DESKTOP_SOURCE = "dex:desktop"
    const val PHONE_SOURCE = "dex:phone"
    fun appSource(component: String) = "dex:app:$component"
    fun componentOf(source: String): String? = source.removePrefix("dex:app:").takeIf { source.startsWith("dex:app:") && isComponent(it) }

    /** "package/class" with only the characters Android allows in package and class names. */
    fun isComponent(s: String): Boolean {
        val slash = s.indexOf('/')
        if (slash <= 0 || slash == s.length - 1 || s.indexOf('/', slash + 1) >= 0) return false
        return s.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '/' || it == '$' }
    }
}

/** How big the DeX desktop is: bigger text (default, easier to read in a headset) or more space. */
enum class DexDesktopSize(val label: String, val width: Int, val height: Int, val dpi: Int) {
    BIGGER_TEXT("Bigger text", 1600, 900, 220),
    MORE_SPACE("More space", 1920, 1080, 180),
}

/** Pixel size and density of one virtual display. */
data class DexDisplaySpec(val width: Int, val height: Int, val dpi: Int) {
    val aspect: Float get() = width.toFloat() / height

    companion object {
        fun desktop(size: DexDesktopSize) = DexDisplaySpec(size.width, size.height, size.dpi)
        /** An app in its own floating window: tablet-like 16:10 landscape at the desktop's density. */
        fun appWindow(size: DexDesktopSize) = DexDisplaySpec(1280, 800, size.dpi)

        /** Used when the phone's own screen size can't be read. Galaxy S23: 1080 x 2340. */
        val PHONE_FALLBACK = DexDisplaySpec(1080, 2340, 420)
        /** The phone screen's short side, at most (sharp in the headset without costing a QHD+ display's GPU time). */
        const val PHONE_MAX_SHORT = 1080

        /**
         * The phone screen: the phone's own shape held upright (portrait), at its own density so apps lay
         * out exactly as on the phone, scaled down to [PHONE_MAX_SHORT] across when the phone runs at a
         * higher resolution. [w], [h] and [dpi] are the phone's real screen in any orientation.
         */
        fun phone(w: Int, h: Int, dpi: Int): DexDisplaySpec {
            val short = minOf(w, h); val long = maxOf(w, h)
            if (short < 320 || long < short || long > short * 4 || dpi !in 120..800) return PHONE_FALLBACK
            val k = if (short > PHONE_MAX_SHORT) PHONE_MAX_SHORT.toFloat() / short else 1f
            fun even(v: Float) = (v.roundToInt() / 2) * 2
            return DexDisplaySpec(even(short * k), even(long * k), (dpi * k).roundToInt().coerceIn(120, 640))
        }
    }
}

/** Panel point (0..1, v down) on a picture of [spec] -> display pixel. */
object DexTouch {
    fun toPixel(u: Float, v: Float, spec: DexDisplaySpec): Pair<Float, Float> {
        val x = (u.coerceIn(0f, 1f) * spec.width).coerceAtMost(spec.width - 1f)
        val y = (v.coerceIn(0f, 1f) * spec.height).coerceAtMost(spec.height - 1f)
        return x to y
    }
}

/** One launchable phone app. [component] is "package/activity". */
data class DexApp(val label: String, val component: String) {
    val packageName: String get() = component.substringBefore('/')
}

/**
 * The Apps panel's list: recently opened apps first (most recent first), then the rest A-Z, without
 * DeskVR itself and without duplicates; shown [PAGE_SIZE] at a time.
 */
object DexAppCatalog {
    const val PAGE_SIZE = 12
    const val MAX_RECENTS = 3

    fun order(apps: List<DexApp>, recents: List<String>, selfPackage: String): List<DexApp> {
        val usable = apps.filter { it.packageName != selfPackage && Dex.isComponent(it.component) }
            .distinctBy { it.component }
        val byComp = usable.associateBy { it.component }
        val recent = recents.distinct().mapNotNull { byComp[it] }.take(MAX_RECENTS)
        val rest = usable.filter { it !in recent }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        return recent + rest
    }

    fun pageCount(total: Int): Int = if (total <= 0) 1 else (total + PAGE_SIZE - 1) / PAGE_SIZE
    fun page(list: List<DexApp>, page: Int): List<DexApp> {
        val p = page.coerceIn(0, pageCount(list.size) - 1)
        return list.drop(p * PAGE_SIZE).take(PAGE_SIZE)
    }

    /** New recents list after opening [component]: it moves to the front, at most 8 kept. */
    fun touched(recents: List<String>, component: String): List<String> =
        (listOf(component) + recents.filter { it != component }).take(8)
}

/**
 * The `am start` command the shell helper runs. Built as an argument list (never one shell string),
 * so an app name or URL can't run anything else.
 */
object DexLaunch {
    fun forApp(component: String, displayId: Int, freeform: Boolean): List<String> {
        require(Dex.isComponent(component)) { "Not an app component: $component" }
        return listOf("am", "start", "--user", "current", "--display", displayId.toString()) +
            (if (freeform) listOf("--windowingMode", Dex.WINDOWING_MODE_FREEFORM.toString()) else emptyList()) +
            listOf("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                "-f", Dex.FLAG_NEW_TASK.toString(), "-n", component)
    }

    /** Opens a web address in the phone's own browser on that display. Only http(s) addresses. */
    fun forUrl(url: String, displayId: Int, freeform: Boolean): List<String> {
        require(isWebUrl(url)) { "Not a web address: $url" }
        return listOf("am", "start", "--user", "current", "--display", displayId.toString()) +
            (if (freeform) listOf("--windowingMode", Dex.WINDOWING_MODE_FREEFORM.toString()) else emptyList()) +
            listOf("-a", "android.intent.action.VIEW", "-f", Dex.FLAG_NEW_TASK_MULTIPLE.toString(), "-d", url)
    }

    fun isWebUrl(url: String): Boolean =
        (url.startsWith("https://") || url.startsWith("http://")) && url.none { it.isWhitespace() || it.code < 32 }

    /** `am start` prints "Error:" / "Exception" lines on failure but still exits 0 on some phones. */
    fun failed(exitCode: Int, output: String): Boolean =
        exitCode != 0 || output.lines().any { val t = it.trim(); t.startsWith("Error") || t.contains("Exception") }

    /** One short line for the headset from `am`'s output. */
    fun reason(output: String): String =
        output.lines().map { it.trim() }.firstOrNull { it.startsWith("Error") || it.contains("Exception") }
            ?.removePrefix("Error:")?.trim()?.take(120) ?: "the phone refused to open it"
}

/** Where the phone is in the one-time setup phone apps need, and what to tell the person. */
enum class DexSetupState { NOT_INSTALLED, NOT_RUNNING, TOO_OLD, NEEDS_PERMISSION, DENIED, READY }

object DexSetup {
    fun state(installed: Boolean, running: Boolean, version: Int, permitted: Boolean, deniedForever: Boolean): DexSetupState = when {
        !installed -> DexSetupState.NOT_INSTALLED
        !running -> DexSetupState.NOT_RUNNING
        version < Dex.MIN_SHIZUKU_VERSION -> DexSetupState.TOO_OLD
        permitted -> DexSetupState.READY
        deniedForever -> DexSetupState.DENIED
        else -> DexSetupState.NEEDS_PERMISSION
    }

    /** Plain steps for a beginner, one per line. */
    fun steps(s: DexSetupState): List<String> = when (s) {
        DexSetupState.NOT_INSTALLED -> listOf(
            "Phone apps in VR need one free, open-source helper app called Shizuku.",
            "1. Tap \"Get Shizuku\" and install it.",
            "2. Come back here; the next step appears.")
        DexSetupState.NOT_RUNNING -> listOf(
            "Shizuku is installed but not started (it has to be started again after every phone restart).",
            "1. Connect to any Wi-Fi (nothing leaves the phone; it talks to itself).",
            "2. Tap \"Open Shizuku\", then \"Start via Wireless debugging\" and follow its steps (the first time it asks you to pair once from the notification).",
            "3. Come back here when Shizuku says it is running.")
        DexSetupState.TOO_OLD -> listOf(
            "Your Shizuku is too old for DeskVR.",
            "Tap \"Get Shizuku\" and install the newest version, then start it again.")
        DexSetupState.NEEDS_PERMISSION -> listOf(
            "Shizuku is running. One last step:",
            "Tap \"Allow DeskVR\" and choose Allow.")
        DexSetupState.DENIED -> listOf(
            "DeskVR was refused in Shizuku.",
            "Open Shizuku, go to its list of apps, and switch DeskVR on.")
        DexSetupState.READY -> listOf("Ready: Android apps open on a desktop in the headset.")
    }

    /** Without the helper everything else still works, with DeskVR's own web screens instead of Android apps. */
    const val WEB_ONLY_NOTE = "Without Shizuku, everything else still works: the PC, websites, photos and videos. Only your phone's apps can't open in VR."
}
