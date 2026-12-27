package tv.iptv.player;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The library as a Stremio addon: catalogues, details and stream links in the JSON of Stremio's addon protocol.
 * It answers from the same database as the app, so hidden categories, languages and adult settings apply here too.
 * {@link AddonServer} puts it on HTTP.
 */
final class Addon {
    static final int PAGE = 100;
    private static final String LIVE_ID = "iptv:live:", MOVIE_ID = "iptv:movie:", SERIES_ID = "iptv:series:", EPISODE_ID = "iptv:episode:";
    private static final String[] TYPES = {"tv", "movie", "series"};
    private static final String[] PREFIX = {LIVE_ID, MOVIE_ID, SERIES_ID};
    private static final String LIBRARY = "iptv-library", FAVOURITES = "iptv-favourites";
    private static final long STALE = 12 * 3600000L, RETRY = 30 * 60000L;

    private static final AtomicBoolean refreshing = new AtomicBoolean();
    private static volatile long refreshTried;

    private Addon() {}

    /**
     * Answers one request. The parts are the path behind the secret, still percent-encoded and without ".json":
     * resource, type, id and, for catalogues, the extras. Returns null for what does not exist.
     */
    static JSONObject answer(String base, String[] parts) throws Exception {
        if (parts.length == 1 && "manifest".equals(parts[0])) return manifest(base);
        if (parts.length < 3) return null;
        int kind = kind(Uri.decode(parts[1]));
        String id = Uri.decode(parts[2]);
        if (kind < 0) return null;
        switch (parts[0]) {
            case "catalog": return catalog(kind, id, parts.length > 3 ? extras(parts[3]) : new HashMap<>());
            case "meta": return meta(kind, id);
            case "stream": return streams(kind, id);
            default: return null;
        }
    }

    private static int kind(String type) {
        for (int k = 0; k < TYPES.length; k++) if (TYPES[k].equals(type)) return k;
        return -1;
    }

