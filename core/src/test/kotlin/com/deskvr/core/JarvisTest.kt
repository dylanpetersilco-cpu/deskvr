package com.deskvr.core

import com.deskvr.core.env.Environment
import com.deskvr.core.jarvis.Direction
import com.deskvr.core.jarvis.JarvisApp
import com.deskvr.core.jarvis.JarvisCatalog
import com.deskvr.core.jarvis.JarvisCatalog.Parse
import com.deskvr.core.jarvis.JarvisCommand
import com.deskvr.core.jarvis.JarvisSession
import com.deskvr.core.jarvis.JarvisTarget
import com.deskvr.core.jarvis.ScrollAmount
import com.deskvr.core.jarvis.TextSlot
import com.deskvr.core.jarvis.OpenTargets
import com.deskvr.core.jarvis.AppNameMatch
import com.deskvr.core.jarvis.VolumeChange
import com.deskvr.core.screens.SnapLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisTest {
    private val cat = JarvisCatalog()
    private fun cmd(text: String): JarvisCommand? = (cat.parse(text) as? Parse.Command)?.command

    @Test fun dylansOwnExamples() {
        assertEquals(JarvisCommand.OpenApp(JarvisApp.INSTAGRAM), cmd("pull up Instagram"))
        assertEquals(JarvisCommand.Scroll(Direction.DOWN, ScrollAmount.PAGE), cmd("run the scroll command"))
        // How the speech model actually wrote two of them in the test with the real model.
        assertEquals(JarvisCommand.Scroll(Direction.DOWN, ScrollAmount.PAGE), cmd("run scroll command"))
        assertEquals(JarvisCommand.Recenter, cmd("re center"))
    }

    /** Dylan, 21 Dec: Jarvis must do everything listed for it. The hand menu's and dock's buttons each have a sentence. */
    @Test fun everyMenuAndDockButtonHasAVoiceCommand() {
        // Home and its first favourites
        assertEquals(JarvisCommand.Home(true), cmd("go home"))
        assertEquals(JarvisCommand.Home(true), cmd("open home"))
        assertEquals(JarvisCommand.Home(false), cmd("close home"))
        for (app in JarvisApp.entries) assertEquals(app.name, JarvisCommand.OpenApp(app), cmd("open " + app.spoken.first()))
        assertEquals(JarvisCommand.OpenPcScreen, cmd("show my pc"))
        assertEquals(JarvisCommand.OpenJarvis, cmd("show yourself"))
        assertEquals(JarvisCommand.OpenPhoneScreen, cmd("show my phone"))
        assertEquals(JarvisCommand.OpenPhoneScreen, cmd("mirror my phone"))
        assertEquals(JarvisCommand.OpenPhoneScreen, cmd("open up my phone screen"))
        assertEquals(JarvisCommand.Recenter, cmd("recenter"))
        // Dock
        assertEquals(JarvisCommand.ShowAll, cmd("show all"))
        assertEquals(JarvisCommand.Cinema(true), cmd("cinema mode"))
        assertEquals(JarvisCommand.Dictate(true), cmd("dictate"))
        assertEquals(JarvisCommand.Keyboard(true), cmd("show the keyboard"))
        assertEquals(JarvisCommand.Passthrough(false), cmd("passthrough off"))
        assertEquals(JarvisCommand.Record(true), cmd("start recording"))
        assertEquals(JarvisCommand.ThirdPersonCamera(true), cmd("place the camera"))
        assertEquals(JarvisCommand.Tabletop(true), cmd("open the tabletop"))
        assertEquals(JarvisCommand.ListScenes, cmd("what scenes do i have"))
        assertEquals(JarvisCommand.Status, cmd("status"))
        assertEquals(JarvisCommand.PinAll(true), cmd("pin everything"))
        assertEquals(JarvisCommand.PinAll(false), cmd("release everything"))
        // Every place on the Environment panel, Jarvis's own included.
        for (env in Environment.entries) {
            val said = cat.phrases.entries.firstOrNull { (_, e) -> (e as? JarvisCatalog.Entry.Command)?.command == JarvisCommand.SetEnvironment(env) }
            assertNotNull("no sentence takes you to ${env.label}", said)
        }
        // The phone screen by name, like any other screen.
        assertEquals(JarvisCommand.Close(JarvisTarget.Phone), cmd("close my phone"))
        assertEquals(JarvisCommand.Bigger(JarvisTarget.Phone), cmd("make the phone screen bigger"))
        // "open my phone" is the phone screen, not a PC program or a web search for "my phone".
        assertEquals(JarvisCommand.OpenPhoneScreen, cmd("open my phone"))
    }

    @Test fun everyHandControlHasAVoiceCommand() {
        assertEquals(JarvisCommand.Bigger(), cmd("make it bigger"))
        assertEquals(JarvisCommand.Smaller(), cmd("make this screen smaller"))
        assertEquals(JarvisCommand.Move(Direction.LEFT), cmd("move it to the left"))
        assertEquals(JarvisCommand.Nearer(), cmd("bring it closer"))
        assertEquals(JarvisCommand.Click, cmd("click"))
        assertEquals(JarvisCommand.Scroll(Direction.UP), cmd("scroll up"))
        assertEquals(JarvisCommand.Recenter, cmd("recenter"))
        assertEquals(JarvisCommand.Recenter, cmd("re-center"))
        assertEquals(JarvisCommand.Gather, cmd("gather my screens"))
        assertEquals(JarvisCommand.Maximize(), cmd("maximize"))
        assertEquals(JarvisCommand.Minimize(), cmd("minimize it"))
        assertEquals(JarvisCommand.Close(), cmd("close this screen"))
        assertEquals(JarvisCommand.Pin(true), cmd("pin it here"))
        assertEquals(JarvisCommand.Cinema(true), cmd("cinema mode"))
        assertEquals(JarvisCommand.Tabletop(true), cmd("open the tabletop"))
        assertEquals(JarvisCommand.Record(true), cmd("start recording"))
        assertEquals(JarvisCommand.Record(false), cmd("stop recording"))
        assertEquals(JarvisCommand.ShowVrView(true), cmd("show VR view"))
        assertEquals(JarvisCommand.ThirdPersonCamera(true), cmd("third person camera"))
        assertEquals(JarvisCommand.SetEnvironment(Environment.SPACE), cmd("take me to space"))
        assertEquals(JarvisCommand.SetEnvironment(Environment.ROOM), cmd("back to my room"))
        assertEquals(JarvisCommand.PeekRoom(true), cmd("show my room"))
        assertEquals(JarvisCommand.Keyboard(true), cmd("show the keyboard"))
        assertEquals(JarvisCommand.Layout(SnapLayout.GRID_2X2), cmd("two by two"))
    }

    @Test fun thingsVoiceDoesBetterThanHands() {
        assertEquals(JarvisCommand.SetSize(60), cmd("make it sixty inches"))
        assertEquals(JarvisCommand.SetSize(60), cmd("make it 60 inches"))
        assertEquals(JarvisCommand.SetSize(105), cmd("105 inches"))
        assertEquals(JarvisCommand.BringHere(JarvisTarget.App(JarvisApp.YOUTUBE)), cmd("bring YouTube here"))
        assertEquals(JarvisCommand.Close(JarvisTarget.App(JarvisApp.NETFLIX)), cmd("close Netflix"))
        assertEquals(JarvisCommand.Focus(JarvisTarget.App(JarvisApp.YOUTUBE)), cmd("where is youtube"))
        assertEquals(JarvisCommand.Scroll(Direction.UP, ScrollAmount.END), cmd("scroll to the top"))
        assertEquals(JarvisCommand.AutoScroll(true), cmd("keep scrolling"))
        assertEquals(JarvisCommand.Dictate(true), cmd("dictate"))
        assertEquals(JarvisCommand.Dictate(true), cmd("start whisper flow"))
        assertEquals(JarvisCommand.Dictate(false), cmd("stop dictating"))
        assertEquals(JarvisCommand.CloseAll, cmd("close everything"))
        assertEquals(JarvisCommand.Timer(5), cmd("set a timer for five minutes"))
        assertEquals(JarvisCommand.Volume(VolumeChange.UP), cmd("louder"))
        assertEquals(JarvisCommand.Time, cmd("what time is it"))
        assertEquals(JarvisCommand.Close(JarvisTarget.Jarvis), cmd("close yourself"))
    }

    @Test fun scenesByNameIncludingNewNames() {
        assertEquals(JarvisCommand.SwitchScene("Film"), cmd("switch to the film scene"))
        assertEquals(JarvisCommand.SwitchScene("Film"), cmd("movie time"))
        assertEquals(JarvisCommand.SwitchScene("Gaming"), cmd("gaming mode"))
        assertEquals(JarvisCommand.SwitchScene("Work"), cmd("work"))
        assertEquals(JarvisCommand.NextScene, cmd("next scene"))
        assertEquals(JarvisCommand.SaveScene(null), cmd("save this scene"))
        assertEquals(JarvisCommand.SaveScene("Film"), cmd("save this as film"))
        // A name it has never heard: "save this as" needs text.
        assertEquals(JarvisCommand.SaveScene("study"), cmd("save this as study"))
        assertEquals(Parse.NeedsText(TextSlot.SAVE_SCENE_AS), cat.parse("save this as"))
        val named = JarvisCatalog(listOf("Work", "Study Time", "Party"))
        assertEquals(JarvisCommand.SwitchScene("Study Time"), (named.parse("switch to study time") as Parse.Command).command)
        assertEquals(JarvisCommand.SwitchScene("Party"), (named.parse("party scene") as Parse.Command).command)
    }

    @Test fun freeTextCommands() {
        assertEquals(Parse.NeedsText(TextSlot.SEARCH), cat.parse("search for"))
        assertEquals(JarvisCommand.Search("spider man trailer"), cmd("search for spider man trailer"))
        assertEquals(JarvisCommand.Search("lofi beats", onYouTube = true), cmd("search youtube for lofi beats"))
        assertEquals(JarvisCommand.GoTo("github.com"), cmd("go to github.com"))
        assertEquals(JarvisCommand.OpenAnything("github"), cmd("open github"))
        assertEquals(JarvisCommand.Type("Hello there, friend!"), cmd("type Hello there, friend!"))
    }

    @Test fun typedTextIsMatchedLoosely() {
        assertEquals(JarvisCommand.OpenApp(JarvisApp.YOUTUBE), cmd("Could you please open YouTube?"))
        assertEquals(JarvisCommand.OpenApp(JarvisApp.DISNEY), cmd("open Disney+"))
        assertEquals(JarvisCommand.Bigger(), cmd("make the screen bigger please"))
        // One word off in a long phrase still lands.
        assertEquals(JarvisCommand.Scroll(Direction.DOWN, ScrollAmount.PAGE), cmd("run that scroll command"))
        assertTrue(cat.parse("what is the meaning of life") is Parse.Unknown)
        assertTrue(cat.parse("") is Parse.Unknown)
    }

    @Test fun wakeWordIsStripped() {
        assertEquals("open youtube", JarvisCatalog.stripWake("Jarvis, open youtube"))
        assertEquals("open youtube", JarvisCatalog.stripWake("Hey Jarvis open youtube"))
        assertEquals("", JarvisCatalog.stripWake("Jarvis!"))
        assertNull(JarvisCatalog.stripWake("open youtube"))
        assertNull(JarvisCatalog.stripWake("jarvisopen"))
    }

    @Test fun spokenAddresses() {
        assertEquals("github.com", JarvisCatalog.spokenAddress("github dot com"))
        assertEquals("youtube.com/music", JarvisCatalog.spokenAddress("you tube dot com slash music"))
        assertEquals("cute cats", JarvisCatalog.spokenAddress("cute cats"))
    }

    @Test fun numbersAsTheModelWritesThem() {
        assertEquals("sixty", JarvisCatalog.numberWords(60))
        assertEquals("twenty five", JarvisCatalog.numberWords(25))
        assertEquals("one hundred", JarvisCatalog.numberWords(100))
        assertEquals("one hundred ten", JarvisCatalog.numberWords(110))
    }

    @Test fun grammarIsSmallEnoughAndHasNoDuplicates() {
        val g = cat.grammar()
        assertEquals(g.size, g.toSet().size)
        assertTrue("grammar has ${g.size} phrases", g.size in 1000..12000)
        assertTrue("[unk]" in g)
        assertTrue("jarvis pull up instagram" in g)
        // No phrase is only filler that typed text could collapse to by accident.
        assertTrue(cat.phrases.keys.none { it.isBlank() })
    }

    /**
     * Every grammar word must be in the offline speech model's vocabulary, or the model silently drops it
     * and the phrase can never be heard. jarvis-vocab.txt lists the words checked against the model
     * (tools/jarvis_vocab.py regenerates it); a new word fails here until it is checked.
     */
    @Test fun everyWordIsInTheSpeechModel() {
        val vocab = javaClass.getResourceAsStream("/jarvis-vocab.txt")!!.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val words = cat.words() + JarvisCatalog(listOf("Scene 4", "Scene 5", "Scene 6")).words()
        val missing = words - vocab
        assertTrue("words the speech model may not know: $missing", missing.isEmpty())
    }

    // ------------------------------------------------------------------ the conversation

    @Test fun needsTheWakeWord() {
        val s = JarvisSession()
        assertTrue(s.heard("open youtube", 0L).ignored)
        val o = s.heard("jarvis open youtube", 10_000L)
        assertEquals(JarvisCommand.OpenApp(JarvisApp.YOUTUBE), o.command)
    }

    @Test fun nameAloneWakesForAFollowUp() {
        val s = JarvisSession()
        val o = s.heard("jarvis", 0L)
        assertEquals("Yes?", o.say)
        // Low confidence is fine right after being called by name.
        assertEquals(JarvisCommand.OpenApp(JarvisApp.INSTAGRAM), s.heard("pull up instagram", 2000L, confidence = 0.6f).command)
    }

    @Test fun followUpNeedsAConfidentSentenceAndExpires() {
        val s = JarvisSession()
        assertEquals(JarvisCommand.Bigger(), s.heard("jarvis make it bigger", 0L).command)
        assertTrue(s.heard("bigger", 1000L, confidence = 0.5f).ignored)
        assertEquals(JarvisCommand.Bigger(), s.heard("bigger", 2000L, confidence = 0.95f).command)
        assertTrue(s.heard("bigger", 2000L + JarvisSession.FOLLOW_UP_MS + 1, confidence = 0.99f).ignored)
        // Background talk heard as a jumble of command words is never acted on without the name.
        s.heard("jarvis make it bigger", 30_000L)
        assertTrue(s.heard("that where resize to the", 31_000L, confidence = 0.9f).ignored)
    }

    @Test fun guessesAreIgnored() {
        val s = JarvisSession()
        assertTrue(s.heard("jarvis close", 0L, confidence = 0.2f).ignored)
        assertTrue(s.heard("[unk]", 0L).ignored)
        assertTrue(s.heard("", 0L).ignored)
    }

    @Test fun asksForTextThenTakesTheNextSentence() {
        val s = JarvisSession()
        val q = s.heard("jarvis search for", 0L)
        assertEquals("Search for what?", q.say)
        assertEquals(JarvisSession.Listen.FREE_TEXT, q.listen)
        assertEquals(JarvisSession.Listen.FREE_TEXT, s.listenMode(100L))
        val a = s.heard("spider man trailer", 3000L, freeText = true)
        assertEquals(JarvisCommand.Search("spider man trailer"), a.command)
        assertEquals(JarvisSession.Listen.COMMANDS, s.listenMode(3001L))
    }

    @Test fun anUnansweredQuestionTimesOut() {
        val s = JarvisSession()
        s.heard("jarvis type", 0L)
        assertTrue(s.tick(JarvisSession.TEXT_WAIT_MS + 1))
        assertTrue(s.heard("hello world", JarvisSession.TEXT_WAIT_MS + 2, freeText = true).ignored)
    }

    @Test fun cancelAQuestion() {
        val s = JarvisSession()
        s.heard("jarvis go to", 0L)
        val o = s.heard("never mind", 1000L, freeText = true)
        assertNull(o.command)
        assertNotNull(o.say)
    }

    @Test fun sleepAndWake() {
        val s = JarvisSession()
        s.heard("jarvis go to sleep", 0L)
        assertTrue(s.asleep)
        assertTrue(s.heard("jarvis open youtube", 10_000L).ignored)
        assertTrue(s.heard("jarvis", 11_000L).ignored)
        assertEquals("I'm listening.", s.heard("jarvis wake up", 20_000L).say)
        assertEquals(JarvisCommand.OpenApp(JarvisApp.YOUTUBE), s.heard("jarvis open youtube", 30_000L).command)
    }

    @Test fun repeatSaysTheLastReplyAgain() {
        val s = JarvisSession()
        s.said("YouTube is to your left.")
        assertEquals("YouTube is to your left.", s.heard("jarvis repeat that", 0L).say)
    }

    @Test fun unknownWithTheNameGetsAPoliteAnswer() {
        val s = JarvisSession()
        val o = s.heard("jarvis what is the meaning of life", 0L)
        assertNull(o.command)
        assertTrue(o.say!!.contains("help"))
    }

    @Test fun typedCommandsNeedNoWakeWord() {
        val s = JarvisSession()
        assertEquals(JarvisCommand.OpenApp(JarvisApp.INSTAGRAM), s.typed("pull up instagram", 0L).command)
        assertEquals(JarvisCommand.OpenApp(JarvisApp.INSTAGRAM), s.typed("Jarvis, pull up Instagram", 0L).command)
        assertEquals(JarvisCommand.Search("cats"), s.typed("search for cats", 0L).command)
    }
}

