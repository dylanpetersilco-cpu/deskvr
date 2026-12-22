package com.deskvr.core.jarvis

import com.deskvr.core.env.Environment
import com.deskvr.core.screens.SnapLayout

/**
 * Every sentence Jarvis understands, built from a few templates. One list does three jobs:
 *  - the offline speech model is told exactly these sentences (a grammar), which makes it accurate
 *    for commands even with the small free model (tested: "Jarvis, pull up Instagram" is heard right
 *    with a grammar and as "miss pulled up instagram" without one);
 *  - a heard sentence is looked up here to get its [JarvisCommand];
 *  - typed text (from the PC plugin door or a keyboard) is matched here, loosely.
 *
 * Scene names can change (you name your own), so the catalogue is rebuilt with the current names.
 */
class JarvisCatalog(sceneNames: List<String> = listOf("Work", "Film", "Gaming")) {

    /** A phrase is either a full command or the start of one that needs free text ([TextSlot]). */
    sealed interface Entry {
        data class Command(val command: JarvisCommand) : Entry
        data class Slot(val slot: TextSlot) : Entry
    }

    /** Normalised phrase -> entry. Insertion order is kept, so the first definition of a phrase wins. */
    val phrases: Map<String, Entry>
    /** Same entries keyed with filler words removed, for loose matching of typed text. */
    private val loose: Map<String, Entry>
    private val sceneNames: List<String> = sceneNames.map { it.trim() }.filter { it.isNotEmpty() }

    init {
        val b = Builder()
        b.define(this.sceneNames)
        phrases = b.map
        loose = LinkedHashMap<String, Entry>().also { m -> for ((k, v) in phrases) m.putIfAbsent(looseKey(k), v) }
    }

    /**
     * Phrases for the speech model's grammar: each command with and without a wake word in front, the
     * wake words alone, and "[unk]" so that other speech is heard as "unknown" instead of being forced
     * onto the nearest command.
     */
    fun grammar(): List<String> {
        // A set: "jarvis bigger" is both "bigger" with the wake word and "make jarvis bigger" said short.
        val out = LinkedHashSet<String>(phrases.size * 2 + 8)
        out += WAKE_WORDS
        for (p in phrases.keys) { out += p; out += "jarvis $p" }
        // "Open <a name the list doesn't have>": the open words followed by unknown words, so the sentence
        // still comes out as "jarvis open [unk] [unk]" and the voice re-hears its end in free-form mode.
        for (v in OPEN_VERBS) for (n in 1..4) {
            val unk = List(n) { "[unk]" }.joinToString(" ")
            out += "$v $unk"; out += "jarvis $v $unk"
        }
        out += "[unk]"
        return out.toList()
    }

    /** Every word the grammar uses (for checking against the speech model's vocabulary). */
    fun words(): Set<String> = grammar().flatMap { it.split(' ') }.filter { it != "[unk]" }.toSet()

    /** Result of reading one sentence. */
    sealed interface Parse {
        data class Command(val command: JarvisCommand) : Parse
        /** Needs free text: ask [slot]'s question, then listen for it. */
        data class NeedsText(val slot: TextSlot) : Parse
        data object Unknown : Parse
    }

    /**
     * Reads [text] (already without the wake word). Exact phrases first; then a phrase that needs free
     * text followed by that text ("search for spider man trailer"); then a loose match that ignores
     * polite words and small slips.
     */
    fun parse(text: String): Parse {
        val n = normalize(text)
        if (n.isEmpty()) return Parse.Unknown
        phrases[n]?.let { return it.toParse() }
        // A slot phrase with its text after it. Longest slot phrase first ("search youtube for" before "search").
        for ((p, e) in slotPrefixes) {
            if (n.startsWith("$p ")) {
                // "open the pc screen" is still the PC screen, not a search for "pc screen".
                if (e.slot == TextSlot.OPEN || e.slot == TextSlot.GO_TO) (loose[looseKey(n)] as? Entry.Command)?.let { return it.toParse() }
                val rest = text.trim().let { original -> restAfterWords(original, p.split(' ').size) }
                return (e.slot.complete(rest)?.let { Parse.Command(it) } ?: Parse.NeedsText(e.slot))
            }
        }
        val lk = looseKey(n)
        loose[lk]?.let { return it.toParse() }
        // "open github" / "go to github dot com": a site Jarvis has no name for.
        for (verb in listOf("open", "go to", "pull up", "launch", "bring up", "show me")) {
            if (n.startsWith("$verb ")) {
                val rest = restAfterWords(text.trim(), verb.split(' ').size)
                TextSlot.openCommand(rest)?.let { return Parse.Command(it) }
            }
        }
        return bestLoose(lk)?.toParse() ?: Parse.Unknown
    }

