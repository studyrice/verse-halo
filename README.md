# Verse Halo

<img src="src/main/resources/assets/versehalo/icon.png" width="128" alt="Verse Halo icon">

A client-side Fabric mod for Minecraft 26.3 that floats synced lyrics around you.
Current version: 2.8.0.

## Features
- Lyrics that face you, from your own .lrc files or eight online sources, with word highlighting and emphasis on held or stretched-out words
- Romanized Korean, Japanese and Chinese, for lyrics and queued songs, each with its own switch
- English translation under Korean, Japanese and Chinese lines, from Google, Gemini, Claude, OpenAI or DeepL
- Smooth highlighting and motion, round corners, and a song card that slides in on each new song
- Mood colors: blue for sad songs, red for hype, pink for love, gold for happy, guessed from the lyrics
- Chorus words punch, old lines shrink and drift away, and the song card glows with moving bars
- Album colors from the cover art, words that fly in, and sparks on the word being sung
- Play, pause and skip with keys or with buttons on the song card (open chat to click them)
- A small card for the next song, and a list of upcoming songs (both need Spicetify)
- Song card with cover art, title, artist and a time bar, laid out horizontally or vertically
- Song card colors for text, time bar and background, with adjustable or no background box
- Colors (including custom), chroma, glow, outline, shadow, backdrop, wavy and bounce
- Line placement (in the **Position** tab): a set side, scattered spots, or where you are looking
- Follow view, adjustable position, size (lyrics up to 400%) and spacing, and drag to move
- The song card and settings menu stay the same size at any GUI Scale, also with mods that change it in the inventory

## Build
With JDK 25: `./gradlew build` (Windows: `.\gradlew.bat build`).
The build also runs the checks in `src/test`. The jar is in `build/libs`. Skip the `-sources` one if present.

## Install
Install Fabric Loader, then put the jar and Fabric API in your mods folder. Remove older Verse Halo jars.

## Music
- Linux: install `playerctl`.
- Windows 10/11: nothing extra (not yet tested).
- macOS: Spotify or Music; allow the Automation prompt (not yet tested).

No Spotify login, developer app or Premium needed.

## Queue (optional)
The **Music** tab can list the next songs from the Spotify desktop app, with or without Premium.
It needs [Spicetify](https://spicetify.app), a third-party tool that changes the Spotify app, so it can conflict
with Spotify's terms. With Spicetify already set up, run this from the repo folder:

    sh spicetify/install.sh

The script sends song names to the mod over port 47811 on your own computer only.
After a Spotify update you may need to run `spicetify apply` again.

## Use
- `/halo gui` opens settings. The **Menu** tab changes its theme, colors, size, place and layout
- Music keys: **J** previous, **K** play or pause, **N** next. Change them in Minecraft's Controls screen, or use the **Music** tab or `/halo prev`, `/halo play`, `/halo next`
- Song card options are in the **Song card** tab (scroll for more). "Custom" uses the Red, Green and Blue sliders in **Color**
- `/halo toggle` turns lyrics on or off
- `/halo status` shows what is wrong if nothing appears

## Translation keys (optional)
Google works with no key. For Gemini, Claude, OpenAI or DeepL, make an API key with that service, copy it,
open `/halo gui`, choose **Translation**, pick the translator and press **Import**.
Their limits and charges apply. If a key fails, Google is used.
Keys are saved as plain text in the `config` folder, so don't share those files.

## Lyrics sources
In `/halo gui`, **Lyrics** tab. **Auto** tries Spicy Lyrics, BiniLyrics, Unison, LRCLIB, Musixmatch, NetEase,
QQ Music and Kugou, and uses the first that has synced lyrics. Picking one tries it first.
A source that is down or has no synced lyrics for the song is skipped.

- Your own lyrics win over all of them: copy the text of an .lrc file and press **Import** while the song plays,
  or put `Artist - Title.lrc` in `config/versehalo-lyrics`.
- Spicy Lyrics needs a key (invite only, hi@spicylyrics.org). Credits are shown on screen.
- Musixmatch needs your own API key on a plan that includes synced lyrics.
- NetEase, QQ Music and Kugou have no public API, so they can stop working.

## Privacy
Song titles and artists are sent to the lyric services, one after another until one has the song.
That includes NetEase, QQ Music and Kugou, which are in China. CJK lyric lines are sent to the translator you pick, and to Google Translate (a free, unofficial address that
could stop working) if that one fails or none is picked.
Romanizing also uses that Google address, for lyric lines and queued song names; both switches are in the **Translation** tab.
