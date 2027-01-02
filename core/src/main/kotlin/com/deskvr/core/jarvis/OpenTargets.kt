package com.deskvr.core.jarvis

import java.net.URLEncoder

/**
 * "Jarvis, open <anything>" (Dylan, 19-20 Dec: "Open up Google Slides" should just open Google Slides,
 * not only the apps on the hand menu). Pure logic, tested in JarvisTest.
 *
 * Order (his answers, 20 Dec): a program on the PC (or an app on the phone in DeX mode) wins; else a web
 * app Jarvis knows by name; else the web's top result for the name, opened straight away (no results page).
 */
object OpenTargets {

    /** A website Jarvis knows by name. [androidPackage] is its phone app, for DeX mode. */
    data class Site(val label: String, val url: String, val names: List<String>, val androidPackage: String = "")

    val SITES: List<Site> = listOf(
        Site("Google Slides", "https://docs.google.com/presentation/", listOf("google slides", "slides", "google slide", "my slides", "presentation", "presentations"), "com.google.android.apps.docs.editors.slides"),
        Site("Google Docs", "https://docs.google.com/document/", listOf("google docs", "docs", "google doc", "my docs"), "com.google.android.apps.docs.editors.docs"),
        Site("Google Sheets", "https://docs.google.com/spreadsheets/", listOf("google sheets", "sheets", "google sheet", "spreadsheets", "spreadsheet"), "com.google.android.apps.docs.editors.sheets"),
        Site("Google Forms", "https://docs.google.com/forms/", listOf("google forms", "forms", "google form")),
        Site("Google Drive", "https://drive.google.com/", listOf("google drive", "drive", "my drive"), "com.google.android.apps.docs"),
        Site("Google Calendar", "https://calendar.google.com/", listOf("google calendar", "calendar", "my calendar"), "com.google.android.calendar"),
        Site("Google Classroom", "https://classroom.google.com/", listOf("google classroom", "classroom"), "com.google.android.apps.classroom"),
        Site("Google Keep", "https://keep.google.com/", listOf("google keep", "keep", "notes"), "com.google.android.keep"),
        Site("Google Photos", "https://photos.google.com/", listOf("google photos", "photos", "my photos"), "com.google.android.apps.photos"),
        Site("Google Meet", "https://meet.google.com/", listOf("google meet", "meet"), "com.google.android.apps.tachyon"),
        Site("Google Translate", "https://translate.google.com/", listOf("google translate", "translate"), "com.google.android.apps.translate"),
        Site("Google News", "https://news.google.com/", listOf("google news", "news")),
        Site("Google Earth", "https://earth.google.com/web/", listOf("google earth", "earth")),
        Site("Gemini", "https://gemini.google.com/", listOf("gemini", "google gemini"), "com.google.android.apps.bard"),
        Site("ChatGPT", "https://chatgpt.com/", listOf("chat gpt", "chatgpt", "chat g p t"), "com.openai.chatgpt"),
        Site("Canva", "https://www.canva.com/", listOf("canva", "canvas"), "com.canva.editor"),
        Site("Notion", "https://www.notion.so/", listOf("notion"), "notion.id"),
        Site("Figma", "https://www.figma.com/", listOf("figma")),
        Site("Discord", "https://discord.com/app", listOf("discord"), "com.discord"),
        Site("Slack", "https://app.slack.com/", listOf("slack"), "com.Slack"),
        Site("X", "https://x.com/", listOf("twitter", "x", "x dot com"), "com.twitter.android"),
        Site("Facebook", "https://www.facebook.com/", listOf("facebook"), "com.facebook.katana"),
        Site("TikTok", "https://www.tiktok.com/", listOf("tick tock", "tik tok"), "com.zhiliaoapp.musically"),
        Site("Snapchat", "https://web.snapchat.com/", listOf("snapchat", "snap chat"), "com.snapchat.android"),
        Site("WhatsApp", "https://web.whatsapp.com/", listOf("whatsapp", "whats app"), "com.whatsapp"),
        Site("LinkedIn", "https://www.linkedin.com/", listOf("linkedin", "linked in"), "com.linkedin.android"),
        Site("Pinterest", "https://www.pinterest.com/", listOf("pinterest"), "com.pinterest"),
        Site("GitHub", "https://github.com/", listOf("github", "git hub")),
        Site("Outlook", "https://outlook.live.com/", listOf("outlook", "hotmail"), "com.microsoft.office.outlook"),
        Site("Word", "https://www.office.com/launch/word", listOf("word", "microsoft word"), "com.microsoft.office.word"),
        Site("Excel", "https://www.office.com/launch/excel", listOf("excel", "microsoft excel"), "com.microsoft.office.excel"),
        Site("PowerPoint", "https://www.office.com/launch/powerpoint", listOf("powerpoint", "power point", "microsoft powerpoint"), "com.microsoft.office.powerpoint"),
        Site("Teams", "https://teams.microsoft.com/", listOf("teams", "microsoft teams"), "com.microsoft.teams"),
        Site("Zoom", "https://app.zoom.us/wc", listOf("zoom"), "us.zoom.videomeetings"),
        Site("Quizlet", "https://quizlet.com/", listOf("quizlet"), "com.quizlet.quizletandroid"),
        Site("Khan Academy", "https://www.khanacademy.org/", listOf("khan academy")),
        Site("Desmos", "https://www.desmos.com/calculator", listOf("desmos", "graphing calculator")),
        Site("Duolingo", "https://www.duolingo.com/", listOf("duolingo"), "com.duolingo"),
        Site("Hulu", "https://www.hulu.com/", listOf("hulu"), "com.hulu.plus"),
        Site("Max", "https://play.max.com/", listOf("max", "hbo max", "hbo")),
        Site("Prime Video", "https://www.amazon.com/gp/video/storefront", listOf("prime video", "amazon prime video", "prime")),
        Site("Crunchyroll", "https://www.crunchyroll.com/", listOf("crunchyroll", "crunchy roll"), "com.crunchyroll.crunchyroid"),
        Site("SoundCloud", "https://soundcloud.com/", listOf("soundcloud", "sound cloud"), "com.soundcloud.android"),
        Site("Apple Music", "https://music.apple.com/", listOf("apple music")),
        Site("YouTube Music", "https://music.youtube.com/", listOf("youtube music"), "com.google.android.apps.youtube.music"),
        Site("ESPN", "https://www.espn.com/", listOf("espn", "e s p n")),
        Site("Weather", "https://weather.com/", listOf("weather", "the weather")),
        Site("Chess.com", "https://www.chess.com/play", listOf("chess", "chess dot com")),
        Site("Roblox", "https://www.roblox.com/", listOf("roblox"), "com.roblox.client"),
    )

