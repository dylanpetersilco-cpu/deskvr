package com.deskvr.core.diag

/** Outcome of one "Check my setup" item. */
enum class CheckStatus { PASS, WARN, FAIL, INFO }

/**
 * One line of the self-test: what was checked, what was found and, if it isn't fine, what to do
 * (in plain words, for someone who isn't technical).
 */
data class CheckResult(val title: String, val status: CheckStatus, val detail: String, val fix: String? = null)

/**
 * Builds the plain-text "debug report" you paste back when something doesn't work. Secrets (the PC
 * token) are masked. Pure, so it is unit-tested.
 */
object DebugReport {
    /** Keys whose values are never written out in full. */
    private val SECRET_KEYS = setOf("pcToken", "token")

    fun mask(value: String): String = when {
        value.isEmpty() -> "(empty)"
        value.length <= 4 -> "****"
        else -> value.take(2) + "*".repeat(value.length - 4) + value.takeLast(2)
    }

    /** "key=value" pairs from a data-class toString(), with secrets masked. */
    fun maskSettings(dataClassText: String): String =
        Regex("""\b(\w+)=([^,()]*)""").replace(dataClassText) { m ->
            val k = m.groupValues[1]; val v = m.groupValues[2]
            if (k in SECRET_KEYS) "$k=${mask(v)}" else m.value
        }

    fun summary(checks: List<CheckResult>): String {
        val fails = checks.count { it.status == CheckStatus.FAIL }
        val warns = checks.count { it.status == CheckStatus.WARN }
        return when {
            fails > 0 -> "$fails problem(s) to fix" + if (warns > 0) ", $warns warning(s)" else ""
            warns > 0 -> "Ready, with $warns warning(s)"
            else -> "Everything looks ready"
        }
    }

    fun build(
        appVersion: String,
        device: String,
        checks: List<CheckResult>,
        settingsText: String,
        sections: Map<String, String> = emptyMap(),
    ): String = buildString {
        appendLine("DeskVR debug report")
        appendLine("App: $appVersion")
        appendLine("Device: $device")
        appendLine("Summary: ${summary(checks)}")
        appendLine()
        appendLine("== Checks ==")
        for (c in checks) {
            appendLine("[${c.status}] ${c.title}: ${c.detail}")
            c.fix?.let { appendLine("    fix: $it") }
        }
        appendLine()
        appendLine("== Settings ==")
        appendLine(maskSettings(settingsText))
        for ((name, body) in sections) {
            appendLine()
            appendLine("== $name ==")
            appendLine(body.trimEnd())
        }
    }
}