    private static Map<String, String> extras(String raw) {
        HashMap<String, String> out = new HashMap<>();
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) out.put(Uri.decode(pair.substring(0, eq)), Uri.decode(pair.substring(eq + 1)));
        }
        return out;
    }

    // -------------------------------------------------------------- manifest

    private static JSONObject manifest(String base) throws JSONException {
        JSONArray catalogs = new JSONArray();
        if (App.signedIn()) {
            for (int kind = 0; kind < TYPES.length; kind++) {
                if (!App.db.favs(kind).isEmpty()) catalogs.put(catalog(kind, FAVOURITES, "IPTV Favourites", null));
            }
            for (int kind = 0; kind < TYPES.length; kind++) {
                Map<String, String> genres = genres(kind);
                if (!genres.isEmpty()) catalogs.put(catalog(kind, LIBRARY, "IPTV", new JSONArray(genres.keySet())));
            }
        }
        JSONArray types = new JSONArray(java.util.Arrays.asList(TYPES));
        JSONArray prefixes = new JSONArray().put("iptv:");
        return new JSONObject()
                .put("id", "tv.iptv.player.addon")
                .put("version", AddonServer.VERSION)
                .put("name", "IPTV")
                .put("description", "Channels, movies and series of the subscription signed in to in the IPTV app on this device.")
                .put("logo", base + "/logo.png")
                .put("types", types)
                .put("idPrefixes", prefixes)
                .put("resources", new JSONArray()
                        .put("catalog")
                        .put(new JSONObject().put("name", "meta").put("types", types).put("idPrefixes", prefixes))
                        .put(new JSONObject().put("name", "stream").put("types", types).put("idPrefixes", prefixes)))
                .put("catalogs", catalogs);
    }

    private static JSONObject catalog(int kind, String id, String name, JSONArray genres) throws JSONException {
        JSONArray extra = new JSONArray().put(new JSONObject().put("name", "skip"));
        if (genres != null) {
            extra.put(new JSONObject().put("name", "genre").put("options", genres));
            extra.put(new JSONObject().put("name", "search"));
        }
        return new JSONObject().put("type", TYPES[kind]).put("id", id).put("name", name).put("extra", extra);
    }

    /** Label → category id of the visible categories, in the app's own order. Every label is there once. */
    private static Map<String, String> genres(int kind) {
        List<Cat> cats = App.db.cats(kind, false);
        HashMap<String, Integer> seen = new HashMap<>();
        for (Cat c : cats) seen.merge(Groups.clean(kind, c.name), 1, Integer::sum);
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        for (Cat c : cats) {
            String label = Groups.clean(kind, c.name);
            if (seen.get(label) > 1) label += " (" + Groups.label(Groups.of(kind, c.name), kind == App.LIVE) + ")";
            if (out.containsKey(label)) label = c.name;
            if (!label.isEmpty() && !out.containsKey(label)) out.put(label, c.id);
        }
        return out;
    }

    // -------------------------------------------------------------- catalogues

    private static JSONObject catalog(int kind, String id, Map<String, String> extra) throws JSONException {
        JSONArray metas = new JSONArray();
        if (App.signedIn()) {
            refreshIfStale();
            int skip = (int) Math.max(0, Xtream.num(extra.get("skip")));
            for (Item it : page(kind, id, extra, skip)) if (!it.divider()) metas.put(preview(it));
        }
        return new JSONObject().put("metas", metas);
    }

    private static List<Item> page(int kind, String id, Map<String, String> extra, int skip) {
        if (FAVOURITES.equals(id)) return slice(App.db.favs(kind), skip);
        if (!LIBRARY.equals(id)) return new java.util.ArrayList<>();
        String search = extra.get("search"), genre = extra.get("genre");
        if (search != null) return skip > 0 ? new java.util.ArrayList<>() : App.db.search(kind, search, PAGE);
        if (genre == null) return App.db.page(kind, null, PAGE, skip);
        String cat = genres(kind).get(genre);
        return cat == null ? new java.util.ArrayList<>() : App.db.page(kind, cat, PAGE, skip);
    }

    private static List<Item> slice(List<Item> all, int skip) {
        return all.subList(Math.min(skip, all.size()), Math.min(skip + PAGE, all.size()));
    }

    private static JSONObject preview(Item it) throws JSONException {
        JSONObject o = new JSONObject()
                .put("id", PREFIX[it.kind] + it.id)
                .put("type", TYPES[it.kind])
                .put("name", it.kind == App.LIVE ? it.name : Names.title(it.name))
                .put("posterShape", it.kind == App.LIVE ? "square" : "poster");
        if (web(it.icon)) o.put("poster", it.icon);
        if (it.kind != App.LIVE && it.rating > 0 && it.rating <= 10) o.put("imdbRating", rating(it.rating));
        return o;
    }

    private static boolean web(String url) { return url != null && url.matches("(?i)^https?://.+"); }

    private static String rating(float r) { return String.format(Locale.ROOT, "%.1f", r); }

    /** The app refreshes its library when it is opened. Somebody who only uses the addon never opens it. */
    private static void refreshIfStale() {
        long now = System.currentTimeMillis();
        if (now - App.prefs.getLong("synced", 0) < STALE || now - refreshTried < RETRY || !refreshing.compareAndSet(false, true)) return;
        refreshTried = now;
        final int g = Xtream.epoch;
        App.net(() -> {
            try {
                Xtream.refreshAccount();
                Xtream.sync(g, (stage, n) -> { });
                App.db.applyGroups();
                Epg.clear();
                App.main(App::notifyDataChanged);
            } catch (Exception e) {
                Log.w(Xtream.TAG, "addon refresh failed: " + e.getClass().getSimpleName());
            } finally {
                refreshing.set(false);
            }
        });
    }

    // -------------------------------------------------------------- details

    private static Item item(int kind, String id) {
        if (!App.signedIn() || !id.startsWith(PREFIX[kind])) return null;
        return App.db.item(kind, Xtream.num(id.substring(PREFIX[kind].length())));
    }

    private static JSONObject meta(int kind, String id) throws Exception {
        Item it = item(kind, id);
        if (it == null) return null;
        JSONObject o = preview(it);
        if (kind == App.LIVE) {
            if (web(it.icon)) o.put("logo", it.icon);
            String guide = guide(Epg.load(it.id));
            if (!guide.isEmpty()) o.put("description", guide);
            o.put("behaviorHints", new JSONObject().put("defaultVideoId", id));
            return new JSONObject().put("meta", o);
        }
        Details d = Xtream.details(it);
        if (web(d.poster)) o.put("poster", d.poster);
        if (web(d.backdrop)) o.put("background", d.backdrop);
        text(o, "description", d.plot);
        text(o, "releaseInfo", d.year);
        list(o, "genres", d.genre);
        list(o, "cast", d.cast);
        list(o, "director", d.director);
        if (d.rating > 0 && d.rating <= 10) o.put("imdbRating", rating(d.rating));
        if (kind == App.VOD) {
            if (d.durMs > 0) o.put("runtime", App.duration(d.durMs));
            o.put("behaviorHints", new JSONObject().put("defaultVideoId", id));
        } else {
            JSONArray videos = new JSONArray();
            for (Episode e : d.episodes) {
                JSONObject v = new JSONObject()
                        .put("id", EPISODE_ID + it.id + ":" + e.id + ":" + (e.ext == null || e.ext.isEmpty() ? "mp4" : e.ext))
                        .put("title", e.title).put("season", e.season).put("episode", e.num);
                text(v, "overview", e.plot);
                if (web(e.image)) v.put("thumbnail", e.image);
                videos.put(v);
            }
            o.put("videos", videos);
        }
        return new JSONObject().put("meta", o);
    }

    private static void text(JSONObject o, String key, String value) throws JSONException {
        if (value != null && !value.isEmpty()) o.put(key, value);
    }

    private static void list(JSONObject o, String key, String commas) throws JSONException {
        JSONArray a = new JSONArray();
        if (commas != null) for (String s : commas.split("[,/]")) if (!s.trim().isEmpty() && a.length() < 12) a.put(s.trim());
        if (a.length() > 0) o.put(key, a);
    }

    private static String guide(Epg.Show[] shows) {
        Epg.Show now = Epg.now(shows), next = Epg.next(shows);
        // As the television shows the time.
        SimpleDateFormat clock = new SimpleDateFormat(android.text.format.DateFormat.is24HourFormat(App.ctx) ? "HH:mm" : "h:mm a", Locale.ENGLISH);
        StringBuilder sb = new StringBuilder();
        if (now != null) {
            sb.append("Now, until ").append(clock.format(new Date(now.end))).append(": ").append(now.title);
            if (!now.desc.isEmpty()) sb.append("\n").append(now.desc);
        }
        if (next != null) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("Next, at ").append(clock.format(new Date(next.start))).append(": ").append(next.title);
        }
        return sb.toString();
    }

    // -------------------------------------------------------------- streams

    private static JSONObject streams(int kind, String id) throws JSONException {
        JSONArray out = new JSONArray();
        if (App.signedIn() && id.startsWith(EPISODE_ID)) {
            String[] p = id.substring(EPISODE_ID.length()).split(":");
            if (p.length == 3 && Xtream.num(p[1]) > 0 && p[2].matches("[A-Za-z0-9]{1,8}")) {
                out.put(stream(p[2].toUpperCase(Locale.ROOT), Xtream.episodeUrl(Xtream.num(p[1]), p[2]), "iptv-" + p[0]));
            }
            return new JSONObject().put("streams", out);
        }
        Item it = item(kind, id);
        if (it != null && kind == App.LIVE) {
            String first = Xtream.liveFormat();
            for (String fmt : new String[]{first, "ts".equals(first) ? "m3u8" : "ts"}) {
                out.put(stream("ts".equals(fmt) ? "MPEG-TS" : "HLS", Xtream.liveUrl(it.id, fmt), null));
            }
        } else if (it != null && kind == App.VOD) {
            String ext = it.ext == null || it.ext.isEmpty() ? "mp4" : it.ext;
            out.put(stream(ext.toUpperCase(Locale.ROOT), Xtream.vodUrl(it.id, ext), null));
        }
        return new JSONObject().put("streams", out);
    }

    /** Only "description": to stremio-core "title" is the same field, and both together an error. */
    private static JSONObject stream(String format, String url, String binge) throws JSONException {
        JSONObject hints = new JSONObject().put("notWebReady", true)
                .put("proxyHeaders", new JSONObject().put("request", new JSONObject().put("User-Agent", Xtream.UA)));
        if (binge != null) hints.put("bingeGroup", binge);
        return new JSONObject().put("name", "IPTV").put("description", format).put("url", url).put("behaviorHints", hints);
    }
}