class JarvisPcmTest {
    @Test fun downsamplesAcrossChunkBoundaries() {
        val d = com.deskvr.core.jarvis.Pcm.Down3()
        val out = ShortArray(10)
        val a = shortArrayOf(3, 3, 3, 6, 6)
        assertEquals(1, d.process(a, a.size, out))
        assertEquals(3, out[0].toInt())
        val b = shortArrayOf(6, 9, 9, 9)
        assertEquals(2, d.process(b, b.size, out))
        assertEquals(6, out[0].toInt())
        assertEquals(9, out[1].toInt())
    }

    @Test fun bytesLevelsAndVoskJson() {
        val out = ShortArray(2)
        assertEquals(2, com.deskvr.core.jarvis.Pcm.bytesToShorts(byteArrayOf(0x01, 0x00, 0xFF.toByte(), 0xFF.toByte()), 4, out))
        assertEquals(1, out[0].toInt()); assertEquals(-1, out[1].toInt())
        assertEquals(0f, com.deskvr.core.jarvis.Pcm.level(ShortArray(100), 100), 0f)
        val json = """{"result":[{"conf":1.0,"word":"jarvis"},{"conf":0.5,"word":"open"}],"text":"jarvis open"}"""
        assertEquals(0.75f, com.deskvr.core.jarvis.Pcm.averageConfidence(json), 1e-5f)
        assertEquals("jarvis open", com.deskvr.core.jarvis.Pcm.text(json))
        assertEquals("", com.deskvr.core.jarvis.Pcm.text("{\"partial\":\"x\"}"))
        assertEquals(1f, com.deskvr.core.jarvis.Pcm.averageConfidence("{\"text\":\"hi\"}"), 0f)
    }

}

