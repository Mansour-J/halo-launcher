package local.halo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Talks to the feed and keeps the last list it sent, with its artwork, on the TV: that saved copy is what Home
 * shows while the feed's computer or Plex is off.
 */
final class Feed {
    enum Link { CONNECTING, LIVE, FEED_DOWN, PLEX_DOWN }

    interface Listener {
        /** deck: the list to show (null when there is none, live or saved); link: where it came from. */
        void onDeck(Deck deck, Link link);
    }

    private static final int CONNECT_MS = 2500, READ_MS = 8000;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String base;
    private final File deckFile, images;
    private boolean busy;

    Feed(Context context) {
        base = context.getString(R.string.feed_url).replaceAll("/+$", "");
        deckFile = new File(context.getFilesDir(), "deck.json");
        images = new File(context.getFilesDir(), "img");
    }

    /** The saved copy, artwork decoded; null when there is none. */
    void loadSaved(Listener listener) {
        io.execute(() -> {
            Deck saved = readSaved();
            main.post(() -> listener.onDeck(saved, Link.CONNECTING));
        });
    }

    void refresh(Listener listener) {
        if (busy) return;
        busy = true;
        io.execute(() -> {
            Deck deck;
            Link link;
            try {
                String json = new String(get("/v1/deck"), StandardCharsets.UTF_8);
                deck = Deck.parse(json);
                Set<String> keep = new HashSet<>();
                for (Deck.Item it : deck.items) {
                    keep.add(fetch(it.poster));
                    keep.add(fetch(it.art));
                }
                deck.savedAt = System.currentTimeMillis();
                write(deckFile, Deck.withSavedAt(json, deck.savedAt).getBytes(StandardCharsets.UTF_8));
                prune(keep);
                decode(deck);
                link = Link.LIVE;
            } catch (PlexDown e) {
                deck = readSaved();
                link = Link.PLEX_DOWN;
            } catch (IOException | JSONException | RuntimeException e) {
                deck = readSaved();
                link = Link.FEED_DOWN;
            }
            Deck result = deck;
            Link state = link;
            main.post(() -> {
                busy = false;
                listener.onDeck(result, state);
            });
        });
    }

    private static final class PlexDown extends IOException {
    }

    private byte[] get(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(READ_MS);
        c.setUseCaches(false);
        try {
            int code = c.getResponseCode();
            if (code == 503) throw new PlexDown();
            if (code != 200) throw new IOException("HTTP " + code + " for " + path);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    /** The artwork's file on the TV, downloaded unless it is already there; its name carries the feed's version. */
    private String fetch(String url) throws IOException {
        if (url.isEmpty()) return "";
        File f = file(url);
        if (!f.exists()) write(f, get(url));
        return f.getName();
    }

    private File file(String url) {
        // /v1/img/16190/poster?v=abc -> 16190-poster-abc.jpg
        String name = url.replace("/v1/img/", "").replace("?v=", "-").replace('/', '-').replaceAll("[^A-Za-z0-9-]", "");
        return new File(images, name + ".jpg");
    }

    private static void write(File f, byte[] data) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(f)) throw new IOException("can't save " + f);
    }

    private void prune(Set<String> keep) {
        File[] files = images.listFiles();
        if (files == null) return;
        for (File f : files) if (!keep.contains(f.getName())) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    private Deck readSaved() {
        try {
            if (!deckFile.exists()) return null;
            Deck d = Deck.parse(new String(Files.readAllBytes(deckFile.toPath()), StandardCharsets.UTF_8));
            decode(d);
            return d;
        } catch (IOException | JSONException | RuntimeException e) {
            return null;
        }
    }

    private void decode(Deck d) {
        for (Deck.Item it : d.items) {
            Bitmap poster = it.poster.isEmpty() ? null : BitmapFactory.decodeFile(file(it.poster).getPath());
            if (poster != null) it.posterBitmap = poster;
            Bitmap art = it.art.isEmpty() ? null : BitmapFactory.decodeFile(file(it.art).getPath());
            if (art == null) art = poster;
            if (art != null) {
                it.wash = Art.wash(art);
                it.accent = Art.accent(it.wash);
                if (art != poster) art.recycle();
            }
        }
    }
}
