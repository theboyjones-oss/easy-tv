package org.easytv.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Freeview / Freely channels Easy TV shows, with their Freeview numbers, and the matching that
 * finds each one in the IPTV account. Shopping, +1, religious and local channels are left out on purpose.
 */
final class Channels {

    /** number, display name, other names the IPTV service might use */
    static final Object[][] FREEVIEW = {
            {1, "BBC One", "bbc 1", "bbc1"},
            {2, "BBC Two", "bbc 2", "bbc2"},
            {3, "ITV1", "itv", "itv 1", "stv", "utv", "itv1 london"},
            {4, "Channel 4", "c4", "channel4"},
            {5, "Channel 5", "5", "five", "channel5", "my5"},
            {6, "ITV2", "itv 2"},
            {9, "BBC Four", "bbc 4", "bbc4"},
            {10, "ITV3", "itv 3"},
            {11, "Sky Mix", "skymix"},
            {12, "Quest", "quest tv"},
            {13, "E4", "e 4"},
            {14, "Film4", "film 4"},
            {17, "Really", "really tv"},
            {18, "More4", "more 4"},
            {19, "Dave", "u&dave", "u dave", "uktv dave"},
            {20, "Drama", "u&drama", "u drama", "uktv drama"},
            {21, "5USA", "5 usa", "channel 5 usa"},
            {23, "BBC Three", "bbc 3", "bbc3"},
            {25, "W", "u&w", "u w", "uktv w", "w channel"},
            {26, "ITV4", "itv 4"},
            {27, "Yesterday", "u&yesterday", "u yesterday", "uktv yesterday"},
            {28, "ITV Quiz", "itvquiz"},
            {31, "E4 Extra", "e4extra"},
            {32, "5Star", "5 star", "channel 5 star"},
            {33, "5Action", "5 action"},
            {34, "Great! TV", "great tv"},
            {36, "Sky Arts", "skyarts"},
            {39, "DMAX", "d max"},
            {40, "Quest Red", "questred"},
            {41, "Legend", "legend tv"},
            {42, "Great! Action", "great action"},
            {43, "Food Network", "food network uk"},
            {44, "HGTV", "hgtv uk"},
            {46, "5Select", "5 select"},
            {48, "Challenge", "challenge tv"},
            {49, "4seven", "4 seven"},
            {50, "Great! Movies", "great movies"},
            {52, "Great! Romance", "great romance"},
            {57, "Eden", "u&eden", "u eden", "uktv eden"},
            {61, "Great! Mystery", "great mystery"},
            {64, "Blaze", "blaze tv"},
            {67, "True Crime", "truecrime"},
            {68, "True Crime Xtra", "true crime extra"},
            // Discovery family (from the IPTV account, not Freeview) kept together in the free 70s
            {70, "Discovery", "discovery channel", "discovery uk", "discovery channel uk"},
            {71, "Discovery Science", "discovery sci", "science channel"},
            {72, "Discovery History", "discovery hist"},
            {73, "Discovery Turbo", "discovery turbo uk", "turbo"},
            {74, "ID", "investigation discovery", "id investigation discovery", "id discovery", "investigation"},
            {75, "Animal Planet", "animal planet uk"},
            {76, "TLC", "tlc uk"},
            {81, "Rewind TV", "rewind"},
            {82, "Talking Pictures TV", "talking pictures", "tptv"},
            {83, "Together TV", "together"},
            {84, "PBS America", "pbs"},
            {91, "WildEarth", "wild earth"},
            {201, "CBBC", "cbbc hd"},
            {202, "CBeebies", "cbeebies hd"},
            {205, "Pop", "pop tv"},
            {206, "Tiny Pop", "tinypop"},
            {231, "BBC News", "bbc news channel", "bbc news uk"},
            {232, "BBC Parliament", "parliament"},
            {233, "Sky News", "skynews"},
            {236, "GB News", "gbnews"},
    };

    /** A stream from the IPTV account that could be a given channel. */
    static final class Cand {
        final int id; final String name; final String icon; final int score; final int order;
        Cand(int id, String name, String icon, int score, int order) { this.id = id; this.name = name; this.icon = icon; this.score = score; this.order = order; }
    }

    /** One channel in the finished line-up. */
    static final class Ch {
        final int lcn; final String name; final int streamId; final String icon; final String streamName;
        Ch(int lcn, String name, int streamId, String icon, String streamName) { this.lcn = lcn; this.name = name; this.streamId = streamId; this.icon = icon; this.streamName = streamName; }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try { o.put("lcn", lcn).put("name", name).put("id", streamId).put("icon", icon).put("sn", streamName); } catch (Exception ignored) { }
            return o;
        }