    /**
     * The sentence to act on when the command list heard an "open ..." sentence and the free-form
     * recogniser re-heard the same sound as [alt]. The command list can only hear names it knows, so for
     * any other name it hears the nearest words it has ("open up google slides" came out of the real
     * model as "open up google lights", "launch blender" as "launch flat"). Its answer is kept only when
     * it is a whole command it knows ("open youtube") and the free-form name sounds the same ("you tube");
     * otherwise the free-form name wins. Returns [text] unchanged when it isn't an "open" sentence.
     */
    fun pickOpenHearing(text: String, alt: String?): String {
        val wake = stripWake(text)
        val body = wake ?: text
        val verb = openVerbOf(body) ?: return text
        val gName = normalize(restAfterWords(body.replace("[unk]", " ").trim(), verb.split(' ').size)).split(' ').filter { it.isNotEmpty() }
        val altName = alt?.let { freeOpenName(it) }.orEmpty()
        val known = !body.contains("[unk]") && gName.isNotEmpty() && normalize(body) in phrases
        val sameSound = similarity(gName.joinToString(""), altName.joinToString("")) >= 0.75f
        val name = if (altName.isEmpty() || (known && sameSound)) gName else altName
        return (if (wake != null) "jarvis " else "") + verb + if (name.isEmpty()) "" else " " + name.joinToString(" ")
    }

    private fun Entry.toParse(): Parse = when (this) {
        is Entry.Command -> Parse.Command(command)
        is Entry.Slot -> Parse.NeedsText(slot)
    }

    private val slotPrefixes: List<Pair<String, Entry.Slot>> by lazy {
        phrases.entries.mapNotNull { (k, v) -> (v as? Entry.Slot)?.let { k to it } }.sortedByDescending { it.first.length }
    }

    /** Closest phrase by word-level edit distance, if it is close enough (one wrong word in five). */
    private fun bestLoose(key: String): Entry? {
        val words = key.split(' ').filter { it.isNotEmpty() }
        if (words.size < 2) return null
        var best: Entry? = null
        var bestScore = 0f
        for ((k, v) in loose) {
            if (v is Entry.Slot) continue
            val kw = k.split(' ')
            if (kw.size < 2 || kotlin.math.abs(kw.size - words.size) > 1) continue
            val d = editDistance(words, kw)
            val score = 1f - d.toFloat() / maxOf(words.size, kw.size)
            if (score > bestScore) { bestScore = score; best = v }
        }
        return if (bestScore >= 0.75f) best else null
    }

    /** Help text for the Jarvis screen: a few examples per group. */
    fun examples(): List<Pair<String, List<String>>> = listOf(
        "Open" to listOf("Pull up Instagram", "Open up Google Slides", "Open Steam", "Show my PC", "Show my phone", "Search for spider man trailer"),
        "Screens" to listOf("Make it bigger", "Make it sixty inches", "Move it left", "Bring YouTube here", "Close Netflix", "Maximize it", "Pin everything"),
        "Pages" to listOf("Run the scroll command", "Scroll down a little", "Scroll to the top", "Keep scrolling", "Click", "Pause the video", "Go back"),
        "Scenes" to listOf("Switch to the ${sceneNames.getOrElse(1) { "Film" }} scene", "Next scene", "Save this as Study", "Save this scene"),
        "World" to listOf("Take me to space", "Back to my room", "Show my room", "Recenter", "Tidy up", "Cinema mode"),
        "More" to listOf("Start recording", "Show VR view", "Volume up", "What time is it", "Set a timer for five minutes", "Go to sleep"),
    )

