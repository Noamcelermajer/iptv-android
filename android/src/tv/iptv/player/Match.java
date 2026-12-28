package tv.iptv.player;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a name in the provider's list ("4K-EN - Dune: Part Two (2024)") is a film or series known by its title and
 * year. Everything left over beside the title has to be a year, a language or a word about the file: "Alien Romulus"
 * is not "Alien". Without anything of Android, so it can be tried on a computer.
 */
final class Match {
    /** How sure it is: not this one, the title without a year, a year beside the one asked for, title and year. */
    static final int NO = 0, NO_YEAR = 1, NEAR = 2, YES = 3;

    /** What is asked for. No year: 0. */
    static final class Wanted {
        final String title;
        final int year;
        /** The id at The Movie Database, or 0. */
        final long tmdb;

        Wanted(String title, int year, long tmdb) {
            this.title = title;
            this.year = year;
            this.tmdb = tmdb;
        }
    }

    private static final Pattern SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern YEAR = Pattern.compile("(?:19|20)\\d\\d");
    /** "|EN| ", "[4K] ", "EN - ", "4K-EN: ", "NF | " in front of a title. */
    private static final Pattern TAG = Pattern.compile("^\\s*(?:[|\\[(]\\s*[\\p{Lu}0-9+ ./-]{2,12}\\s*[|\\])]\\s*[-:|]?|[\\p{Lu}0-9+]{2,6}(?:[-/ ][\\p{Lu}0-9+]{2,6})?\\s*(?:\\s[-–|:]|[|:])\\s)\\s*");

    private static final HashMap<String, String> NUMBERS = new HashMap<>();
    private static final HashSet<String> BESIDE = new HashSet<>(Arrays.asList((
            // The picture and the file.
            "4k 8k uhd fhd qhd hd sd hq lq hdr hdr10 hdr10plus dv dovi dolby vision atmos 2160p 1440p 1080p 720p 576p 480p 1080i 2160 1080 720 60fps 50fps 3d "
            + "hevc x264 x265 h264 h265 h 264 265 av1 10bit 8bit aac ac3 eac3 dts dd5 ddp5 5 1 7 bluray blu ray bdrip brrip web webdl webrip dl rip hdtv dvdrip dvd remux "
            + "cam hdcam ts hdts telesync vod mkv mp4 "
            // The cut.
            + "imax extended uncut unrated remastered remaster restored theatrical directors director s cut edition version final special anniversary "
            // The language.
            + "multi multisub multisubs multilang dual audio sub subs subbed subtitle subtitles subtitled dub dubbed original vo vf vff vfq vostfr vost truefrench "
            + "en eng english fr fre french de ger german it ita italian es esp spa spanish lat latino pt por portuguese br nl dutch pl polish tr turkish ar ara arabic "
            + "he heb hebrew il ru rus russian gr greek ro romanian hu hungarian cz czech se swedish no norwegian dk danish fi finnish is in hindi hin us uk usa ca au qc exyu al bg")
            .split(" ")));

    static {
        String[] same = {"two", "2", "ii", "2", "three", "3", "iii", "3", "four", "4", "iv", "4", "five", "5", "six", "6", "vi", "6",
                "seven", "7", "vii", "7", "eight", "8", "viii", "8", "nine", "9", "ix", "9", "ten", "10"};
        for (int i = 0; i < same.length; i += 2) NUMBERS.put(same[i], same[i + 1]);
    }

    private Match() {}

    /** [year]: what the list itself says beside the name, or 0. */
    static int of(String name, int year, Wanted w) {
        String want = String.join("", words(w.title));
        if (name == null || want.isEmpty()) return NO;
        int best = NO;
        // With what looks like a tag first: "IT: Chapter Two" is a title.
        for (int tags = 0; tags < 4; tags++) {
            best = Math.max(best, behind(words(name), want, year, w.year));
            Matcher m = TAG.matcher(name);
            if (best == YES || !m.find() || m.end() >= name.length()) return best;
            name = name.substring(m.end());
        }
        return best;
    }

    /** The title is compared without its spaces: "Spider-Man" and "Spiderman" are the same. */
    private static int behind(List<String> words, String want, int listed, int wanted) {
        int at = 0, i = 0;
        while (i < words.size() && at < want.length()) {
            String word = words.get(i++);
            if (!want.startsWith(word, at)) return NO;
            at += word.length();
        }
        if (at != want.length()) return NO;
        int year = 0;
        for (; i < words.size(); i++) {
            String word = words.get(i);
            if (YEAR.matcher(word).matches()) year = Integer.parseInt(word);
            else if (!BESIDE.contains(word)) return NO;
        }
        if (year == 0) year = listed;
        if (year == 0 || wanted == 0) return NO_YEAR;
        // Films come out a year later in some countries.
        return year == wanted ? YES : Math.abs(year - wanted) == 1 ? NEAR : NO;
    }

    static List<String> words(String text) {
        String s = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replaceAll("['’‘`´]", "").replace("&", " and ");
        ArrayList<String> out = new ArrayList<>();
        for (String word : SPLIT.split(s)) if (!word.isEmpty()) out.add(NUMBERS.getOrDefault(word, word));
        return out;
    }

    /**
     * What the database looks for before the names are compared: at least every name that matches. Written as the names
     * are stored (lower case, without accents), with "%" for what can be written in more than one way.
     */
    static String like(String title) {
        StringBuilder sb = new StringBuilder("%");
        String s = Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        for (String word : SPLIT.split(s)) {
            if (word.isEmpty() || "and".equals(word) || NUMBERS.containsKey(word) || NUMBERS.containsValue(word)) continue;
            sb.append(word).append('%');
        }
        // "Nine" is only a number: then as it is written.
        return sb.length() > 1 ? sb.toString() : "%" + s.trim().replace("%", "").replace("_", "") + "%";
    }

    /** The first year in "2008–2013" or "2024-03-01". */
    static int year(String text) {
        Matcher m = YEAR.matcher(text == null ? "" : text);
        return m.find() ? Integer.parseInt(m.group()) : 0;
    }
}
