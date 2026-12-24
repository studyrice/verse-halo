# Verse Halo (Fabric, Minecraft 26.3 and 26.4.1)

## Get the jar
Easiest: make a new GitHub repo, upload everything in this folder (including the hidden .github folder),
open the Actions tab, and download "mod-26.3" or "mod-26.4.1" from the finished run.
Or with JDK 25 installed: ./gradlew build for 26.3  (jar appears in build/libs; skip the -sources one if present)

## Install
Install Fabric Loader for your version, then put the jar and Fabric API in your mods folder.

## Music
One jar for all three systems. No login or Spotify developer app needed.
- Linux: install playerctl.
- Windows 10/11: nothing extra to install.
- macOS: works with the Spotify and Music apps. Allow the Automation prompt.

Settings: /halo gui. Also: /halo toggle, /halo status.
Spicy Lyrics (optional, needs an invite): put your secret key in config/versehalo-spicy.txt.
