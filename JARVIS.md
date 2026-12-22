# Jarvis and scenes

Jarvis is DeskVR's voice assistant. Its listening runs **entirely on the phone**: no internet, no account,
nothing recorded. The one exception is its voice: with a Gemini API key saved (see "Jarvis's voice"), the
text of each reply is sent to Google to be spoken in a Gemini voice. It has its own screen in VR (dock > **Jarvis**, or the hand menu),
and it controls everything the hands, dock and menu can.

## Talking to Jarvis

Say **"Jarvis"** and then the command, in one breath: *"Jarvis, pull up Instagram."*
After Jarvis answers you have about 6 seconds for a follow-up without the name (*"bigger"*, *"move it left"*).
"Jarvis" alone gets *"Yes?"*, then say the command. Jarvis answers out loud (Settings > Jarvis and scenes
> "Jarvis answers out loud" turns the voice off; answers still show on its screen or as a notice).

Commands that need words of your own (search, type, save a scene under a new name) ask for them:
*"Jarvis, search for"* ... *"What should I search for?"* ... *"spider man trailer"*.

"It" means the screen you're looking at. You can also name a screen by its app: *"make YouTube bigger"*,
*"close Netflix"*, *"make my phone bigger"*, *"bring my screen here"* (Jarvis's own).

| What | Say (examples) |
|---|---|
| Open | pull up / open / launch / show me + Instagram, YouTube, Claude, Netflix, Disney plus, Spotify, Twitch, Reddit, Gmail, Wikipedia, Amazon, Maps, the browser · show my PC · open all monitors · show yourself · show my phone (the menu's Phone screen; the Apps list in phone-only mode) |
| Search | search for ... · search YouTube for ... · go to github dot com |
| One screen | bigger · smaller · make it sixty inches · move it left / right / up / down · closer · further · bring it here · maximize · minimize · close · pin it to the wall · release it · cinema mode · (screens are always flat, so "curve it" just says so) |
| Pages | run the scroll command · scroll down / up / left / right · scroll down a little · page down · scroll to the top / bottom · keep scrolling · stop · click · go back · go forward · reload · pause / play · full screen · type ... · press enter · delete word |
| All screens | close everything · show all · gather · row of three · two by two · tidy up · recenter · next screen · where are my screens · pin everything · release everything |
| Scenes | switch to Work / Film / Gaming (or any name you saved) · next scene · previous scene · save this scene · save this as Study · what scenes do I have |
| World | take me to space / the mountaintop / the cinema / the volcano ... · take me to your place (Jarvis's own deck) · back to my room · show my room · hide my room · passthrough on / off · open the tabletop · show the keyboard · hide my hands · low power mode |
| Dictation | dictate · start whisper flow · stop dictating (see "Dictation" below) |
| Recording | start recording · stop recording · place the camera · remove the camera · show VR view (on the PC) · close VR view |
| Other | volume up / down · mute · sound on · what time is it · battery · status · set a timer for five minutes · cancel the timer · help · repeat that · go to sleep / wake up · exit VR |

"Go to sleep" stops Jarvis reacting until you say "Jarvis, wake up".

## Opening anything

"Jarvis, open up Google Slides", "Jarvis, launch Steam", "Jarvis, pull up Canva": any name works, not only the
hand-menu apps.
- PC mode: a program in the PC's Start menu with that name starts on the headset screen you're using (needs
  "Allow mouse and keyboard control" ticked on the PC). Otherwise the website opens in the PC's own browser,
  where you're signed in.
- DeX mode: the phone's app with that name, otherwise the website on the phone desktop.
- The website is one Jarvis knows (Google Slides, Docs, Sheets, Drive, Classroom, Canva, Discord, Notion...) or
  the web's top result for the name, opened straight away.
- "Jarvis, open" on its own: Jarvis asks "Open what?" and listens for any name.

## Jarvis's voice

- With no key, Jarvis talks with the phone's own text-to-speech (offline).
- **Gemini voice**: Settings > Jarvis and scenes > paste your Gemini API key (from Google AI Studio) > **Save
  key**, and pick a voice (default Charon). Jarvis's replies are then voiced by Gemini (`gemini-3.8-flash-tts`),
  about 2-3 s per new sentence; lines it has said recently replay at once. No network, a refused key, or no
  answer within 5 s: the phone's voice says it instead. The key is stored privately on the phone, never in the
  debug report or logs.

## Jarvis's place

Dock > **Environment** > **Jarvis** (or "Jarvis, take me to your place"): a holographic deck with a glowing
core ahead that pulses with your voice while Jarvis listens and with Jarvis's own while it answers. Jarvis's
screen opens there. Jarvis still works in every other place and in your room.

## Dictation (Wispr Flow)

Dock > **Dictate (Wispr Flow)**, or *"Jarvis, dictate"*, types what you say into the screen you're looking at:

- **On a PC screen**: DeskVR brings that window forward and presses Wispr Flow's hands-free shortcut on the
  PC (Windows default `ctrl+win+space`; change it in Settings > Jarvis and scenes if you set your own).
  Wispr Flow listens through the **PC's microphone** and types into that window. Press **Dictate** again to
  finish (that presses the shortcut again). Saying "Jarvis, stop dictating" also works, but Wispr Flow may
  type those words too, so the button is cleaner. Needs Wispr Flow running on the PC and "Allow mouse and
  keyboard control" ticked in the DeskVR PC app.
- **Anywhere else** (web screens, phone apps, DeX mode, no PC, or the Wispr switch off): Jarvis types the
  next sentence you say, using its own offline speech.

Wispr Flow has no add-on interface, so pressing its shortcut is the supported way to drive it. Nothing
else about Wispr Flow is changed, and no account or payment is involved on DeskVR's side.

## How it hears you

- Speech recognition: [Vosk](https://github.com/alphacep/vosk-api) (Apache-2.0) with its small US English
  model (vosk-model-small-en-us-0.15, Apache-2.0, about 40 MB in the app). It listens for the ~4,300 command
  sentences only (a grammar), which makes it far more accurate than free dictation and ignores other talk;
  for search or typing it switches to free dictation for one sentence.
- The microphone: Jarvis's own while VR is open, released the moment VR pauses. While "Record what you see"
  records with sound, Jarvis listens through the recording's microphone instead (one microphone, two users).
  Android dictation (the keyboard's mic button) pauses Jarvis.
- Turn Jarvis off entirely in Settings > Jarvis and scenes.

## Scenes

A scene is your whole world saved: every screen (where, how big, what it shows), and the place
(your room, space, the cinema, ...). Six slots; the first three are named Work, Film and Gaming.

- Save: dock > **Layouts and scenes** > **Save here** under a slot, or *"Jarvis, save this as Study"*.
- Switch: pinch a scene in that panel, swipe an **open palm** sideways (right = next, left = previous;
  Settings > "Swipe an open palm sideways to change scene" turns it off), or *"Jarvis, switch to Film"*.
- Screens that show the same thing in both scenes glide to their new place and size (0.65 s); the others
  close or open, and the scene's place fades in.
- Older saved workspaces still open (as scenes without a place).

## Plugin door (for your own assistant or scripts)

Any program on the PC can hand Jarvis a line, exactly as if you'd said it after "Jarvis":

```
GET https://127.0.0.1:<port>/jarvis?text=open%20youtube&token=<token>
```

`<port>` and `<token>` are the PC app's (the token is in the PC window, "Manual token"). Answer:
`{"queued": true, "seq": N}`; the headset runs it within a second (it already polls the PC for shortcuts,
also over the USB cable). Text is one line, up to 300 characters. This is how an existing assistant can
drive DeskVR: it decides what to do, and sends Jarvis the sentence.

Code: `core/.../jarvis/` (commands, catalogue, conversation; unit-tested), `app/.../jarvis/` (microphone,
voice, screen), `VrScene.runJarvis` (what each command does), `pc-server/server.py` `/jarvis`.
