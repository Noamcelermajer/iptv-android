package tv.iptv.player;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * The library as a Stremio addon: catalogues, details and stream links in the JSON of Stremio's addon protocol.
 * It answers from the same database as the app, so hidden categories, languages and adult settings apply here too.
 * Films and series of the players' own lists (by their IMDb id) are looked up in the library too, so that what the
 * subscription has of them stands among the other addons' streams. {@link AddonServer} puts it on HTTP.
 */
final class Addon {
    static final int PAGE = 100;
    private static final String LIVE_ID = "iptv:live:", MOVIE_ID = "iptv:movie:", SERIES_ID = "iptv:series:", EPISODE_ID = "iptv:episode:";
    private static final String[] TYPES = {"tv", "movie", "series"};
    private static final String[] PREFIX = {LIVE_ID, MOVIE_ID, SERIES_ID};
    private static final String LIBRARY = "iptv-library", FAVOURITES = "iptv-favourites";
    /** A list of channels for each country: its name in small letters behind this. Its groups are the genres, the first of them is all of it. */
    private static final String LAND = "iptv-live-", ALL = "All";
    private static final long STALE = 12 * 3600000L, RETRY = 30 * 60000L;
    /** Where the players' lists come from: it says which title an IMDb id is. */
    private static final String TITLES = "https://v3-cinemeta.strem.io/meta/";
    private static final Pattern IMDB = Pattern.compile("tt\\d{5,10}");
    /** Of one title: versions in the answer, and how many the provider is asked about, for how long. */
    private static final int VERSIONS = 12, ASKED = 6;
    private static final long PATIENCE = 6000, KEPT = 3600000L;

    private static final AtomicBoolean refreshing = new AtomicBoolean();
    private static volatile long refreshTried;
    /** The visible categories of each kind, and the channels of the lists asked for last: a player asks page by page. */
    private static final Kept<List<Cat>> cats = new Kept<>(TYPES.length);
    private static final Kept<long[]> sorted = new Kept<>(8);

    /** What was read from the library, until its categories change. */
    private static final class Kept<T> extends LinkedHashMap<Object, T> {
        private final int most;
        private int of = -1;

        Kept(int most) {
            super(16, 0.75f, true);
            this.most = most;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<Object, T> eldest) { return size() > most; }

        synchronized T get(Object key, Callable<T> read) {
            int now = App.db.catChanges;
            if (of != now) clear();
            of = now;
            T there = get(key);
            if (there != null) return there;
            try { there = read.call(); } catch (Exception e) { throw new IllegalStateException(e); }
            put(key, there);
            return there;
        }
    }

    private static List<Cat> cats(int kind) { return cats.get(kind, () -> App.db.cats(kind, false)); }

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