    private val byName: Map<String, Site> = LinkedHashMap<String, Site>().also { m ->
        for (s in SITES) for (n in s.names) m.putIfAbsent(JarvisCatalog.normalize(n), s)
    }

    /** Words in front of a name that aren't part of it ("open up THE google slides app"). */
    private val LEADING = setOf("up", "the", "my", "a", "an", "me")
    private val TRAILING = setOf("app", "application", "program", "website", "site", "page", "please", "for", "me", "now")

    /** The name as said, without "up / the / my" in front and "app / please" behind; "" when nothing is left. */
    fun cleanName(name: String): String {
        val w = JarvisCatalog.normalize(name).split(' ').filter { it.isNotEmpty() && it != "unk" }.toMutableList()
        while (w.isNotEmpty() && w.first() in LEADING) w.removeAt(0)
        while (w.isNotEmpty() && w.last() in TRAILING) w.removeAt(w.size - 1)
        return w.joinToString(" ")
    }

    /** A hand-menu app with this name ("youtube", "disney plus"), or null. */
    fun app(name: String): JarvisApp? {
        val n = cleanName(name)
        if (n.isEmpty()) return null
        return JarvisApp.entries.firstOrNull { a -> a.spoken.any { JarvisCatalog.normalize(it) == n } && !(a == JarvisApp.BROWSER && n == "google") }
            ?: if (n == "google") JarvisApp.BROWSER else null
    }

    /** A known website for this name ("google slides" -> Google Slides), or null. */
    fun site(name: String): Site? = byName[cleanName(name)]

    /** True when the name is a web address ("github dot com", "example.org"). */
    fun isAddress(name: String): Boolean {
        val a = JarvisCatalog.spokenAddress(name)
        return !a.contains(' ') && Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+(/.*)?$").matches(a)
    }

    /** What to call it on screen and in Jarvis's answer: "google slides" -> "Google Slides". */
    fun label(name: String): String {
        site(name)?.let { return it.label }
        return cleanName(name).split(' ').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    /**
     * The web's top result for [name], opened straight away. Google's own "I'm Feeling Lucky" link
     * (google.com/search?btnI) now stops on a "Redirect notice" page when it isn't clicked on google.com,
     * which is a page to click through, so the jump goes through DuckDuckGo's "!ducky", which redirects to
     * the first result at once. The query names the thing as an app, so "slides" finds the app, not a
     * dictionary.
     */
    fun topResultUrl(name: String): String {
        val q = cleanName(name).ifEmpty { name.trim() }
        return "https://duckduckgo.com/?q=" + URLEncoder.encode("!ducky $q", "UTF-8")
    }

    /** The page to open for [name] when no program or phone app has it: a known site, else the top result. */
    fun webUrl(name: String): String = site(name)?.url ?: topResultUrl(name)
}

/**
 * Finds a program or phone app by the name you said, strictly: every word you said must be (the start
 * of) a word of its name, so "word" finds "Word" but never "WordPad Help", and "slides" finds nothing
 * on a PC without a Slides app. The same rule runs on the PC (pc-server deskvr_headset.find_start_app).
 */
object AppNameMatch {
    private val SKIP = setOf("uninstall", "uninstaller", "readme", "help", "documentation", "release notes", "website", "manual", "license")

    private fun words(s: String): List<String> =
        JarvisCatalog.normalize(s.replace(Regex("([a-z])([A-Z])"), "$1 $2")).split(' ').filter { it.isNotEmpty() }

    /** Index of the best match for [query] among [names], or -1. */
    fun best(query: String, names: List<String>): Int {
        val q = words(OpenTargets.cleanName(query))
        if (q.isEmpty()) return -1
        val joinedQ = q.joinToString("")
        var best = -1
        var bestScore = Int.MAX_VALUE
        for ((i, raw) in names.withIndex()) {
            val n = words(raw)
            if (n.isEmpty()) continue
            val lowerRaw = raw.lowercase()
            if (SKIP.any { s -> lowerRaw.contains(s) && !q.joinToString(" ").contains(s) }) continue
            val exact = n == q || n.joinToString("") == joinedQ
            val allIn = q.all { w -> n.any { it == w || (w.length >= 4 && it.startsWith(w)) } }
            if (!exact && !allIn) continue
            // Lower is better: exact names first, then the fewest extra words, then the shorter name.
            val score = (if (exact) 0 else 1000) + (n.size - q.size).coerceAtLeast(0) * 10 + raw.length.coerceAtMost(9)
            if (score < bestScore) { bestScore = score; best = i }
        }
        return best
    }
}
