package com.deskvr.core.jarvis

/**
 * The conversation: when Jarvis listens, what a heard sentence means, and what it says back. Pure logic,
 * no Android, so every rule here has a test (JarvisSessionTest).
 *
 * Rules (each one chosen so Jarvis never acts on a sentence that wasn't meant for it):
 *  - A sentence must start with "Jarvis" (or "hey / okay Jarvis"). The rest is the command.
 *  - "Jarvis" alone wakes it: for [FOLLOW_UP_MS] the next sentence needs no wake word ("Yes?").
 *  - After a command, a short follow-up window lets you repeat or adjust without the name ("bigger",
 *    "bigger", "move it left"), but only for sentences the speech model is sure of ([FOLLOW_UP_CONFIDENCE]).
 *  - A command that needs free text ("search for") asks for it, and the next sentence is heard in
 *    free-form mode and taken as that text, wake word or not.
 *  - Asleep ("go to sleep"), only "Jarvis, wake up" is acted on.
 *  - Typed commands (the PC plugin door) skip the wake word and the confidence rules.
 */
class JarvisSession(var catalog: JarvisCatalog = JarvisCatalog()) {

    /** Which recogniser should hear the next sentence. */
    enum class Listen { COMMANDS, FREE_TEXT }

    data class Outcome(
        /** What to carry out, or null. */
        val command: JarvisCommand? = null,
        /** What Jarvis says (and shows) now, or null to say nothing yet (the scene replies after running [command]). */
        val say: String? = null,
        /** The sentence as shown on the Jarvis screen ("You: open youtube"), or null when it was ignored. */
        val heard: String? = null,
        val listen: Listen = Listen.COMMANDS,
    ) {
        val ignored: Boolean get() = heard == null
    }

    var asleep = false
        private set
    /** Until when a sentence without the wake word is accepted (0 = not). */
    private var followUntilMs = 0L
    /** True while [followUntilMs] came from the wake word alone (any confidence is fine then). */
    private var wokenByName = false
    private var pending: TextSlot? = null
    private var pendingUntilMs = 0L
    /** Last thing Jarvis said, for "repeat that". */
    var lastSaid: String = ""
        private set

    val waitingForText: TextSlot? get() = pending

    fun listenMode(nowMs: Long): Listen = if (pending != null && nowMs < pendingUntilMs) Listen.FREE_TEXT else Listen.COMMANDS

    /** Jarvis asks for text itself (dictation without Wispr Flow): the next sentence is [slot]'s text. */
    fun ask(slot: TextSlot, nowMs: Long) {
        pending = slot
        pendingUntilMs = nowMs + TEXT_WAIT_MS
    }

    /** Something Jarvis said (kept for "repeat that"). */
    fun said(text: String) { if (text.isNotBlank()) lastSaid = text }

    /**
     * A sentence from the speech model. [freeText] is true when it came from the free-form recogniser.
     * [confidence] is the model's average word confidence, 0..1 (1 when unknown). [alt] is the same
     * sound heard again by the free-form recogniser, for "open ..." sentences (see JarvisCatalog.pickOpenHearing).
     */
    fun heard(text: String, nowMs: Long, freeText: Boolean = false, confidence: Float = 1f, alt: String? = null): Outcome {
        var clean = text.trim()
        var confidence = confidence
        // "Jarvis, open <a name the command list doesn't know>": the free-form re-hearing [alt] gives the name.
        if (!freeText && pending == null) {
            val picked = catalog.pickOpenHearing(clean, alt)
            if (picked != clean) { clean = picked; confidence = maxOf(confidence, MIN_CONFIDENCE) }
        }
        if (clean.isEmpty() || JarvisCatalog.normalize(clean).let { it.isEmpty() || it == "unk" }) return Outcome()
        // Waiting for the text of "search for ...": this sentence is it.
        val slot = pending
        if (slot != null) {
            if (nowMs >= pendingUntilMs) {
                pending = null
            } else {
                pending = null
                val body = JarvisCatalog.stripWake(clean) ?: clean
                val n = JarvisCatalog.normalize(body)
                if (n in CANCEL_WORDS) return reply(clean, "Okay, never mind.")
                val cmd = slot.complete(body) ?: return reply(clean, "I didn't catch that.")
                followUntilMs = nowMs + FOLLOW_UP_MS; wokenByName = false
                return Outcome(cmd, null, clean)
            }
        }
        if (freeText) return Outcome() // free-form speech outside a question is never a command
        val stripped = JarvisCatalog.stripWake(clean)
        val following = nowMs < followUntilMs && (wokenByName || confidence >= FOLLOW_UP_CONFIDENCE)
        val body = when {
            stripped != null -> stripped
            following -> clean
            else -> return Outcome() // not for Jarvis
        }
        if (stripped != null && confidence < MIN_CONFIDENCE) return Outcome()
        // Without the name, only an exact command counts: other speech near the phone comes out of the
        // speech model as a jumble of command words ("that where resize to the"), never as a whole phrase.
        if (stripped == null && !wokenByName && JarvisCatalog.normalize(body) !in catalog.phrases) return Outcome()
        if (body.isBlank()) {
            if (asleep) return Outcome()
            followUntilMs = nowMs + FOLLOW_UP_MS; wokenByName = true
            return reply(clean, "Yes?")
        }
        return run(clean, body, nowMs)
    }

