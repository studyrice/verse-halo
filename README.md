# Verse Halo (Fabric, Minecraft 26.3 and 26.4.1)

## Get the jar
Easiest: make a new GitHub repo, upload everything in this folder (including the hidden .github folder),
open the Actions tab, and download "mod-26.3" or "mod-26.4.1" from the finished run.
Or with JDK 25 installed: ./gradlew build for 26.3  (jar appears in build/libs; skip the -sources one if present)

## Install
Install Fabric Loader for your version, then put the jar and Fabric API in your mods folder.

## Music
Linux only. Install playerctl and play a song in Spotify on the same computer. No login or Premium API app needed.
Settings: /halo gui
Also: /halo toggle, /halo status

Spicy Lyrics (optional, needs an invite from hi@spicylyrics.org): put your secret key in config/versehalo-spicy.txt. Without it, lyrics come from LRCLIB.
