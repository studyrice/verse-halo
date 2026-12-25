// Verse Halo: sends Spotify's upcoming songs to the mod. Nothing leaves this computer.
(function verseHaloQueue() {
    if (!window.Spicetify || !Spicetify.Player) return setTimeout(verseHaloQueue, 500)
    let socket, sent
    const name = track => {
        const m = (track.contextTrack || track).metadata || {}
        if (!m.title || m.hidden === 'true') return null
        return (m.artist_name ? m.title + ' - ' + m.artist_name : m.title).replace(/\n/g, ' ')
    }
    setInterval(() => {
        if (!socket || socket.readyState === WebSocket.CLOSED) { // Minecraft may not be open yet
            socket = new WebSocket('ws://127.0.0.1:47811')
            sent = null
        }
        if (socket.readyState !== WebSocket.OPEN) return
        const tracks = (Spicetify.Queue && Spicetify.Queue.nextTracks) || []
        const next = tracks.map(name).filter(Boolean).slice(0, 8).join('\n')
        if (next !== sent) socket.send(sent = next)
    }, 2000)
})()