/** "Jarvis, open <anything>" (20 Dec). */
class JarvisOpenAnythingTest {
    private val cat = JarvisCatalog()
    private fun cmd(text: String): JarvisCommand? = (cat.parse(text) as? Parse.Command)?.command

    @Test fun openAnythingByName() {
        // Dylan's own sentence.
        assertEquals(JarvisCommand.OpenAnything("google slides"), cmd("Open up Google Slides"))
        assertEquals(JarvisCommand.OpenAnything("steam"), cmd("launch steam"))
        assertEquals(JarvisCommand.OpenAnything("minecraft"), cmd("pull up the minecraft app"))
        assertEquals(JarvisCommand.OpenAnything("google docs"), cmd("go to google docs"))
        // Hand-menu apps, addresses and fixed commands keep their meaning.
        assertEquals(JarvisCommand.OpenApp(JarvisApp.YOUTUBE), cmd("open up youtube"))
        assertEquals(JarvisCommand.OpenApp(JarvisApp.YOUTUBE), cmd("open the youtube"))
        assertEquals(JarvisCommand.OpenApp(JarvisApp.BROWSER), cmd("open google"))
        assertEquals(JarvisCommand.GoTo("github dot com"), cmd("open github dot com"))
        assertEquals(JarvisCommand.OpenPcScreen, cmd("open the pc screen"))
        assertEquals(JarvisCommand.OpenAllMonitors, cmd("open all monitors"))
        assertEquals(JarvisCommand.OpenJarvis, cmd("open jarvis"))
        assertEquals(JarvisCommand.Scroll(Direction.UP, ScrollAmount.END), cmd("go to the top"))
        // "Jarvis, open" alone asks.
        assertEquals(Parse.NeedsText(TextSlot.OPEN), cat.parse("open up"))
        assertEquals(JarvisCommand.OpenAnything("google slides"), TextSlot.OPEN.complete("Google Slides"))
    }

