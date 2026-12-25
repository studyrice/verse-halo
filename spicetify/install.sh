#!/bin/sh
# Adds the queue script to Spicetify and applies it. Spotify restarts if it is open.
set -e
folder="$(dirname "$(spicetify -c)")/Extensions"
mkdir -p "$folder"
cp "$(dirname "$0")/versehalo-queue.js" "$folder/"
spicetify config extensions versehalo-queue.js
spicetify apply