    companion object {
        val WAKE_WORDS = listOf("jarvis", "hey jarvis", "okay jarvis", "ok jarvis")

        /** Words that start "open <anything>" (Dylan says "open up ..."). "go to" is its own slot (a website). */
        val OPEN_VERBS = listOf("open", "open up", "launch", "pull up", "bring up", "go to")

        /** The open words [body] starts with (longest first), or null. */
        fun openVerbOf(body: String): String? {
            val n = normalize(body.replace("[unk]", " "))
            return OPEN_VERBS.sortedByDescending { it.length }.firstOrNull { n == it || n.startsWith("$it ") }
        }

        /** 1 for the same letters, 0 for nothing alike (edit distance over the longer length). */
        internal fun similarity(a: String, b: String): Float {
            if (a.isEmpty() || b.isEmpty()) return if (a == b) 1f else 0f
            return 1f - editDistance(a.toList(), b.toList()).toFloat() / maxOf(a.length, b.length)
        }

        /** The name after the first open words in free-form speech ("jarvis open up google slides" -> google slides). */
        internal fun freeOpenName(alt: String): List<String> {
            val w = normalize(alt).split(' ').filter { it.isNotEmpty() }
            for (i in w.indices) {
                for (v in OPEN_VERBS.sortedByDescending { it.length }) {
                    val vw = v.split(' ')
                    if (i + vw.size <= w.size && w.subList(i, i + vw.size) == vw) {
                        return w.drop(i + vw.size).let { if (vw == listOf("open") && it.firstOrNull() == "up") it.drop(1) else it }
                    }
                }
            }
            return emptyList()
        }

        /** Lower case, digits as words, punctuation and apostrophes gone, single spaces. */
        fun normalize(text: String): String {
            val lower = text.lowercase()
                .replace("re-center", "recenter").replace("re-centre", "recenter").replace("recentre", "recenter")
                .replace("passthrough", "pass through").replace("tiktok", "tick tock").replace("+", " plus ")
            val spaced = lower.replace(Regex("[^a-z0-9' ]"), " ").replace("'", "")
            return spaced.split(' ').filter { it.isNotEmpty() }
                .joinToString(" ") { w -> w.toIntOrNull()?.takeIf { it in 0..999 }?.let { numberWords(it) } ?: w }
        }

        /** A web address as spoken: "github dot com" -> "github.com", "you tube dot com slash music" -> "youtube.com/music". */
        fun spokenAddress(text: String): String {
            var t = " " + text.trim().lowercase() + " "
            t = t.replace(" dot ", ".").replace(" slash ", "/").replace(" colon ", ":")
            t = t.trim()
            return if (t.contains('.') && !t.contains("  ")) t.replace(" ", "") else t
        }

        /** Removes a leading wake word ("hey jarvis, ..."). Returns null when [text] doesn't start with one. */
        fun stripWake(text: String): String? {
            val n = normalize(text)
            for (w in WAKE_WORDS.sortedByDescending { it.length }) {
                if (n == w) return ""
                if (n.startsWith("$w ")) return restAfterWords(text.trim(), w.split(' ').size)
            }
            return null
        }

        private val FILLER_PREFIXES = listOf("can you", "could you", "would you", "will you", "please", "i want you to", "go ahead and", "now")
        private val FILLER_WORDS = setOf("the", "a", "an", "please", "my", "for", "me", "now", "um", "uh", "just")

        /** Phrase without politeness and small words, for typed text ("could you please open the youtube"). */
        fun looseKey(normalized: String): String {
            var s = normalized
            var changed = true
            while (changed) {
                changed = false
                for (p in FILLER_PREFIXES) if (s.startsWith("$p ")) { s = s.removePrefix("$p "); changed = true }
            }
            return s.split(' ').filter { it.isNotEmpty() && it !in FILLER_WORDS }.joinToString(" ")
        }

        /** The original text after its first [count] words (punctuation between them skipped). */
        internal fun restAfterWords(text: String, count: Int): String {
            var i = 0
            var seen = 0
            fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\''
            while (i < text.length && seen < count) {
                while (i < text.length && !isWordChar(text[i])) i++
                if (i >= text.length) break
                while (i < text.length && isWordChar(text[i])) i++
                seen++
            }
            return text.substring(i).trimStart { !it.isLetterOrDigit() && it != '\'' && it != '"' }.trim()
        }

        private val ONES = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
        private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

        /** 0..999 as the speech model writes it: 60 -> "sixty", 105 -> "one hundred five". */
        fun numberWords(n: Int): String {
            require(n in 0..999)
            if (n < 20) return ONES[n]
            if (n < 100) return TENS[n / 10] + if (n % 10 != 0) " " + ONES[n % 10] else ""
            return ONES[n / 100] + " hundred" + if (n % 100 != 0) " " + numberWords(n % 100) else ""
        }

        private fun <T> editDistance(a: List<T>, b: List<T>): Int {
            val d = IntArray(b.size + 1) { it }
            for (i in 1..a.size) {
                var prev = d[0]
                d[0] = i
                for (j in 1..b.size) {
                    val tmp = d[j]
                    d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                    prev = tmp
                }
            }
            return d[b.size]
        }

        /** Screen sizes you can say: 10 to 110 inches in steps of five (DeskVR's range is 6-110 in). */
        val SIZES = (10..110 step 5).toList()
        /** Timer lengths you can say, minutes. */
        val TIMER_MINUTES = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30, 45, 60, 90)
    }

    /** Collects phrases. Later definitions never replace earlier ones. */
    private class Builder {
        val map = LinkedHashMap<String, Entry>()

        fun put(phrase: String, c: JarvisCommand) { map.putIfAbsent(normalize(phrase), Entry.Command(c)) }
        fun slot(phrase: String, s: TextSlot) { map.putIfAbsent(normalize(phrase), Entry.Slot(s)) }
        fun all(phrases: List<String>, c: JarvisCommand) = phrases.forEach { put(it, c) }

        /** Ways to say "the screen I'm looking at". */
        val focused = listOf("it", "this", "that", "this screen", "that screen", "the screen", "this window")

        /** (words, target) for every way to name a screen. */
        val targets: List<Pair<String, JarvisTarget>> =
            focused.map { it to JarvisTarget.Focused } +
                JarvisApp.entries.flatMap { a -> a.spoken.filter { !it.startsWith("the internet") && it != "google" }.map { it to JarvisTarget.App(a) } } +
                listOf("jarvis" to JarvisTarget.Jarvis, "your screen" to JarvisTarget.Jarvis, "yourself" to JarvisTarget.Jarvis,
                    "the pc screen" to JarvisTarget.PcScreen, "my pc" to JarvisTarget.PcScreen,
                    "my phone" to JarvisTarget.Phone, "the phone" to JarvisTarget.Phone, "my phone screen" to JarvisTarget.Phone,
                    "the phone screen" to JarvisTarget.Phone)

        fun targeted(templates: List<String>, make: (JarvisTarget) -> JarvisCommand, bare: List<String> = emptyList()) {
            for (t in templates) for ((w, target) in targets) put(t.replace("{t}", w), make(target))
            all(bare, make(JarvisTarget.Focused))
        }

        fun define(scenes: List<String>) {
            // ------------------------------------------------------------------ open apps and sites
            val openVerbs = listOf("open", "open up", "pull up", "launch", "start", "show me", "bring up", "go to", "put on", "get me", "load", "switch to", "show")
            for (a in JarvisApp.entries) for (s in a.spoken) {
                for (v in openVerbs) put("$v $s", JarvisCommand.OpenApp(a))
                put(s, JarvisCommand.OpenApp(a))
            }
            all(listOf("open a pc screen", "open pc screen", "open my pc", "show my pc", "pull up my pc", "show my computer",
                "open my computer", "pull up my computer", "add a screen", "new screen", "add a pc screen", "open a screen"), JarvisCommand.OpenPcScreen)
            all(listOf("open all monitors", "open all my monitors", "show all my monitors", "all monitors", "open every monitor",
                "show all monitors", "add all monitors"), JarvisCommand.OpenAllMonitors)
            all(listOf("open jarvis", "show jarvis", "show yourself", "open your screen", "show your screen", "where are you"), JarvisCommand.OpenJarvis)
            all(listOf("home", "go home", "open home", "show home", "show me home", "open the home screen", "show the home screen", "home screen",
                "open my home screen", "show my home screen", "go to home", "go to the home screen"), JarvisCommand.Home(true))
            all(listOf("close home", "hide home", "close the home screen", "hide the home screen", "leave home"), JarvisCommand.Home(false))
            // The menu's Phone button by voice. Before "open <anything>", so "open my phone" isn't a search for "my phone".
            all(listOf("my phone", "my phone screen", "the phone screen", "phone screen").flatMap { n ->
                listOf("open $n", "open up $n", "show $n", "show me $n", "pull up $n", "bring up $n", "mirror $n", "put $n up")
            } + listOf("mirror my phone", "mirror the phone", "open phone", "show phone", "open the phone", "show the phone"),
                JarvisCommand.OpenPhoneScreen)
            for (p in listOf("search youtube for", "search on youtube for", "search youtube", "search on youtube", "find on youtube", "look up on youtube"))
                slot(p, TextSlot.SEARCH_YOUTUBE)
            for (p in listOf("search for", "search", "look up", "google", "search the web for", "search google for")) slot(p, TextSlot.SEARCH)
            for (p in listOf("go to", "open website", "go to website", "open a website", "open the website")) slot(p, TextSlot.GO_TO)
            // Anything else by name: "open up google slides", "launch steam" (OpenTargets decides where).
            for (p in OPEN_VERBS) slot(p, TextSlot.OPEN)
            for (p in listOf("type", "type this", "start typing", "write")) slot(p, TextSlot.TYPE)
            for (p in listOf("save this scene as", "save scene as", "save this as", "save it as", "call this scene", "name this scene",
                "save a new scene", "make a new scene", "new scene")) slot(p, TextSlot.SAVE_SCENE_AS)

            // ------------------------------------------------------------------ one screen
            targeted(listOf("make {t} bigger", "make {t} larger", "{t} bigger", "enlarge {t}", "grow {t}", "make {t} a little bigger"),
                { JarvisCommand.Bigger(it) }, listOf("bigger", "larger", "make bigger"))
            targeted(listOf("make {t} smaller", "{t} smaller", "shrink {t}", "make {t} a little smaller"),
                { JarvisCommand.Smaller(it) }, listOf("smaller", "make smaller"))
            for (n in SIZES) {
                val w = numberWords(n)
                for (f in listOf("it", "this", "this screen", "that")) {
                    put("make $f $w inches", JarvisCommand.SetSize(n)); put("resize $f to $w inches", JarvisCommand.SetSize(n))
                    put("make $f $w inch", JarvisCommand.SetSize(n))
                }
                put("$w inches", JarvisCommand.SetSize(n)); put("$w inch screen", JarvisCommand.SetSize(n))
            }
            for (d in Direction.entries) {
                val w = d.name.lowercase()
                targeted(listOf("move {t} $w", "move {t} to the $w", "put {t} on the $w", "put {t} on my $w", "push {t} $w", "{t} $w"),
                    { JarvisCommand.Move(d, it) }, listOf("move $w", "move to the $w", "go $w"))
            }
            targeted(listOf("bring {t} closer", "move {t} closer", "{t} closer", "pull {t} closer", "bring {t} nearer"),
                { JarvisCommand.Nearer(it) }, listOf("closer", "come closer", "nearer"))
            targeted(listOf("push {t} back", "move {t} back", "move {t} further away", "move {t} away", "push {t} away", "{t} further"),
                { JarvisCommand.Further(it) }, listOf("further", "farther", "further away", "push back"))
            targeted(listOf("bring {t} here", "bring {t} in front of me", "put {t} in front of me", "bring {t} to me", "center {t}", "bring back {t}"),
                { JarvisCommand.BringHere(it) }, listOf("bring it here", "come here"))
            targeted(listOf("maximize {t}", "make {t} full size", "make {t} huge", "{t} full size"), { JarvisCommand.Maximize(it) }, listOf("maximize"))
            targeted(listOf("minimize {t}", "hide {t}"), { JarvisCommand.Minimize(it) }, listOf("minimize"))
            targeted(listOf("close {t}", "get rid of {t}", "remove {t}", "shut {t}"), { JarvisCommand.Close(it) }, listOf("close"))
            targeted(listOf("find {t}", "where is {t}", "focus {t}", "select {t}", "look at {t}"), { JarvisCommand.Focus(it) })
            targeted(listOf("curve {t}", "flatten {t}", "make {t} curved", "make {t} flat"), { JarvisCommand.Curve(it) })
            targeted(listOf("pin {t}", "pin {t} here", "pin {t} to the room", "pin {t} to the wall", "stick {t} here"),
                { JarvisCommand.Pin(true, it) }, listOf("pin", "pin here"))
            targeted(listOf("release {t}", "stop pinning {t}", "take {t} off the wall"), { JarvisCommand.Pin(false, it) }, listOf("stop pinning"))
            // Every screen at once (the dock's Pin button).
            all(listOf("pin everything", "pin all screens", "pin all my screens", "pin all the screens", "pin them all",
                "pin everything to the room", "pin everything here", "pin all"), JarvisCommand.PinAll(true))
            all(listOf("release everything", "release all screens", "release all my screens", "release them all",
                "stop pinning everything", "release all"), JarvisCommand.PinAll(false))
            all(listOf("cinema mode", "movie mode", "start cinema mode", "watch in cinema mode", "theater mode", "turn on cinema mode"), JarvisCommand.Cinema(true))
            all(listOf("leave cinema mode", "exit cinema mode", "stop cinema mode", "end cinema mode", "turn off cinema mode"), JarvisCommand.Cinema(false))
            all(listOf("next screen", "switch screens", "other screen", "next window"), JarvisCommand.NextScreen)
            all(listOf("where are my screens", "find my screens", "where is everything", "where did my screens go"), JarvisCommand.WhereIs)

            // ------------------------------------------------------------------ the page you're looking at
            for (d in Direction.entries) {
                val w = d.name.lowercase()
                all(listOf("scroll $w", "scroll it $w", "scroll the page $w", "go $w the page"), JarvisCommand.Scroll(d))
                all(listOf("scroll $w a little", "scroll $w a bit", "scroll a little $w", "scroll a bit $w", "nudge $w"), JarvisCommand.Scroll(d, ScrollAmount.LITTLE))
                all(listOf("scroll $w a lot", "scroll way $w", "scroll $w a page"), JarvisCommand.Scroll(d, ScrollAmount.PAGE))
            }
            // "Run the scroll command" (Dylan's own words): one page down on the screen you're looking at.
            all(listOf("run the scroll command", "scroll command", "do the scroll command", "run scroll", "scroll", "scroll the page",
                "page down", "next page"), JarvisCommand.Scroll(Direction.DOWN, ScrollAmount.PAGE))
            all(listOf("page up", "previous page up"), JarvisCommand.Scroll(Direction.UP, ScrollAmount.PAGE))
            all(listOf("scroll to the top", "go to the top", "top of the page", "back to the top", "scroll all the way up"), JarvisCommand.Scroll(Direction.UP, ScrollAmount.END))
            all(listOf("scroll to the bottom", "go to the bottom", "bottom of the page", "scroll all the way down"), JarvisCommand.Scroll(Direction.DOWN, ScrollAmount.END))
            all(listOf("keep scrolling", "auto scroll", "start scrolling", "scroll slowly", "start auto scroll", "read it to me slowly"), JarvisCommand.AutoScroll(true))
            all(listOf("stop scrolling", "stop auto scroll", "stop the scroll"), JarvisCommand.AutoScroll(false))
            all(listOf("click", "click it", "click that", "click this", "tap", "tap that", "tap it", "press it", "press that", "select that", "select it"), JarvisCommand.Click)
            all(listOf("go back", "back", "previous page", "back a page", "go back a page"), JarvisCommand.Back)
            all(listOf("go forward", "forward", "forward a page"), JarvisCommand.Forward)
            all(listOf("reload", "refresh", "reload the page", "refresh the page", "reload it", "refresh it"), JarvisCommand.Reload)
            all(listOf("play", "pause", "play the video", "pause the video", "resume", "resume the video", "stop the video", "play pause",
                "pause it", "play it"), JarvisCommand.PlayPause)
            all(listOf("full screen", "make the video full screen", "go full screen", "make it full screen", "exit full screen"), JarvisCommand.FullScreen)
            // Dictation: Wispr Flow on the PC when it can type there, else Jarvis types one sentence itself.
            all(listOf("dictate", "start dictating", "start dictation", "dictation", "dictation mode", "take dictation", "let me dictate",
                "i want to dictate", "whisper flow", "open whisper flow", "start whisper flow", "use whisper flow", "voice typing",
                "start voice typing"), JarvisCommand.Dictate(true))
            all(listOf("stop dictating", "stop dictation", "end dictation", "done dictating", "finished dictating", "stop whisper flow",
                "stop voice typing"), JarvisCommand.Dictate(false))
            all(listOf("press enter", "enter", "submit", "send it", "hit enter"), JarvisCommand.Enter)
            all(listOf("delete that", "delete the last word", "delete a word"), JarvisCommand.DeleteWord)

            // ------------------------------------------------------------------ all screens
            all(listOf("close everything", "close all screens", "close all windows", "close all my screens", "clear everything", "close them all"), JarvisCommand.CloseAll)
            all(listOf("show all screens", "show everything", "bring everything back", "show all windows", "show all"), JarvisCommand.ShowAll)
            all(listOf("gather my screens", "gather screens", "gather", "bring my screens here", "bring everything here", "bring all my screens to me",
                "gather everything", "bring them here"), JarvisCommand.Gather)
            val layouts = mapOf(
                SnapLayout.ROW_OF_3 to listOf("row of three", "in a row", "a row", "side by side"),
                SnapLayout.GRID_2X2 to listOf("two by two", "grid", "a grid", "two by two grid"),
                SnapLayout.CENTER_PLUS_SIDES to listOf("center and sides", "big center", "one big screen in the middle"),
                SnapLayout.DESK_GRID_2X3 to listOf("desk grid", "two by three", "two by three grid"),
                SnapLayout.DESK_ARC to listOf("desk arc", "arc", "an arc", "a curve of screens"),
            )
            for ((l, names) in layouts) for (n in names) {
                for (t in listOf("$n", "$n layout", "arrange them in $n", "put them in $n", "arrange my screens in $n", "use $n layout",
                    "switch to $n layout", "lay them out in $n")) put(t, JarvisCommand.Layout(l))
            }
            all(listOf("recenter", "re center", "center everything", "reset view", "reset my view", "recenter my screens", "recenter everything",
                "fix my view"), JarvisCommand.Recenter)
            all(listOf("tidy up", "clean up", "tidy my screens", "organize my screens", "organize", "tidy", "clean up my screens", "line them up"), JarvisCommand.Tidy)

            // ------------------------------------------------------------------ scenes
            for (name in scenes) {
                val n = normalize(name)
                if (n.isEmpty()) continue
                val forms = linkedSetOf(n, n.removeSuffix(" scene").trim())
                when (n) {
                    "film" -> forms += listOf("movie", "movies", "films")
                    "gaming" -> forms += listOf("game", "games", "game time")
                    "work" -> forms += listOf("working")
                }
                for (f in forms) {
                    if (f.isEmpty()) continue
                    for (t in listOf("$f scene", "switch to $f", "switch to the $f scene", "switch to $f scene", "go to $f mode", "$f mode",
                        "load $f", "load the $f scene", "open the $f scene", "start the $f scene", "change to $f", "$f time", "time for $f",
                        "change to the $f scene", "go to the $f scene", "load $f scene", "$f")) put(t, JarvisCommand.SwitchScene(name))
                    for (t in listOf("save this as $f", "save as $f", "save this as the $f scene", "save it as $f", "save the $f scene",
                        "save this scene as $f", "update the $f scene", "save $f")) put(t, JarvisCommand.SaveScene(name))
                }
            }
            all(listOf("save this scene", "save the scene", "save scene", "save this", "remember this layout", "save my setup", "remember this",
                "save this layout"), JarvisCommand.SaveScene(null))
            all(listOf("next scene", "switch scene", "change scene", "switch scenes", "another scene"), JarvisCommand.NextScene)
            all(listOf("previous scene", "last scene", "go back a scene", "scene before"), JarvisCommand.PreviousScene)
            all(listOf("list scenes", "what scenes do i have", "show my scenes", "show scenes", "which scenes do i have", "my scenes", "scenes"),
                JarvisCommand.ListScenes)

            // ------------------------------------------------------------------ the world around you
            all(listOf("take me back to my room", "back to my room", "back to reality", "go back to my room", "my room",
                "take me home", "switch to my room", "show my real room", "real world"), JarvisCommand.SetEnvironment(Environment.ROOM))
            val places = mapOf(
                Environment.MOUNTAIN to listOf("the mountaintop", "mountaintop", "the mountain", "mountain top", "the mountains", "the mountain top"),
                Environment.SPACE to listOf("space", "outer space", "orbit", "earth orbit"),
                Environment.CINEMA to listOf("the cinema", "a cinema", "the movie theater", "the theater", "the movies", "cinema"),
                Environment.AURORA to listOf("the northern lights", "northern lights", "the aurora", "aurora"),
                Environment.OCEAN to listOf("the ocean", "the deep ocean", "underwater", "under the sea", "deep ocean", "ocean"),
                Environment.NEON to listOf("the neon grid", "neon grid", "neon", "the grid"),
                Environment.BLACK_HOLE to listOf("the black hole", "a black hole", "black hole"),
                Environment.ALIEN to listOf("the alien world", "alien world", "another planet", "an alien world", "the alien planet"),
                Environment.VOLCANO to listOf("the volcano", "a volcano", "volcano"),
                Environment.STORM to listOf("the thunderstorm", "a thunderstorm", "thunderstorm", "the storm", "a storm"),
                Environment.WARP to listOf("warp speed", "hyperspace", "light speed"),
                Environment.CRYSTAL to listOf("the crystal cave", "crystal cave", "the cave"),
                Environment.BLOSSOM to listOf("the cherry blossoms", "cherry blossoms", "the blossoms"),
                Environment.JARVIS to listOf("your place", "your world", "your deck", "the jarvis deck", "jarvis world", "your home"),
            )
            for ((env, names) in places) for (n in names) {
                for (t in listOf("take me to $n", "go to $n", "switch to $n", "$n environment", "show me $n", "change the environment to $n",
                    "teleport me to $n", "i want to go to $n", "put me in $n", "environment $n", n)) put(t, JarvisCommand.SetEnvironment(env))
            }
            all(listOf("show my room", "let me see my room", "peek", "show me the real world", "i need to see", "show me my room", "let me see"),
                JarvisCommand.PeekRoom(true))
            all(listOf("hide my room", "back to the environment", "go back to the environment", "hide the room"), JarvisCommand.PeekRoom(false))
            all(listOf("pass through on", "turn on pass through", "turn pass through on", "camera on", "turn the camera on"), JarvisCommand.Passthrough(true))
            all(listOf("pass through off", "turn off pass through", "turn pass through off", "camera off", "turn the camera off"), JarvisCommand.Passthrough(false))
            all(listOf("open the tabletop", "show the tabletop", "tabletop", "table top", "open tabletop", "tabletop view"), JarvisCommand.Tabletop(true))
            all(listOf("close the tabletop", "hide the tabletop", "close tabletop"), JarvisCommand.Tabletop(false))
            all(listOf("show the keyboard", "open the keyboard", "keyboard", "show keyboard", "open keyboard"), JarvisCommand.Keyboard(true))
            all(listOf("hide the keyboard", "close the keyboard", "hide keyboard", "close keyboard"), JarvisCommand.Keyboard(false))
            all(listOf("show my hands", "show hands", "hands on"), JarvisCommand.Hands(true))
            all(listOf("hide my hands", "hide hands", "hands off"), JarvisCommand.Hands(false))
            all(listOf("low power mode", "battery saver", "turn on low power", "low power on", "save battery"), JarvisCommand.LowPower(true))
            all(listOf("turn off low power", "low power off", "normal power", "full power"), JarvisCommand.LowPower(false))

            // ------------------------------------------------------------------ recording and the laptop view
            all(listOf("start recording", "record", "record this", "record what i see", "start a recording", "start the recording",
                "begin recording", "film this"), JarvisCommand.Record(true))
            all(listOf("stop recording", "stop the recording", "end recording", "end the recording", "finish recording", "cut"), JarvisCommand.Record(false))
            all(listOf("third person camera", "place the camera", "put the camera here", "add the camera", "open the camera", "third person view"),
                JarvisCommand.ThirdPersonCamera(true))
            all(listOf("remove the camera", "get rid of the camera", "close the camera", "take the camera away"), JarvisCommand.ThirdPersonCamera(false))
            all(listOf("show vr view", "show the vr view", "show my view on the laptop", "mirror to the laptop", "show vr view on the pc",
                "show what i see on the laptop", "show my view on the pc", "open vr view", "share my view"), JarvisCommand.ShowVrView(true))
            all(listOf("stop showing vr view", "hide vr view", "close vr view", "stop vr view", "stop sharing my view", "stop mirroring"),
                JarvisCommand.ShowVrView(false))

            // ------------------------------------------------------------------ sound and status
            all(listOf("volume up", "louder", "turn it up", "turn the volume up", "turn up the volume", "make it louder"), JarvisCommand.Volume(VolumeChange.UP))
            all(listOf("volume down", "quieter", "turn it down", "turn the volume down", "turn down the volume", "make it quieter", "softer"),
                JarvisCommand.Volume(VolumeChange.DOWN))
            all(listOf("mute", "mute the sound", "mute it", "silence"), JarvisCommand.Volume(VolumeChange.MUTE))
            all(listOf("sound on", "turn the sound on", "turn the sound back on"), JarvisCommand.Volume(VolumeChange.UNMUTE))
            all(listOf("max volume", "full volume", "volume all the way up", "maximum volume"), JarvisCommand.Volume(VolumeChange.MAX))
            all(listOf("what time is it", "tell me the time", "time", "what is the time", "whats the time", "the time"), JarvisCommand.Time)
            all(listOf("battery", "how much battery", "how much battery do i have", "battery level", "whats my battery", "what is my battery",
                "how is my battery"), JarvisCommand.Battery)
            all(listOf("status", "system status", "how are things", "how is everything", "report", "status report", "how is the phone"), JarvisCommand.Status)
            for (m in TIMER_MINUTES) {
                val w = numberWords(m)
                val unit = if (m == 1) "minute" else "minutes"
                for (t in listOf("set a timer for $w $unit", "timer for $w $unit", "timer $w $unit", "$w minute timer", "start a $w minute timer",
                    "remind me in $w $unit")) put(t, JarvisCommand.Timer(m))
            }
            all(listOf("cancel the timer", "stop the timer", "cancel timer", "stop timer"), JarvisCommand.CancelTimer)

            // ------------------------------------------------------------------ Jarvis itself
            all(listOf("help", "what can you do", "what can i say", "show commands", "list commands", "commands", "show me what you can do"), JarvisCommand.Help)
            all(listOf("hello", "hi", "are you there", "you there", "good morning", "good evening", "hey", "whats up"), JarvisCommand.Hello)
            all(listOf("thanks", "thank you", "good job", "nice", "nice work", "cheers", "perfect"), JarvisCommand.Thanks)
            all(listOf("cancel", "never mind", "nevermind", "forget it", "stop", "no"), JarvisCommand.Cancel)
            all(listOf("go to sleep", "stop listening", "sleep", "be quiet", "pause listening"), JarvisCommand.Sleep)
            all(listOf("wake up", "start listening", "im back", "listen"), JarvisCommand.Wake)
            all(listOf("repeat that", "say that again", "what did you say", "repeat"), JarvisCommand.Repeat)
            all(listOf("exit vr", "quit", "exit", "leave vr", "quit vr"), JarvisCommand.ExitVr)
        }
    }
}