    @Test fun openTargetsWebAppsAndTopResult() {
        assertEquals("https://docs.google.com/presentation/", OpenTargets.webUrl("google slides"))
        assertEquals("https://docs.google.com/presentation/", OpenTargets.webUrl("the google slides app"))
        assertEquals("Google Slides", OpenTargets.label("google slides"))
        assertEquals("Blender", OpenTargets.label("blender"))
        // Unknown names jump straight to the top result: no results page.
        assertEquals("https://duckduckgo.com/?q=%21ducky+cool+math+games", OpenTargets.webUrl("cool math games"))
        assertTrue(OpenTargets.isAddress("github dot com"))
        assertTrue(OpenTargets.isAddress("example.org/music"))
        assertTrue(!OpenTargets.isAddress("google slides"))
        // Every known site's names are unique to it and have a real https page.
        val seen = HashMap<String, String>()
        for (site in OpenTargets.SITES) {
            assertTrue(site.url, site.url.startsWith("https://"))
            for (n in site.names) assertNull("$n twice", seen.put(JarvisCatalog.normalize(n), site.label))
        }
    }

    @Test fun programAndPhoneAppNamesMatchStrictly() {
        val apps = listOf("Word", "WordPad", "Uninstall Steam", "Steam", "Google Chrome", "Minecraft Launcher", "Sticky Notes",
            "Visual Studio Code", "OBS Studio", "Spotify", "Google Slides")
        fun pick(q: String) = AppNameMatch.best(q, apps).let { if (it < 0) null else apps[it] }
        assertEquals("Word", pick("word"))
        assertEquals("Steam", pick("steam"))
        assertEquals("Google Chrome", pick("chrome"))
        assertEquals("Minecraft Launcher", pick("minecraft"))
        assertEquals("Visual Studio Code", pick("visual studio code"))
        assertEquals("OBS Studio", pick("obs"))
        assertEquals("Google Slides", pick("the google slides app"))
        assertEquals("WordPad", pick("wordpad"))
        assertNull(pick("slides show"))
        assertNull(pick("excel"))
        assertNull(pick("studio code editor"))
        assertNull(AppNameMatch.best("slides", listOf("Word", "Excel")).takeIf { it >= 0 })
    }

