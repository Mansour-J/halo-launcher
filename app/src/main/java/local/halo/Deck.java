package local.halo;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Plex's Continue Watching as the feed sends it, with the artwork once it is on the TV. */
final class Deck {
    static final class Item {
        String id = "", type = "", title = "", episodeTitle = "", rating = "", summary = "", poster = "", art = "", open = "";
        int season, episode, year;
        String[] genres = new String[0];
        long duration, offset;

        Bitmap posterBitmap, wash;
        int accent = Ui.HUD;

        boolean isEpisode() {
            return "episode".equals(type);
        }

        float progress() {
            return duration <= 0 ? 0f : Math.max(.01f, Math.min(1f, offset / (float) duration));
        }

        /** Same title, same place, same artwork: nothing on screen would change. */
        boolean sameAs(Item o) {
            return id.equals(o.id) && offset == o.offset && poster.equals(o.poster) && art.equals(o.art);
        }
    }

    /** The Plex server's name, as Plex calls it. */
    String server = "";
    long generatedAt;
    /** When this copy was saved on the TV (epoch ms); 0 for one that was never saved. */
    long savedAt;
    final List<Item> items = new ArrayList<>();

    static Deck parse(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        Deck d = new Deck();
        JSONObject server = o.optJSONObject("server");
        if (server != null) d.server = server.optString("name", "");
        d.generatedAt = o.optLong("generatedAt");
        d.savedAt = o.optLong("savedAt");
        JSONArray items = o.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject j = items.getJSONObject(i);
            Item it = new Item();
            it.id = j.optString("id");
            it.type = j.optString("type");
            it.title = j.optString("title");
            it.episodeTitle = j.optString("episodeTitle");
            it.rating = j.optString("rating");
            it.summary = j.optString("summary");
            it.poster = j.optString("poster");
            it.art = j.optString("art");
            it.open = j.optString("open");
            it.season = j.optInt("season");
            it.episode = j.optInt("episode");
            it.year = j.optInt("year");
            it.duration = j.optLong("duration");
            it.offset = j.optLong("offset");
            JSONArray g = j.optJSONArray("genres");
            it.genres = new String[g == null ? 0 : g.length()];
            for (int k = 0; k < it.genres.length; k++) it.genres[k] = g.optString(k);
            // A title without a Plex link (the feed's --demo titles) is shown, but Resume explains instead.
            if (!it.id.isEmpty()) d.items.add(it);
        }
        return d;
    }

    /** The feed's JSON with the time it was saved, for the copy kept on the TV. */
    static String withSavedAt(String json, long savedAt) throws JSONException {
        JSONObject o = new JSONObject(json);
        o.put("savedAt", savedAt);
        return o.toString();
    }

    boolean sameAs(Deck o) {
        if (o == null || o.items.size() != items.size()) return false;
        for (int i = 0; i < items.size(); i++) if (!items.get(i).sameAs(o.items.get(i))) return false;
        return true;
    }
}
