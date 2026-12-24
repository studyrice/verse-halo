# Verse Halo

<img src="src/main/resources/assets/versehalo/icon.png" width="128" alt="Verse Halo icon">

A client-side Fabric mod for Minecraft 26.3 that floats synced lyrics around you.
Current version: 1.21.1.

## Features
- Lyrics that face you, from LRCLIB or Spicy Lyrics, with word highlighting and emphasis on held words
- English translation under Korean, Japanese and Chinese lines
- Song card with cover art, title, artist and a time bar, laid out horizontally or vertically
- Song card colors for text, time bar and background, with adjustable or no background box
- Colors (including custom), chroma, glow, outline, shadow, backdrop, wavy and bounce
- Line placement (in the **Position** tab): a set side, scattered spots, or where you are looking
- Follow view, adjustable position, size and spacing, and drag to move

## Build
With JDK 25: `./gradlew build` (Windows: `.\gradlew.bat build`).
The jar is in `build/libs`. Skip the `-sources` one if present.

## Install
Install Fabric Loader, then put the jar and Fabric API in your mods folder. Remove older Verse Halo jars.

## Music
- Linux: install `playerctl`.
- Windows 10/11: nothing extra (not yet tested).
- macOS: Spotify or Music; allow the Automation prompt (not yet tested).

No Spotify login, developer app or Premium needed.

## Use
- `/halo gui` opens settings
- Song card options are in the **Song card** tab (scroll for more). "Custom" uses the Red, Green and Blue sliders in **Color**
- `/halo toggle` turns lyrics on or off
- `/halo status` shows what is wrong if nothing appears

## Spicy Lyrics (optional)
Keys are invite only (hi@spicylyrics.org). Copy yours, open `/halo gui`, choose **Spicy Lyrics** and press **Import**.
Credits for the lyrics are shown on screen.

## Privacy
Song titles and artists are sent to the lyric services. CJK lyric lines are sent to MyMemory for translation.
To raise its daily limit you can put your email in `config/versehalo-email.txt`, which is sent to MyMemory.
