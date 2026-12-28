package tv.iptv.player;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a live category belongs. Providers write the country into its name, each in a way of its own: "EU | FR | NEWS",
 * "AM | MEXICO PRIME PPV", "|EU| FRANCE SPORTS", "UK: MOVIES". Plain Java, so it can be tried without a device.
 */
final class Places {
    static final String VIP = "VIP", OTHER = "Other";

    /** Of a category: its country (or the region, where no country is named) and what is left of the name. */
    static final class Place {
        final String land, group;

        Place(String land, String group) { this.land = land; this.group = group; }
    }

    private static final Pattern BARS = Pattern.compile("[|\\u2502\\u2503\\u258E\\u258F\\u2759\\u275A]+");
    /** "UK: MOVIES", "FR - SPORTS". */
    private static final Pattern LEAD = Pattern.compile("^\\s*(\\p{L}{2,4})\\s*(?::|\\s-)\\s*(.+)$");
    private static final Map<String, String> AREAS = new HashMap<>(), NAMES = new HashMap<>(), CODES = new HashMap<>(), BRANDS = new HashMap<>();
    private static final Set<String> CAPITALS = new HashSet<>(Arrays.asList(("PPV DAZN BBC TNT HBO UEFA UFC MMA NBA NHL NFL MLB MLS NCAAF NCAAB WNBA AHL ABC CBS NBC PBS "
            + "ESPN MY TV UHD FHD HD SD VIP TDT FEF SPFL PDC PSF LBA DYN MBC OSN ART TOD STC MYHD SA UAE TSN CBC DSTV VGTV MTV RTL RAI UK USA EU LFP IPTV AFC NPO ORF ZDF ARD SVT AMC MILB BTN").split(" ")));
    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("und e et de y i of in and the to".split(" ")));

    static {
        put(AREAS, "EU", "Europe", "EUROPE", "Europe", "AM", "Americas", "AMERICA", "Americas", "AS", "Asia", "AF", "Africa", "AR", "Arabic", "ARAB", "Arabic",
                "NA", "North America", "SA", "Latin America", "LA", "Latin America", "LATAM", "Latin America", "BLN", "Balkans", "OC", "Oceania", "VIP", VIP);
        for (String code : Locale.getISOCountries()) {
            Locale l = new Locale("", code);
            String name = l.getDisplayCountry(Locale.ENGLISH);
            CODES.put(code, name);
            try { CODES.put(l.getISO3Country().toUpperCase(Locale.ROOT), name); } catch (RuntimeException ignored) { }
            NAMES.put(key(name), name);
        }
        // Names that are spelled another way, languages that stand for a country, and what is no country by itself.
        String[] other = {"United Kingdom", "UK ENGLAND BRITAIN GREATBRITAIN SCOTLAND", "United States", "USA US AMERICAN UNITEDSTATESOFAMERICA", "Switzerland", "SWISS SUISSE",
                "Germany", "GERMAN DEUTSCHLAND", "France", "FRENCH", "Spain", "SPANISH ESPANA", "Italy", "ITALIAN ITALIA", "Portugal", "PORTUGUESE", "Netherlands", "DUTCH HOLLAND NEDERLAND",
                "Belgium", "BELGIQUE BELGIE", "Greece", "GREEK", "Poland", "POLISH POLSKA", "Sweden", "SWEDISH SVERIGE", "Norway", "NORWEGIAN NORGE", "Denmark", "DANISH DANMARK",
                "Finland", "FINNISH SUOMI", "Turkey", "TURKISH TURKEY TURKIYE TR", "Israel", "HEBREW ISRAELI IL", "Russia", "RUSSIAN RUSSIA", "Ukraine", "UKRAIN UKRAINIAN", "Romania", "ROMANIAN",
                "Hungary", "HUNGARIAN HUNGARIA MAGYAR", "Czech Republic", "CZECH CZECHIA CZECHREPUBLIC CZ", "Albania", "ALBANIAN ALB SHQIP", "Bulgaria", "BULGARIAN", "Ex-Yugoslavia", "EXYU EXYUGOSLAVIA YUGOSLAVIA",
                "Bosnia", "BOSNA BOSNIA BOSNIAHERZEGOVINA BA", "Croatia", "CROATIAN HRVATSKA", "Serbia", "SERBIAN SRBIJA", "North Macedonia", "MACEDONIA MAKEDONIJA NORTHMACEDONIA MK", "Slovenia", "SLOVENIJA",
                "Montenegro", "CRNAGORA", "Brazil", "BRASIL BRAZILIAN", "Mexico", "MEXICAN", "El Salvador", "SALVADOR", "Latin America", "LATINO LATIN LATAM LATINAMERICA", "Caribbean", "CARIBBIEAN CARIBBEAN CARRIBEAN",
                "Canada", "CANADIAN", "Quebec", "QUEBEC", "Syria", "SYRYA SYRIA", "Palestine", "PALESTINE PS", "United Arab Emirates", "UAE EMIRATES", "Saudi Arabia", "SAUDI KSA", "Ivory Coast", "COTEDIVOIRE IVORYCOAST CI",
                "Congo", "CONGO", "Kazakhstan", "KAZAHKSTAN", "Kurdistan", "KURDISTAN KURDISH KURD", "Iran", "IRANIAN PERSIAN FARSI", "Afghanistan", "AFGHAN", "India", "INDIAN HINDI", "Pakistan", "PAKISTANI",
                "Bangladesh", "BANGLADESHI", "Philippines", "FILIPINO PILIPINAS", "Vietnam", "VIETNAMESE VIETNAM VN", "Thailand", "THAI", "South Korea", "KOREA KOREAN SOUTHKOREA KR", "Hong Kong", "HONGKONG HK", "China", "CHINESE",
                "Japan", "JAPANESE", "Indonesia", "INDONESIAN", "Malaysia", "MALAY", "Somalia", "SOMALI", "Armenia", "ARMENIAN", "Azerbaijan", "AZERI", "Georgia", "GEORGIAN",
                "Arabic", "ARABIC ARAB", "Africa", "AFRICA AFRICAN", "Asia", "ASIA ASIAN", "Europe", "EUROPE", "Scandinavia", "SCANDINAVIA NORDIC", "Balkans", "BALKAN BALKANS"};
        for (int i = 0; i < other.length; i += 2) {
            NAMES.put(key(other[i]), other[i]);
            for (String as : other[i + 1].split(" ")) {
                NAMES.put(key(as), other[i]);
                if (as.length() < 4) CODES.put(as, other[i]);
            }
        }
        for (Map.Entry<String, String> e : CODES.entrySet()) {
            String better = NAMES.get(key(e.getValue()));
            if (better != null) e.setValue(better);
        }
        put(BRANDS, "KAYO", "Australia", "STAN", "Australia");
    }

    private Places() {}

    private static void put(Map<String, String> map, String... pairs) { for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]); }

    /** Letters only, so that "Côte d'Ivoire" is "COTEDIVOIRE". */
    private static String key(String s) {
        String plain = s;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < 128) continue;
            plain = Normalizer.normalize(s, Normalizer.Form.NFD);
            break;
        }
        StringBuilder out = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) if (Character.isLetter(plain.charAt(i))) out.append(plain.charAt(i));
        return out.toString().toUpperCase(Locale.ROOT);
    }

    /** Names seen before: a list of channels asks for all of them again. */
    private static final Map<String, Place> SEEN = new ConcurrentHashMap<>();

    static Place of(String category) {
        if (category == null) return new Place(OTHER, "General");
        Place seen = SEEN.get(category);
        if (seen != null) return seen;
        if (SEEN.size() > 4000) SEEN.clear();
        seen = read(category);
        SEEN.put(category, seen);
        return seen;
    }

    private static Place read(String category) {
        List<String> parts = new ArrayList<>();
        for (String p : BARS.split(category.replace('\u00a0', ' '))) if (!p.trim().isEmpty()) parts.add(p.trim());
        if (parts.size() == 1) {
            Matcher m = LEAD.matcher(parts.get(0));
            if (m.matches() && (CODES.containsKey(m.group(1)) || AREAS.containsKey(m.group(1)))) parts = Arrays.asList(m.group(1), m.group(2).trim());
        }
        if (parts.isEmpty()) return new Place(OTHER, "General");
        String area = parts.size() > 1 ? AREAS.get(parts.get(0).toUpperCase(Locale.ROOT)) : null;
        int at = area == null ? 0 : 1;
        if (VIP.equals(area)) return place(VIP, parts, at, "");
        String part = parts.get(at), whole = key(part);
        String land = NAMES.get(whole);
        // (A code alone could be any word: "IT", "NO", "ART".)
        if (land == null && at + 1 < parts.size()) land = CODES.get(part.toUpperCase(Locale.ROOT));
        if (land != null) return place(land, parts, at + 1, "");
        // "MEXICO PRIME PPV": the longest beginning that is a country.
        String[] words = part.split("\\s+");
        for (int n = Math.min(words.length - 1, 4); n > 0; n--) {
            String start = key(String.join(" ", Arrays.copyOf(words, n)));
            land = start.length() > 3 || "UK".equals(start) || "USA".equals(start) ? NAMES.get(start) : null;
            if (land != null) return place(land, parts, at + 1, String.join(" ", Arrays.copyOfRange(words, n, words.length)));
        }
        String brand = BRANDS.get(key(words[0]));
        if (brand != null) return place(brand, parts, at, "");
        if (area != null && parts.size() > 2 && whole.length() == part.length()) return place(cased(part), parts, at + 1, "");
        return area != null ? place(area, parts, at, "") : new Place(OTHER, cased(String.join(" ", parts)));
    }

    /** The group is what is left of the name. "SWEDEN 8K" of Sweden is "8K". */
    private static Place place(String land, List<String> parts, int from, String first) {
        List<String> left = new ArrayList<>();
        if (!first.isEmpty()) left.add(first);
        left.addAll(parts.subList(from, parts.size()));
        String group = String.join(" ", left).trim();
        String[] words = group.split("\\s+");
        for (int n = Math.min(words.length, 3); n > 0; n--) {
            if (key(land).equals(key(String.join(" ", Arrays.copyOf(words, n))))) {
                group = String.join(" ", Arrays.copyOfRange(words, n, words.length));
                break;
            }
        }
        return new Place(land, group.isEmpty() ? "General" : cased(group));
    }

    /** "CANAL+ SPORTS" reads "Canal+ Sports"; short names stay ("DAZN PPV"), and so does what is not all capitals. */
    static String cased(String s) {
        if (!s.equals(s.toUpperCase(Locale.ROOT))) return s;
        StringBuilder out = new StringBuilder();
        for (String word : s.split("\\s+")) {
            String low = word.toLowerCase(Locale.ROOT), bare = word.replaceAll("[^\\p{L}\\p{N}]", "");
            boolean stays = CAPITALS.contains(bare) || word.matches(".*\\d.*") || bare.matches("[B-DF-HJ-NP-TV-XZ]*");
            if (out.length() > 0) out.append(' ');
            if ("BEIN".equals(bare)) out.append("beIN");
            else if (stays) out.append(word);
            else if (out.length() > 0 && SMALL.contains(low)) out.append(low);
            else out.append(word.substring(0, 1)).append(low.substring(1));
        }
        return out.toString();
    }

    /** The name of a channel without the country in front of it: "FR - 6TER HD", "FR: 6TER HD" and "|FR| 6TER HD" are "6TER HD". */
    static String title(String name) {
        if (name == null) return "";
        if (name.contains(".265")) name = name.replaceAll("(?i)\\bh\\.265\\b", "HEVC");
        int n = name.length(), from = 0;
        while (from < n && !Character.isLetterOrDigit(name.charAt(from))) from++;
        int to = from;
        while (to < n && to - from < 5 && Character.isLetter(name.charAt(to))) to++;
        int at = to;
        while (at < n && name.charAt(at) == ' ') at++;
        if (to - from < 2 || to - from > 4 || at >= n) return name.trim();
        char mark = name.charAt(at);
        boolean divides = mark == ':' || mark == '|' || mark >= '\u2500' && mark <= '\u259F' || mark == '-' && at > to;
        String tag = divides ? name.substring(from, to) : null;
        if (tag == null || !CODES.containsKey(tag) && !AREAS.containsKey(tag)) return name.trim();
        while (at < n && (name.charAt(at) == mark || name.charAt(at) == ' ')) at++;
        return at < n ? name.substring(at).trim() : name.trim();
    }

    /** What a channel is sorted by: its title without accents, and with 2 before 10. (By hand: some countries have ten thousand.) */
    static String sortKey(String name) {
        String s = title(name).toLowerCase(Locale.ROOT);
        int n = s.length(), i = 0;
        for (int k = 0; k < n; k++) {
            if (s.charAt(k) < 128) continue;
            s = Normalizer.normalize(s, Normalizer.Form.NFD);
            n = s.length();
            break;
        }
        while (i < n && !Character.isLetterOrDigit(s.charAt(i))) i++;
        StringBuilder out = new StringBuilder(n + 16);
        while (i < n) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                if (c < 128 || Character.getType(c) != Character.NON_SPACING_MARK) out.append(c);
                i++;
                continue;
            }
            int end = i;
            while (end < n && s.charAt(end) >= '0' && s.charAt(end) <= '9') end++;
            for (int zeros = 8 - (end - i); zeros > 0; zeros--) out.append('0');
            out.append(s, i, end);
            i = end;
        }
        return out.toString();
    }

    /** What the last words of a name can say of its picture, the best first. A name that says nothing is as "HD". */
    private static final List<Set<String>> PICTURES = Arrays.asList(words("4k uhd 8k 3840p 2160p"), words("fhd 1080p"), words("hd 720p 50fps 60fps raw"), words("hevc h265 x265"), words("sd lq 480p 576p"));
    private static final int PLAIN = 2;

    private static Set<String> words(String all) { return new HashSet<>(Arrays.asList(all.split(" "))); }

    /** "6TER FHD", "6TER HEVC" and "6TER SD" are the same channel: this is the same of all of them, and what they are sorted by. */
    static String channel(String name) { return sortKey(plain(name)); }

    /** How good the picture is by the name: less is better. */
    static int picture(String name) {
        String title = title(name), rest = title.substring(plain(name).length());
        int worst = -1;
        for (String word : rest.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            for (int i = 0; i < PICTURES.size(); i++) if (PICTURES.get(i).contains(word)) worst = Math.max(worst, i);
        }
        return worst < 0 ? PLAIN : worst;
    }

    /** What the name says of its picture: "FHD". */
    static String pictureWords(String name) {
        return title(name).substring(plain(name).length()).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** The title without the words for the picture at its end, and the signs behind them. */
    private static String plain(String name) {
        String s = title(name);
        int end = s.length();
        while (true) {
            int to = end;
            while (to > 0 && !Character.isLetterOrDigit(s.charAt(to - 1)) && s.charAt(to - 1) != '+' && s.charAt(to - 1) != ')') to--;
            int from = to;
            while (from > 0 && Character.isLetterOrDigit(s.charAt(from - 1))) from--;
            String word = s.substring(from, to).toLowerCase(Locale.ROOT);
            boolean says = false;
            for (Set<String> some : PICTURES) says |= some.contains(word);
            // (Something has to be left: a channel can be called "4K".)
            if (!says || s.substring(0, from).trim().isEmpty()) return s.substring(0, to);
            end = from;
        }
    }
}