    @Test fun openSentencesAreReHeardForTheName() {
        // The command list can't know "slides": it hears "open google" or "open [unk] [unk]".
        assertEquals("jarvis open up google slides", cat.pickOpenHearing("jarvis open up google", "jarvis open up google slides"))
        assertEquals("jarvis open google slides", cat.pickOpenHearing("jarvis open [unk] [unk]", "service open google slides"))
        assertEquals("jarvis launch blender", cat.pickOpenHearing("jarvis launch [unk]", "jarvis launch blender"))
        // What the real speech model heard for a spoken "open up google slides" / "launch blender" (20 Dec test).
        assertEquals("jarvis open up google slides", cat.pickOpenHearing("jarvis open up google lights", "the army's open up google slides"))
        assertEquals("jarvis launch blender", cat.pickOpenHearing("jarvis launch flat", "the army's launch blender"))
        assertEquals("jarvis open steam", cat.pickOpenHearing("jarvis open scene", "the army's open steam"))
        // A name the list knows wins over a free-form slip.
        assertEquals("jarvis open youtube", cat.pickOpenHearing("jarvis open youtube", "the army open you tube"))
        // The free-form model lost the open word: keep what the command list heard.
        assertEquals("jarvis open claude", cat.pickOpenHearing("jarvis open claude", "the army's opened a flawed"))
        // No re-hearing: the unknown words are dropped, so Jarvis asks "Open what?".
        assertEquals("jarvis open", cat.pickOpenHearing("jarvis open [unk] [unk]", null))
        // Not an open sentence: untouched.
        assertEquals("jarvis make it bigger", cat.pickOpenHearing("jarvis make it bigger", "jarvis make it bigger please"))
        // Grammar has the open phrases with unknown words after them.
        val g = cat.grammar()
        assertTrue("jarvis open up [unk] [unk]" in g)
        assertTrue("[unk]" !in cat.words())

        val s = JarvisSession(cat)
        val o = s.heard("jarvis open up google", 1000L, confidence = 0.9f, alt = "jarvis open up google slides")
        assertEquals(JarvisCommand.OpenAnything("google slides"), o.command)
        assertEquals("jarvis open up google slides", o.heard)
        val ask = s.heard("jarvis open [unk]", 20_000L, confidence = 0.6f)
        assertEquals("Open what?", ask.say)
        assertEquals(JarvisCommand.OpenAnything("google slides"), s.heard("google slides", 21_000L, freeText = true).command)
    }
}
