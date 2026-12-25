// macOS: prints one JSON line per second about Spotify or Apple Music.
ObjC.import('Foundation')
function send(o) {
    const text = $(JSON.stringify(o) + '\n').dataUsingEncoding($.NSUTF8StringEncoding)
    $.NSFileHandle.fileHandleWithStandardOutput.writeData(text)
}
function read(name) {
    const app = Application(name)
    if (!app.running()) return null
    const state = app.playerState()
    if (state === 'stopped') return null
    const track = app.currentTrack
    const spotify = name === 'Spotify'
    const out = {
        app: name, title: track.name(), artist: track.artist(), playing: state === 'playing',
        position: Math.round(app.playerPosition() * 1000),
        duration: Math.floor(spotify ? track.duration() / 1000 : track.duration()),
        at: Date.now()
    }
    if (spotify) { out.artUrl = track.artworkUrl(); out.trackId = track.id() }
    return out
}
function run() {
    while (true) {
        try {
            const a = read('Spotify')
            const b = a && a.playing ? null : read('Music')
            send(b && (b.playing || !a) ? b : a || { title: '' })
        } catch (e) { send({ error: String(e) }) }
        delay(1)
    }
}