    /** A typed command (no wake word needed): from the PC plugin door or a keyboard. */
    fun typed(text: String, nowMs: Long): Outcome {
        val clean = text.trim()
        if (clean.isEmpty()) return Outcome()
        val body = JarvisCatalog.stripWake(clean) ?: clean
        if (body.isBlank()) return reply(clean, "Yes?")
        val slot = pending
        if (slot != null && nowMs < pendingUntilMs) {
            pending = null
            slot.complete(body)?.let { return Outcome(it, null, clean) }
        }
        return run(clean, body, nowMs, typed = true)
    }

    private fun run(shown: String, body: String, nowMs: Long, typed: Boolean = false): Outcome {
        return when (val p = catalog.parse(body)) {
            is JarvisCatalog.Parse.Command -> {
                val c = p.command
                if (asleep && c != JarvisCommand.Wake) return Outcome()
                when (c) {
                    JarvisCommand.Sleep -> { asleep = true; followUntilMs = 0L; reply(shown, "Going quiet. Say \"Jarvis, wake up\" when you need me.") }
                    JarvisCommand.Wake -> { asleep = false; followUntilMs = nowMs + FOLLOW_UP_MS; wokenByName = true; reply(shown, "I'm listening.") }
                    JarvisCommand.Cancel -> { followUntilMs = 0L; Outcome(c, null, shown) }
                    JarvisCommand.Repeat -> reply(shown, lastSaid.ifBlank { "I haven't said anything yet." })
                    else -> {
                        followUntilMs = nowMs + FOLLOW_UP_MS; wokenByName = false
                        Outcome(c, null, shown)
                    }
                }
            }
            is JarvisCatalog.Parse.NeedsText -> {
                if (asleep) return Outcome()
                pending = p.slot
                pendingUntilMs = nowMs + TEXT_WAIT_MS
                reply(shown, p.slot.question, if (typed) Listen.COMMANDS else Listen.FREE_TEXT)
            }
            JarvisCatalog.Parse.Unknown -> {
                if (asleep) return Outcome()
                reply(shown, "Sorry, I can't do that yet. Say \"Jarvis, help\" to see what I can do.")
            }
        }
    }

    private fun reply(heard: String, say: String, listen: Listen = Listen.COMMANDS): Outcome {
        lastSaid = say
        return Outcome(null, say, heard, listen)
    }

    /** Called often: a question nobody answered is dropped (and Jarvis listens for commands again). */
    fun tick(nowMs: Long): Boolean {
        if (pending != null && nowMs >= pendingUntilMs) { pending = null; return true }
        return false
    }

    companion object {
        const val FOLLOW_UP_MS = 6_000L
        const val TEXT_WAIT_MS = 10_000L
        /** Without the name, only sentences the model is this sure of count. */
        const val FOLLOW_UP_CONFIDENCE = 0.85f
        /** With the name, below this the whole sentence is ignored (the model was guessing). */
        const val MIN_CONFIDENCE = 0.45f
        private val CANCEL_WORDS = setOf("cancel", "never mind", "nevermind", "forget it", "stop", "no")
    }
}
