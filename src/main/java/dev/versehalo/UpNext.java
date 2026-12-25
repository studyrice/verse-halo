package dev.versehalo;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * The upcoming songs, sent by the Spicetify script in spicetify/versehalo-queue.js.
 * A tiny WebSocket server that only listens on this computer and only accepts the Spotify app.
 */
final class UpNext {
    private static final int PORT = 47811;
    record Song(String title, String artist, String image, long millis) {}
    static volatile List<Song> songs = List.of();
    static volatile int[] art; // the first song's cover, or null
    private static String artId = "";
    static volatile boolean connected;
    static volatile String problem = "";

    static void start() { Spotify.daemon(UpNext::serve, "versehalo-queue").start(); }

    private static void serve() {
        try (var server = new ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"))) {
            while (true) {
                try (Socket socket = server.accept()) { read(socket); }
                catch (Exception e) {} // dropped or not Spotify: wait for the next one
                connected = false;
                songs = List.of();
                art = null;
                artId = "";
            }
        } catch (IOException e) { problem = "Queue port " + PORT + " is in use"; }
    }

    private static void read(Socket socket) throws Exception {
        socket.setSoTimeout(3000); // for the greeting only
        var in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        String key = null, origin = "";
        for (String header; !(header = line(in)).isEmpty(); ) {
            String[] part = header.split(":", 2);
            if (part.length < 2) continue;
            if (part[0].equalsIgnoreCase("Sec-WebSocket-Key")) key = part[1].strip();
            if (part[0].equalsIgnoreCase("Origin")) origin = part[1].strip();
        }
        // a web page open in a browser must not be able to write here
        if (key == null || !origin.startsWith("https://") || !origin.endsWith(".spotify.com")) return;
        byte[] hash = MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
            + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + Base64.getEncoder().encodeToString(hash) + "\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        socket.setSoTimeout(0); // the script only writes when the queue changes
        connected = true;
        while (true) {
            int type = in.readUnsignedByte(), size = in.readUnsignedByte();
            long length = size & 127;
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if ((size & 128) == 0 || length < 0 || length > 65536) return; // browsers always mask
            byte[] mask = in.readNBytes(4), data = in.readNBytes((int) length);
            if (data.length < length || (type & 15) == 8) return; // cut off, or closing
            if ((type & 15) != 1) continue; // not text
            for (int i = 0; i < data.length; i++) data[i] ^= mask[i % 4];
            songs = new String(data, StandardCharsets.UTF_8).lines().limit(8).map(UpNext::song).toList();
            loadArt(songs.isEmpty() ? "" : songs.get(0).image);
        }
    }

    /** "title, artist, cover, length" separated by tabs. */
    private static Song song(String line) {
        String[] f = Arrays.copyOf(line.split("\t", -1), 4);
        for (int i = 0; i < 4; i++) if (f[i] == null) f[i] = "";
        return new Song(f[0], f[1], f[2], f[3].matches("\\d{1,12}") ? Long.parseLong(f[3]) : 0);
    }

    private static void loadArt(String image) {
        // only an id from Spotify's own image server is accepted, never some other address
        String id = image.substring(image.lastIndexOf(':') + 1);
        if (!image.startsWith("spotify:image:") || !id.matches("[A-Za-z0-9]+")) id = "";
        if (id.equals(artId)) return;
        artId = id;
        art = null;
        if (!id.isEmpty()) art = Spotify.download("https://i.scdn.co/image/" + id);
    }

    private static String line(InputStream in) throws IOException {
        var out = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0 || out.length() > 4000) throw new EOFException();
            if (c != '\r') out.append((char) c);
        }
        return out.toString();
    }
}