        static Ch fromJson(JSONObject o) {
            return new Ch(o.optInt("lcn"), o.optString("name"), o.optInt("id"), o.optString("icon"), o.optString("sn"));
        }
    }

    static String nameFor(int lcn) {
        for (Object[] r : FREEVIEW) if ((Integer) r[0] == lcn) return (String) r[1];
        return "";
    }

    // ---- matching -------------------------------------------------------------------------------

    private static final Set<String> QUALITY = new HashSet<>(Arrays.asList(
            "fhd", "hd", "uhd", "4k", "sd", "hevc", "h265", "h264", "1080p", "1080", "720p", "720", "50fps", "60fps",
            "25fps", "raw", "hq", "lq", "backup", "bkp", "alt", "vip", "tv1080", "hdr", "fhd50", "hd50", "live"));
    private static final Set<String> REGION = new HashSet<>(Arrays.asList(
            "london", "wales", "cymru", "scotland", "scottish", "ni", "yorkshire", "midlands", "anglia", "meridian",
            "granada", "central", "border", "westcountry", "tynetees", "channelislands", "northernireland",
            "northwest", "northeast", "southeast", "southwest", "eastmidlands", "westmidlands", "north", "south",
            "east", "west", "england", "oxford", "cambridge"));
    private static final Pattern FOREIGN = Pattern.compile(
            "(^|[^a-z])(us|usa|de|ger|germany|fr|france|es|spain|it|italy|nl|ie|ireland|au|ca|canada|in|india|pk|tr|turkey|pl|pt|se|dk|no|nordic|"
            + "exyu|ex-yu|latino|latin|africa|arabic|ar|mena|nz|za|ro|gr|al|bg|hu|cz|ru|asia)([^a-z]|$)");
    private static final Pattern TIMESHIFT = Pattern.compile("(\\+\\s?1\\b|\\+\\s?24|plus\\s?1\\b|\\+1h|\\(\\+1\\))");
    private static final Pattern NOT_A_CHANNEL = Pattern.compile("(#{3,}|={3,}|\\*{3,}|─|━|^\\s*-{2,})");
    private static final Pattern BRACKETS = Pattern.compile("[\\(\\[\\{]([^\\)\\]\\}]*)[\\)\\]\\}]");

    private static String squash(String s) { return s.toLowerCase(Locale.UK).replaceAll("[^a-z0-9]", ""); }

    /** Lower-case, accents and fancy superscripts ("ᴴᴰ") flattened. */
    private static String flatten(String s) {
        String t = s.replace("ᴴᴰ", " hd").replace("ᶠᴴᴰ", " fhd").replace("ᵁᴴᴰ", " uhd").replace("⁴ᴷ", " 4k")
                .replace("ᴿᴬᵂ", " raw").replace("ˢᴰ", " sd").replace("ᴴᴱⱽᶜ", " hevc");
        t = Normalizer.normalize(t, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return t.toLowerCase(Locale.UK);
    }

    static final class Parsed {
        String key = ""; boolean uk, foreign, timeshift, regional, london, backup; int quality;
    }

    static Parsed parse(String raw, String category) {
        Parsed p = new Parsed();
        String s = flatten(raw);
        String cat = category == null ? "" : flatten(category);
        if (NOT_A_CHANNEL.matcher(s).find()) { p.timeshift = true; return p; }   // a divider like "##### UK #####"
        p.timeshift = TIMESHIFT.matcher(s).find();

        // "UK: BBC One", "UK | BBC One", "|UK| BBC One", "UK - BBC One"
        String prefix = "";
        Matcher m = Pattern.compile("^\\s*\\|?\\s*([a-z0-9 \\-]{1,14}?)\\s*(\\||:|\\s-\\s|»)\\s*").matcher(s);
        if (m.find()) { prefix = m.group(1); s = s.substring(m.end()); }

        String meta = flatten(prefix + " | " + cat).replace('-', ' ');
        if (meta.matches(".*(^|[^a-z])(uk|gb|british|britain|freeview|freely|england)([^a-z]|$).*")
                || meta.contains("united kingdom")) p.uk = true;
        if (!p.uk && (FOREIGN.matcher(prefix).find() || FOREIGN.matcher(cat).find())) p.foreign = true;

        // anything in brackets is a region or a quality note: read it, then drop it
        StringBuilder extra = new StringBuilder();
        Matcher b = BRACKETS.matcher(s);
        while (b.find()) extra.append(' ').append(b.group(1));
        s = BRACKETS.matcher(s).replaceAll(" ");

        StringBuilder key = new StringBuilder();
        for (String t : tokens(s)) {
            if (QUALITY.contains(t)) { rate(p, t); continue; }
            if (t.equals("uk")) { p.uk = true; continue; }
            if (REGION.contains(t)) { region(p, t); continue; }
            key.append(t);
        }
        for (String t : tokens(extra.toString())) {
            if (QUALITY.contains(t)) rate(p, t);
            else if (t.equals("uk") || t.equals("gb")) p.uk = true;
            else if (REGION.contains(t)) region(p, t);
        }
        p.key = key.toString();
        return p;
    }

    private static List<String> tokens(String s) {
        String t = " " + s + " ";
        String[][] pairs = {{"northern ireland", "northernireland"}, {"north west", "northwest"}, {"north east", "northeast"},
                {"south east", "southeast"}, {"south west", "southwest"}, {"west country", "westcountry"},
                {"tyne tees", "tynetees"}, {"channel islands", "channelislands"}, {"east midlands", "eastmidlands"},
                {"west midlands", "westmidlands"}};
        for (String[] pr : pairs) t = t.replace(pr[0], pr[1]);
        List<String> out = new ArrayList<>();
        for (String tok : t.replaceAll("[^a-z0-9+&!]", " ").trim().split("\\s+")) {
            String x = tok.replaceAll("[^a-z0-9]", "");
            if (!x.isEmpty()) out.add(x);
        }
        return out;
    }

    private static void region(Parsed p, String t) {
        if (t.equals("england")) { p.uk = true; return; }
        p.regional = true;
        if (t.equals("london")) p.london = true;
    }

    private static void rate(Parsed p, String t) {
        switch (t) {
            case "fhd": case "1080p": case "1080": case "hd50": case "fhd50": p.quality = Math.max(p.quality, 3); break;
            case "hd": case "720p": case "720": p.quality = Math.max(p.quality, 2); break;
            case "uhd": case "4k": p.quality = Math.max(p.quality, 1); break;
            case "sd": case "lq": p.quality = Math.min(p.quality, -1); break;
            case "backup": case "bkp": case "alt": p.backup = true; break;
            default: break;
        }
    }

    /** For every Freeview channel, the streams in the account that look like it, best first. */
    static Map<Integer, List<Cand>> candidates(JSONArray streams, Map<String, String> cats) {
        Map<String, Integer> aliasToLcn = new HashMap<>();
        for (Object[] r : FREEVIEW) {
            int lcn = (Integer) r[0];
            for (int i = 1; i < r.length; i++) aliasToLcn.put(squash(flatten((String) r[i])), lcn);
        }
        Map<Integer, List<Cand>> out = new LinkedHashMap<>();
        for (Object[] r : FREEVIEW) out.put((Integer) r[0], new ArrayList<>());

        for (int i = 0; i < streams.length(); i++) {
            JSONObject s = streams.optJSONObject(i);
            if (s == null) continue;
            String name = s.optString("name");
            Parsed p = parse(name, cats.get(s.optString("category_id")));
            if (p.timeshift || p.key.isEmpty()) continue;
            Integer lcn = aliasToLcn.get(p.key);
            if (lcn == null) continue;
            int score = p.quality * 2;
            if (p.uk) score += 6;
            if (p.foreign) score -= 12;
            if (p.regional && !p.london) score -= 3;
            if (p.london) score += 1;
            if (p.backup) score -= 4;
            out.get(lcn).add(new Cand(s.optInt("stream_id"), name, s.optString("stream_icon"), score, i));
        }
        for (List<Cand> l : out.values()) l.sort((a, b) -> a.score != b.score ? b.score - a.score : a.order - b.order);
        return out;
    }

    /** Picks one stream per channel: your hand-picked choice if you made one, otherwise the best match. */
    static List<Ch> build(Map<Integer, List<Cand>> cands, JSONObject choices, JSONArray allStreams) {
        Map<Integer, JSONObject> byId = new HashMap<>();
        if (allStreams != null) for (int i = 0; i < allStreams.length(); i++) {
            JSONObject s = allStreams.optJSONObject(i);
            if (s != null) byId.put(s.optInt("stream_id"), s);
        }
        List<Ch> out = new ArrayList<>();
        for (Map.Entry<Integer, List<Cand>> e : cands.entrySet()) {
            int lcn = e.getKey();
            List<Cand> l = e.getValue();
            String key = String.valueOf(lcn);
            if (choices.has(key)) {
                int id = choices.optInt(key, -1);
                if (id == -1) continue;                         // hidden
                Cand pick = null;
                for (Cand c : l) if (c.id == id) pick = c;
                if (pick != null) { out.add(new Ch(lcn, nameFor(lcn), pick.id, pick.icon, pick.name)); continue; }
                JSONObject s = byId.get(id);
                if (s != null) { out.add(new Ch(lcn, nameFor(lcn), id, s.optString("stream_icon"), s.optString("name"))); continue; }
                // the hand-picked stream has gone from the account: fall back to the best match
            }
            if (!l.isEmpty()) {
                Cand c = l.get(0);
                if (c.score > -8) out.add(new Ch(lcn, nameFor(lcn), c.id, c.icon, c.name));
            }
        }
        return out;
    }

    static JSONArray toJson(List<Ch> l) {
        JSONArray a = new JSONArray();
        for (Ch c : l) a.put(c.toJson());
        return a;
    }

    static List<Ch> fromJson(JSONArray a) {
        List<Ch> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) l.add(Ch.fromJson(o));
        }
        return l;
    }
}