    /** What an answer lists, by name only. */
    static String names(JSONObject answer) {
        StringBuilder out = new StringBuilder();
        for (String of : new String[]{"catalogs", "metas", "streams"}) {
            JSONArray list = answer == null ? null : answer.optJSONArray(of);
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                out.append(o.optString("type")).append('\t').append(o.optString("id").startsWith(LAND) ? o.optString("id") : "").append('\t').append(o.optString("name").replace('\n', ' ')).append('\t')
                        .append((o.optString("title") + o.optString("description")).replace('\n', '/')).append(o.has("genres") ? o.opt("genres") : "").append('\n');
            }
        }
        return out.toString();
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
            List<Cat> live = cats(App.LIVE);
            if (!live.isEmpty()) {
                catalogs.put(catalog(App.LIVE, LIBRARY, "All channels", new JSONArray()));
                for (Map.Entry<String, Map<String, List<String>>> land : lands(live).entrySet()) {
                    JSONArray groups = new JSONArray().put(ALL);
                    if (land.getValue().size() > 1) for (String group : land.getValue().keySet()) groups.put(group);
                    // The genre is a must: so the start page of a player does not get a row for every country.
                    JSONArray extra = new JSONArray().put(new JSONObject().put("name", "genre").put("isRequired", true).put("options", groups)).put(new JSONObject().put("name", "skip"));
                    catalogs.put(new JSONObject().put("type", TYPES[App.LIVE]).put("id", landId(land.getKey())).put("name", land.getKey()).put("extra", extra));
                }
            }
            for (int kind = App.VOD; kind < TYPES.length; kind++) {
                Map<String, String> genres = genres(kind);
                if (!genres.isEmpty()) catalogs.put(catalog(kind, LIBRARY, "IPTV", new JSONArray(genres.keySet())));
            }
        }
        JSONArray types = new JSONArray(Arrays.asList(TYPES));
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
                        .put(new JSONObject().put("name", "stream").put("types", types).put("idPrefixes", new JSONArray().put("iptv:").put("tt"))))
                .put("catalogs", catalogs);
    }

    private static JSONObject catalog(int kind, String id, String name, JSONArray genres) throws JSONException {
        JSONArray extra = new JSONArray().put(new JSONObject().put("name", "skip"));
        if (genres != null) {
            if (genres.length() > 0) extra.put(new JSONObject().put("name", "genre").put("options", genres));
            extra.put(new JSONObject().put("name", "search"));
        }
        return new JSONObject().put("type", TYPES[kind]).put("id", id).put("name", name).put("extra", extra);
    }

    private static String landId(String land) { return LAND + App.norm(land).replaceAll("[^\\p{L}\\p{N}]+", "-"); }

    /** Country → group → ids of its categories. The countries by name, behind what is of no country; the groups in the app's own order. */
    private static Map<String, Map<String, List<String>>> lands(List<Cat> live) {
        TreeMap<String, Map<String, List<String>>> out = new TreeMap<>((a, b) -> {
            int first = Boolean.compare(Places.VIP.equals(b), Places.VIP.equals(a)), last = Boolean.compare(Places.OTHER.equals(a), Places.OTHER.equals(b));
            return first != 0 ? first : last != 0 ? last : a.compareToIgnoreCase(b);
        });
        for (Cat c : live) {
            Places.Place p = Places.of(c.name);
            // (A group that calls itself as the list of all does is no list of its own.)
            String group = ALL.equalsIgnoreCase(p.group) ? "General" : p.group;
            out.computeIfAbsent(p.land, k -> new LinkedHashMap<>()).computeIfAbsent(group, k -> new ArrayList<>()).add(c.id);
        }
        return out;
    }

    /** The channels of a country, or of one of its groups, by name. */
    private static List<Item> channels(String id, String group, int skip) {
        for (Map.Entry<String, Map<String, List<String>>> land : lands(cats(App.LIVE)).entrySet()) {
            if (!landId(land.getKey()).equals(id)) continue;
            List<String> cats = new ArrayList<>();
            if (group == null || ALL.equals(group)) for (List<String> some : land.getValue().values()) cats.addAll(some);
            else if (land.getValue().containsKey(group)) cats.addAll(land.getValue().get(group));
            if (cats.isEmpty()) break;
            long[] ids = sorted.get(cats, () -> App.db.byName(cats));
            return App.db.items(App.LIVE, Arrays.copyOfRange(ids, Math.min(skip, ids.length), Math.min(skip + PAGE, ids.length)));
        }
        return new ArrayList<>();
    }

    /** Label → category id of the visible categories, in the app's own order. Every label is there once. */
    private static Map<String, String> genres(int kind) {
        List<Cat> cats = cats(kind);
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
            Map<String, Places.Place> places = kind == App.LIVE ? places() : null;
            for (Item it : page(kind, id, extra, skip)) {
                if (it.divider()) continue;
                JSONObject o = preview(it);
                // Under a channel: its group in the list of a country, else its country.
                Places.Place p = places == null ? null : places.get(it.cat);
                if (p != null) o.put("genres", new JSONArray().put(id.startsWith(LAND) ? p.group : p.land));
                metas.put(o);
            }
        }
        return new JSONObject().put("metas", metas);
    }

    private static Map<String, Places.Place> places() {
        HashMap<String, Places.Place> out = new HashMap<>();
        for (Cat c : cats(App.LIVE)) out.put(c.id, Places.of(c.name));
        return out;
    }

    private static List<Item> page(int kind, String id, Map<String, String> extra, int skip) {
        if (FAVOURITES.equals(id)) return slice(App.db.favs(kind), skip);
        if (kind == App.LIVE && id.startsWith(LAND)) return channels(id, extra.get("genre"), skip);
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
                .put("name", it.kind == App.LIVE ? Places.title(it.name) : Names.title(it.name))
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

    private static JSONObject streams(int kind, String id) throws Exception {
        JSONArray out = new JSONArray();
        if (id.startsWith("tt")) return new JSONObject().put("streams", App.signedIn() ? known(kind, id.split(":")) : out);
        if (App.signedIn() && id.startsWith(EPISODE_ID)) {
            String[] p = id.substring(EPISODE_ID.length()).split(":");
            if (p.length == 3 && Xtream.num(p[1]) > 0 && p[2].matches("[A-Za-z0-9]{1,8}")) {
                out.put(stream(p[2].toUpperCase(Locale.ROOT), Xtream.episodeUrl(Xtream.num(p[1]), p[2]), "iptv-" + p[0]));
            }
            return new JSONObject().put("streams", out);
        }
        Item it = item(kind, id);
        if (it != null && kind == App.LIVE) {
            String first = Xtream.liveFormat(), other = "ts".equals(first) ? "m3u8" : "ts";
            List<Item> qualities = qualities(it);
            // The one that was asked for, then the same channel in its other qualities.
            out.put(live(it, first));
            for (Item q : qualities) if (q.id != it.id && out.length() < VERSIONS) out.put(live(q, first));
            out.put(live(it, other));
        } else if (it != null && kind == App.VOD) {
            String ext = it.ext == null || it.ext.isEmpty() ? "mp4" : it.ext;
            out.put(stream(ext.toUpperCase(Locale.ROOT), Xtream.vodUrl(it.id, ext), null));
        }
        return new JSONObject().put("streams", out);
    }

    private static JSONObject live(Item it, String format) throws Exception {
        String picture = Places.pictureWords(it.name), as = "ts".equals(format) ? "MPEG-TS" : "HLS";
        return stream(picture.isEmpty() ? as : picture + "  \u00b7  " + as, Xtream.liveUrl(it.id, format), null);
    }

    /** The same channel in other qualities, among the channels of its country. */
    private static List<Item> qualities(Item it) {
        Places.Place place = places().get(it.cat);
        Map<String, List<String>> land = place == null ? null : lands(cats(App.LIVE)).get(place.land);
        if (land == null) return new ArrayList<>();
        List<String> cats = new ArrayList<>();
        for (List<String> some : land.values()) cats.addAll(some);
        return App.db.qualities(it, cats);
    }

    /** What the library has of a film ("tt15239678") or an episode ("tt0903747", "1", "2") that a player knows by its IMDb id. */
    private static JSONArray known(int kind, String[] id) throws Exception {
        JSONArray out = new JSONArray();
        boolean film = kind == App.VOD && id.length == 1, episode = kind == App.SERIES && id.length == 3;
        if (!film && !episode || !IMDB.matcher(id[0]).matches()) return out;
        refreshIfStale();
        Match.Wanted wanted = wanted(kind, id[0]);
        if (wanted == null) return out;
        List<Item> all = App.db.matching(kind, wanted);
        // An episode's number is only in the details. Of a film they are asked for where the list does not say the year.
        Map<Long, Details> details = details(all, episode);
        int best = Match.NO;
        for (Item it : all) {
            Details d = details.get(it.id);
            if (it.match != Match.YES && d != null) {
                if (d.tmdb > 0 && wanted.tmdb > 0) it.match = d.tmdb == wanted.tmdb ? Match.YES : Match.NO;
                else it.match = Match.of(it.name, it.year > 0 ? it.year : Match.year(d.year), wanted);
            }
            best = Math.max(best, it.match);
        }
        ArrayList<Item> chosen = new ArrayList<>();
        // The same title of the year before is another film, if there is one of the very year.
        for (Item it : all) if (it.match != Match.NO && it.match == best) chosen.add(it);
        HashMap<Long, String> labels = new HashMap<>();
        for (Item it : chosen) labels.put(it.id, it.name + " " + App.db.catName(kind, it.cat));
        chosen.sort((a, b) -> height(labels.get(b.id)) - height(labels.get(a.id)));
        for (Item it : chosen) {
            if (out.length() >= VERSIONS) break;
            String quality = height(labels.get(it.id)) == 2160 ? "4K" : height(labels.get(it.id)) > 0 ? height(labels.get(it.id)) + "p" : "";
            if (film) {
                String ext = ext(it.ext);
                out.put(version(it, quality, "", ext, Xtream.vodUrl(it.id, ext), null));
                continue;
            }
            Details d = details.get(it.id);
            if (d == null) continue;
            for (Episode e : d.episodes) {
                if (e.season != Xtream.num(id[1]) || e.num != Xtream.num(id[2])) continue;
                String ext = ext(e.ext);
                out.put(version(it, quality, e.label(), ext, Xtream.episodeUrl(e.id, ext), "iptv-" + it.id));
                break;
            }
        }
        return out;
    }

    private static String ext(String ext) { return ext == null || !ext.matches("[A-Za-z0-9]{1,8}") ? "mp4" : ext; }

    private static final Pattern P2160 = Pattern.compile("(?i)\\b(4k|uhd|2160p?)\\b"), P1080 = Pattern.compile("(?i)\\b(fhd|1080p?)\\b"), P720 = Pattern.compile("(?i)\\b720p?\\b");

    /** The lines of the picture as the name or the category says it, or 0. */
    private static int height(String label) {
        return P2160.matcher(label).find() ? 2160 : P1080.matcher(label).find() ? 1080 : P720.matcher(label).find() ? 720 : 0;
    }

    /** The name as the provider wrote it, so that it can be seen which one it is, then what is known of the file. */
    private static JSONObject version(Item it, String quality, String episode, String ext, String url, String binge) throws JSONException {
        String language = Groups.of(it.kind, App.db.catName(it.kind, it.cat));
        if (language.isEmpty()) language = Names.tag(it.name);
        language = Groups.language(language);
        StringBuilder sb = new StringBuilder(it.name).append('\n');
        for (String part : new String[]{episode, language, ext.toUpperCase(Locale.ROOT)}) {
            if (!part.isEmpty()) sb.append(sb.charAt(sb.length() - 1) == '\n' ? "" : "  ·  ").append(part);
        }
        JSONObject o = stream(sb.toString(), url, binge);
        return quality.isEmpty() ? o : o.put("name", "IPTV\n" + quality);
    }

    private static final Map<String, Match.Wanted> titles = kept(200);
    private static final Map<Long, Details> series = kept(6);
    private static long seriesSince;
    private static int seriesOf;

    private static <K, V> Map<K, V> kept(int most) {
        return new LinkedHashMap<K, V>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) { return size() > most; }
        };
    }

    /** The title and year of an IMDb id. Null: nobody knows it. */
    private static Match.Wanted wanted(int kind, String imdb) throws Exception {
        synchronized (titles) {
            Match.Wanted w = titles.get(imdb);
            if (w != null) return w;
        }
        JSONObject meta = new JSONObject(Xtream.text(TITLES + TYPES[kind] + "/" + imdb + ".json", 10000)).optJSONObject("meta");
        String name = meta == null ? "" : meta.optString("name", "");
        if (name.isEmpty()) return null;
        int year = Match.year(meta.optString("releaseInfo", ""));
        if (year == 0) year = Match.year(meta.optString("released", ""));
        Match.Wanted w = new Match.Wanted(name, year, meta.optLong("moviedb_id", 0));
        synchronized (titles) {
            titles.put(imdb, w);
        }
        return w;
    }

    /** The details of the first few that need them, asked for side by side. Who does not answer in time is not in it. */
    private static Map<Long, Details> details(List<Item> items, boolean all) throws InterruptedException {
        final HashMap<Long, Details> out = new HashMap<>();
        ArrayList<Item> ask = new ArrayList<>();
        final int of = Xtream.epoch;
        synchronized (series) {
            if (seriesOf != of || System.currentTimeMillis() - seriesSince > KEPT) {
                series.clear();
                seriesSince = System.currentTimeMillis();
                seriesOf = of;
            }
            // The surest first.
            for (int sure = Match.YES; sure > Match.NO; sure--) {
                for (Item it : items) {
                    if (it.match != sure || !all && sure == Match.YES) continue;
                    Details d = all ? series.get(it.id) : null;
                    if (d != null) out.put(it.id, d);
                    else if (ask.size() < ASKED) ask.add(it);
                }
            }
        }
        final CountDownLatch open = new CountDownLatch(ask.size());
        for (Item it : ask) {
            App.net(() -> {
                try {
                    Details d = Xtream.details(it);
                    synchronized (out) {
                        out.put(it.id, d);
                    }
                    if (all) synchronized (series) {
                        if (seriesOf == of) series.put(it.id, d);
                    }
                } catch (Exception e) {
                    Log.w(Xtream.TAG, "addon details failed: " + e.getClass().getSimpleName());
                } finally {
                    open.countDown();
                }
            });
        }
        open.await(PATIENCE, TimeUnit.MILLISECONDS);
        synchronized (out) {
            return new HashMap<>(out);
        }
    }

    /** Only "description": to stremio-core "title" is the same field, and both together an error. */
    private static JSONObject stream(String format, String url, String binge) throws JSONException {
        JSONObject hints = new JSONObject().put("notWebReady", true)
                .put("proxyHeaders", new JSONObject().put("request", new JSONObject().put("User-Agent", Xtream.UA)));
        if (binge != null) hints.put("bingeGroup", binge);
        return new JSONObject().put("name", "IPTV").put("description", format).put("url", url).put("behaviorHints", hints);
    }
}
