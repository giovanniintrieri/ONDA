package it.onda.player;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Last.fm enrichment is optional: a lookup failure never discards the original metadata. */
public final class DownloadMetadata {
    interface Source { JSONObject get(String method, String artist, String title) throws Exception; }
    public static final class Resolved {
        public final JSONObject tags;
        public final String note;
        /** True solo quando Last.fm ha confermato il brano: gli altri sono da controllare. */
        public final boolean verified;
        Resolved(JSONObject tags, String note, boolean verified) { this.tags = tags; this.note = note; this.verified = verified; }
    }
    /** Una possibile lettura del titolo. "display" è il titolo da salvare se la lettura è confermata. */
    private static final class Candidate {
        final String artist, title, display; final List<String> guests; final boolean base;
        Candidate(String artist, String title, String display, List<String> guests, boolean base) { this.artist=artist; this.title=title; this.display=display; this.guests=guests; this.base=base; }
    }
    private static final int MAX_CANDIDATES = 6, TRUSTED_LISTENERS = 1000;
    private static final String VERSION = "(?:live|remix|acoustic|unplugged|cover|karaoke|instrumental|remaster(?:ed)?|radio edit|extended|sped[ -]?up|slowed|nightcore|demo|acustic[ao]|dal vivo|strumentale|mashup)";
    private static final String NOISE = "(?:official|officiale?|ufficiale|music|musicale|lyrics?|testo|letra|video|videoclip|clip|audio|visuali[sz]er|hd|hq|uhd|4k|8k|1080p|720p|mv|m/v|explicit|original|album|version|with|con|e|and|sanremo\\s+\\d{4})";
    private static final Pattern VERSION_GROUP = Pattern.compile("(?i)\\s*[\\[(][^\\])]*\\b" + VERSION + "\\b[^\\])]*[\\])]");
    /** Segmento finale "- Acoustic", "- 2011 Remaster", "- Live at Wembley"; mai "- Live Forever". */
    private static final Pattern VERSION_SEGMENT = Pattern.compile("(?i)(?:\\d{4}\\s+|official\\s+)?" + VERSION + "(?:\\s+(?:version|versione|session|mix|edit|video|\\d{4}|(?:at|from|in|on|al|a|dal)\\s.+))?");
    private static final Pattern NAMED_VERSION = Pattern.compile("(?i).+\\s" + VERSION + "(?:\\s+(?:version|edit|mix|\\d{4}))?");
    private static final Pattern BARE_LIVE = Pattern.compile("(?i)(?<=\\S)\\s+(?:live\\s+(?:at|from|on|dal|al)|dal vivo)\\b.*$");
    /** Versioni con un suono o un interprete diverso: i generi dell'originale non valgono. */
    private static final Pattern DIFFERENT_SOUND = Pattern.compile("(?i)\\b(?:remix|cover|karaoke|nightcore|sped[ -]?up|slowed|mashup)\\b");
    private static final Pattern DECORATION = Pattern.compile("(?i)[\\[(]\\s*(?:" + NOISE + "[\\s,/+&–—-]*)+[\\])]");
    private static final Pattern PIPE_NOISE = Pattern.compile("(?i)\\s*[|｜]\\s*(?:" + NOISE + "\\s*)+$");
    private static final Pattern TRAILING_NOISE = Pattern.compile("(?i)(?<=\\S)\\s+(?:official\\s+(?:music\\s+|lyrics?\\s+|hd\\s+)?(?:video|audio|visuali[sz]er)|(?:video|audio)\\s+ufficiale|lyrics?\\s+video|original\\s+version|m/v)$");
    private static final Pattern PRODUCER = Pattern.compile("(?i)\\s*[\\[(]\\s*prod(?:\\.|uced)?\\s*(?:by|da)?\\s[^\\])]*[\\])]|\\s+prod(?:\\.|\\s+by)\\s.*$");
    private static final Pattern GUEST_GROUP = Pattern.compile("(?i)\\s*[\\[(]\\s*(?:feat|ft|featuring)\\b\\.?\\s*([^\\])]+)[\\])]");
    private static final Pattern GUEST_BARE = Pattern.compile("(?i)\\s+(?:feat|ft|featuring)\\b\\.?\\s+(.+?)(?=\\s*[\\[(]|\\s+[-–—]\\s|$)");
    private static final Pattern QUOTED = Pattern.compile("^(.+?)\\s+[\"“«](.+?)[\"”»]\\s*$");
    private static final String DASH = "\\s+[-–—]\\s+";

    private static String clean(String original) {
        String value = original, before;
        do {
            before = value;
            for (Pattern noise : new Pattern[]{DECORATION, PIPE_NOISE, TRAILING_NOISE, PRODUCER}) value = DownloadRules.text(noise.matcher(value).replaceAll(" "));
        } while (!before.equals(value));
        return value.isEmpty() ? original : value;
    }
    private static boolean version(String title) {
        if (VERSION_GROUP.matcher(title).find() || BARE_LIVE.matcher(title).find()) return true;
        String[] parts = title.split(DASH);
        String last = parts[parts.length-1];
        return parts.length > 1 && VERSION_SEGMENT.matcher(last).matches() || parts.length > 2 && NAMED_VERSION.matcher(last).matches();
    }
    private static String withoutVersion(String title) {
        String value = BARE_LIVE.matcher(VERSION_GROUP.matcher(title).replaceAll("")).replaceAll("");
        String[] parts = value.split(DASH);
        if (parts.length > 1 && (VERSION_SEGMENT.matcher(parts[parts.length-1]).matches() || NAMED_VERSION.matcher(parts[parts.length-1]).matches())) value = String.join(" - ", Arrays.copyOf(parts, parts.length-1));
        return DownloadRules.text(value);
    }
    /** Toglie gli ospiti dal testo e li aggiunge alla lista. */
    private static String takeGuests(String value, List<String> guests) {
        for (Pattern pattern : new Pattern[]{GUEST_GROUP, GUEST_BARE}) {
            Matcher found = pattern.matcher(value);
            while (found.find()) addGuest(guests, found.group(1));
            value = pattern.matcher(value).replaceAll("");
        }
        return DownloadRules.text(value);
    }
    private static void addGuest(List<String> guests, String name) {
        name = DownloadRules.text(name);
        String key = DownloadRules.key(name);
        if (key.isEmpty()) return;
        for (String guest : guests) if (DownloadRules.key(guest).contains(key)) return;
        guests.add(name);
    }
    private static String withGuests(String title, List<String> guests, String artist) {
        List<String> names = new ArrayList<>();
        for (String guest : guests) if (!DownloadRules.key(guest).equals(DownloadRules.key(artist))) names.add(guest);
        return names.isEmpty() || !takeGuests(title, new ArrayList<>()).equals(title) ? title : title + " (feat. " + String.join(", ", names) + ")";
    }
    private static String channel(JSONObject info) {
        String raw = DownloadRules.text(info.optString("channel", info.optString("uploader")));
        String name = raw.replaceFirst("(?i)(?:\\s*-\\s*Topic|VEVO|\\s+(?:Official|Ufficiale)(?:\\s+Channel)?)$", "");
        // "ImagineDragonsVEVO" → "Imagine Dragons"
        return raw.matches("(?i).*VEVO") ? name.replaceAll("(?<=\\p{Ll})(?=\\p{Lu})", " ") : name;
    }
    private static List<String> artists(JSONObject info) {
        List<String> values = new ArrayList<>();
        JSONArray list = info.optJSONArray("artists");
        if (list != null) for (int i=0; i<list.length(); i++) if (!DownloadRules.text(list.optString(i)).isEmpty()) values.add(DownloadRules.text(list.optString(i)));
        if (values.isEmpty() && !DownloadRules.text(info.optString("artist")).isEmpty()) values.add(DownloadRules.text(info.optString("artist")));
        return values;
    }
    private static boolean structured(JSONObject info) {
        String track = DownloadRules.text(info.optString("track"));
        return !track.isEmpty() && !artists(info).isEmpty() && (version(track) || !version(clean(DownloadRules.text(info.optString("title")))));
    }
    /** Divide "Artista - Brano". Restituisce null se non è chiaro; il terzo valore dice se l'ordine è confermato. */
    private static String[] split(String title, Collection<String> knownArtists) {
        String[] parts = title.split(DASH, -1);
        String suffix = "";
        if (parts.length == 3 && version(title) && !VERSION_GROUP.matcher(parts[2]).find()) { suffix = " - " + parts[2]; parts = Arrays.copyOf(parts, 2); }
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty() || VERSION_SEGMENT.matcher(parts[1]).matches()) return null;
        String first = DownloadRules.key(takeGuests(parts[0], new ArrayList<>())), second = DownloadRules.key(withoutVersion(takeGuests(parts[1], new ArrayList<>())));
        for (String known : knownArtists) {
            String key = DownloadRules.key(known);
            if (key.isEmpty()) continue;
            if (key.equals(first)) return new String[]{parts[0], parts[1] + suffix, "sure"};
            if (key.equals(second)) return new String[]{parts[1], parts[0] + suffix, "sure"};
        }
        return new String[]{parts[0], parts[1] + suffix, ""};
    }
    private static List<String> knownArtists(JSONObject info, String selectedArtist) {
        List<String> known = new ArrayList<>(artists(info));
        if (!selectedArtist.isEmpty()) known.add(0, selectedArtist);
        known.add(channel(info));
        return known;
    }
    static JSONObject fallback(JSONObject info) throws Exception { return fallback(info, ""); }
    private static JSONObject fallback(JSONObject info, String selectedArtist) throws Exception {
        String title = clean(DownloadRules.text(info.optString("title"))), artist = "";
        boolean structured = structured(info);
        if (structured) { title = DownloadRules.text(info.optString("track")); artist = String.join("; ", artists(info)); }
        else {
            List<String> guests = new ArrayList<>();
            String[] parts = split(title, knownArtists(info, selectedArtist));
            if (parts != null) { artist = takeGuests(parts[0], guests); title = parts[1]; }
            else if (!artists(info).isEmpty()) artist = String.join("; ", artists(info));
            else if (info.optString("channel", info.optString("uploader")).matches("(?i).*\\s-\\sTopic")) artist = channel(info);
            title = withGuests(takeGuests(title, guests), guests, artist);
        }
        return new JSONObject().put("title", title.isEmpty() ? "Brano" : title).put("artist", artist)
            .put("album", structured ? DownloadRules.text(info.optString("album")) : "")
            .put("genre", structured ? DownloadRules.text(info.optString("genre")) : "");
    }
    /** Keep the chosen identity tied to its video, including after the queue is restored. */
    static JSONObject searchTrack(String url, String title, String artist) throws Exception {
        title = DownloadRules.text(title); artist = DownloadRules.text(artist);
        if (title.isEmpty() || artist.isEmpty()) throw new IllegalArgumentException("Seleziona un brano con titolo e artista prima di scaricare");
        return new JSONObject().put("url",DownloadRules.url(url,false)).put("title",title).put("artist",artist);
    }
    private static boolean selectionMatches(JSONObject info, JSONObject searchTrack) {
        if (searchTrack == null) return false;
        String id = info.optString("id");
        return id.matches("[A-Za-z0-9_-]{11}") && DownloadRules.video(id).equals(searchTrack.optString("url")) &&
            !DownloadRules.text(searchTrack.optString("title")).isEmpty() && !DownloadRules.text(searchTrack.optString("artist")).isEmpty();
    }
    private static final class Candidates {
        private final Map<String,Candidate> values = new LinkedHashMap<>();
        void add(String artist, String title, List<String> guests) {
            guests = new ArrayList<>(guests);
            artist = takeGuests(DownloadRules.text(artist), guests); title = takeGuests(DownloadRules.text(title), guests);
            put(artist, title, withGuests(title, guests, artist), guests, false);
        }
        void put(String artist, String title, String display, List<String> guests, boolean base) {
            if (DownloadRules.key(artist).isEmpty() || DownloadRules.key(title).isEmpty()) return;
            values.putIfAbsent(artist.toLowerCase(Locale.ROOT) + "\n" + title.toLowerCase(Locale.ROOT), new Candidate(artist, title, display, guests, base));
        }
        /** "A & B", "A, B", "A x B": prova anche il solo primo artista e tiene gli altri come ospiti. */
        void addMainArtists() {
            for (Candidate c : new ArrayList<>(values.values())) {
                String[] names = c.artist.split("(?i)\\s*[,;]\\s*|\\s+(?:&|x|vs\\.?|e|and)\\s+");
                if (names.length < 2) continue;
                List<String> guests = new ArrayList<>(c.guests);
                for (int i=1; i<names.length; i++) addGuest(guests, names[i]);
                add(names[0], c.title, guests);
            }
        }
        /** "GANGNAM STYLE(강남스타일)": prova anche senza la parte tra parentesi. */
        void addWithoutBrackets() {
            for (Candidate c : new ArrayList<>(values.values()))
                if (!version(c.title)) add(c.artist, c.title.replaceAll("\\s*[\\[(][^\\])]*[\\])]", ""), c.guests);
        }
        /** Dopo le letture esatte, l'originale serve solo per artista e generi: il titolo resta quello della versione. */
        void addOriginals() {
            for (Candidate c : new ArrayList<>(values.values()))
                if (version(c.title) && !DIFFERENT_SOUND.matcher(c.title).find()) put(c.artist, withoutVersion(c.title), c.display, c.guests, true);
        }
    }
    private static Collection<Candidate> candidates(JSONObject info, JSONObject selected, String selectedArtist) {
        Candidates list = new Candidates();
        List<String> none = Collections.emptyList();
        if (selected != null) {
            String artist = selected.optString("artist"), title = selected.optString("title");
            list.put(artist, title, title, none, false);
            list.add(artist, title, none);
        } else {
            List<String> names = artists(info);
            String title = clean(DownloadRules.text(info.optString("title")));
            if (structured(info)) list.add(names.get(0), clean(DownloadRules.text(info.optString("track"))), names.subList(1, names.size()));
            String[] parts = split(title, knownArtists(info, selectedArtist));
            if (parts != null) {
                list.add(parts[0], parts[1], none);
                if (parts[2].isEmpty()) list.add(parts[1], parts[0], none);
            } else {
                String[] many = title.split(DASH);
                if (many.length > 2) { list.add(many[0], many[many.length-1], none); list.add(many[0], String.join(" - ", Arrays.copyOfRange(many, 1, many.length)), none); }
                Matcher quoted = QUOTED.matcher(title);
                if (quoted.matches()) list.add(quoted.group(1), quoted.group(2), none);
                for (String separator : new String[]{"\\s*[|｜]\\s*", ":\\s+"}) {
                    String[] pair = title.split(separator);
                    if (pair.length == 2) { list.add(pair[0], pair[1], none); list.add(pair[1], pair[0], none); }
                }
                for (String known : knownArtists(info, selectedArtist)) list.add(known, title, none);
            }
        }
        list.addMainArtists();
        list.addWithoutBrackets();
        list.addOriginals();
        return list.values.values();
    }
    static Resolved resolve(JSONObject info, Source source) throws Exception {
        return resolve(info,null,source);
    }
    static Resolved resolve(JSONObject info, JSONObject searchTrack, Source source) throws Exception {
        boolean matches = selectionMatches(info,searchTrack);
        String chosenArtist = matches ? DownloadRules.text(searchTrack.optString("artist")) : "";
        // A live or remix video must not take the title of the studio track chosen in the search.
        boolean selected = matches && (!version(clean(DownloadRules.text(info.optString("title")))) || version(searchTrack.optString("title")));
        // Album/genre from the video may belong to a different recording; enrich the chosen track instead.
        JSONObject tags = selected ? new JSONObject().put("title",DownloadRules.text(searchTrack.optString("title"))).put("artist",chosenArtist).put("album","").put("genre","") : fallback(info,chosenArtist);
        String origin = selected ? "Metadati del brano selezionato" : "Metadati YouTube";
        if (source == null) return new Resolved(tags, origin + " · Last.fm non configurato", false);
        Candidate best = null; JSONObject bestTrack = null; double bestListeners = -1;
        boolean wrongDuration = false, unavailable = false;
        int tried = 0;
        for (Candidate candidate : candidates(info, selected ? tags : null, chosenArtist)) {
            if (tried++ == MAX_CANDIDATES) break;
            JSONObject track;
            try { track = source.get("track.getInfo", candidate.artist, candidate.title).optJSONObject("track"); }
            catch (Exception ignored) { unavailable = true; break; } // URL e chiave non devono finire nei messaggi.
            JSONObject owner = track == null ? null : track.optJSONObject("artist");
            if (owner == null || !DownloadRules.key(candidate.title).equals(DownloadRules.key(track.optString("name"))) || !DownloadRules.key(candidate.artist).equals(DownloadRules.key(owner.optString("name")))) continue;
            double seconds = track.optDouble("duration",0) / 1000, duration = info.optDouble("duration",0);
            // I video ufficiali hanno spesso intro e scene: possono durare di più, non di meno.
            if (!candidate.base && seconds > 0 && duration > 0 && (seconds-duration > 15 || duration-seconds > 120)) { wrongDuration = true; continue; }
            double listeners = track.has("listeners") ? track.optDouble("listeners",0) : TRUSTED_LISTENERS;
            // Last.fm contiene anche letture sbagliate inviate dagli utenti, ma con pochi ascoltatori.
            if (listeners > bestListeners) { best = candidate; bestTrack = track; bestListeners = listeners; }
            if (listeners >= TRUSTED_LISTENERS) break;
        }
        if (best == null && !unavailable && tags.optString("genre").isEmpty() && artistGenres(info, tags, chosenArtist, source))
            return new Resolved(tags, origin + " · brano non confermato, generi dell'artista", false);
        if (best == null) return new Resolved(tags, unavailable ? selected ? "Last.fm non disponibile · mantenuti titolo e artista selezionati" : "Last.fm non disponibile · mantenuti i metadati YouTube"
            : origin + (wrongDuration ? " · durata Last.fm diversa" : " · nessuna corrispondenza sicura su Last.fm"), false);
        String artist = DownloadRules.text(bestTrack.getJSONObject("artist").optString("name"));
        tags.put("artist",artist).put("title",best.base ? best.display : withGuests(DownloadRules.text(bestTrack.optString("name")),best.guests,artist));
        JSONObject album = bestTrack.optJSONObject("album");
        if (best.base) tags.put("album","");
        else if (album != null && !DownloadRules.text(album.optString("title")).isEmpty()) tags.put("album",DownloadRules.text(album.optString("title")));
        LinkedHashMap<String,String> genres = new LinkedHashMap<>(), others = new LinkedHashMap<>();
        String note = "Metadati Last.fm";
        collect(bestTrack.optJSONObject("toptags"), genres, others);
        try {
            String scope = genres.isEmpty() ? "artist" : "track";
            JSONObject extra = source.get(scope + ".getTopTags", best.artist, best.title).optJSONObject("toptags");
            JSONObject owner = extra == null ? null : extra.optJSONObject("@attr");
            boolean sameOwner = owner == null || ((!owner.has("artist") || DownloadRules.key(owner.optString("artist")).equals(DownloadRules.key(best.artist))) &&
                (!owner.has("track") || DownloadRules.key(owner.optString("track")).equals(DownloadRules.key(best.title))));
            if (sameOwner) collect(extra, genres, others);
        } catch (Exception ignored) { note = "Metadati Last.fm · alcuni tag non disponibili"; }
        if (!genres.isEmpty()) tags.put("genre",String.join("; ",genres.values()));
        if (!others.isEmpty()) tags.put("tags",String.join("; ",others.values()));
        return new Resolved(tags,note,true);
    }
    /** Brano sconosciuto a Last.fm: usa i generi dell'artista, se è chiaro chi sia. Il brano resta da controllare. */
    private static boolean artistGenres(JSONObject info, JSONObject tags, String chosenArtist, Source source) {
        String artist = tags.optString("artist").split(";")[0].trim(), title = tags.optString("title");
        if (DownloadRules.key(artist).isEmpty() || DIFFERENT_SOUND.matcher(title).find()) return false;
        boolean sure = structured(info);
        for (String known : knownArtists(info, chosenArtist)) if (DownloadRules.key(known).equals(DownloadRules.key(artist))) sure = true;
        try {
            LinkedHashMap<String,String> genres = new LinkedHashMap<>(), others = new LinkedHashMap<>();
            artistTags(artist, title, genres, others, source);
            String main = artist.split("(?i)\\s*,\\s*|\\s+(?:&|x|vs\\.?|e|and)\\s+")[0];
            if (genres.isEmpty() && !main.equals(artist)) artistTags(main, title, genres, others, source);
            if (genres.isEmpty()) return false;
            if (!sure) {
                // "Brano - Artista"? Se anche il titolo è un artista con dei generi, non si può scegliere.
                LinkedHashMap<String,String> reversed = new LinkedHashMap<>();
                artistTags(takeGuests(withoutVersion(title), new ArrayList<>()), artist, reversed, new LinkedHashMap<>(), source);
                if (!reversed.isEmpty()) return false;
            }
            tags.put("genre",String.join("; ",genres.values()));
            if (!others.isEmpty()) tags.put("tags",String.join("; ",others.values()));
            return true;
        } catch (Exception ignored) { return false; }
    }
    private static void artistTags(String artist, String title, LinkedHashMap<String,String> genres, LinkedHashMap<String,String> others, Source source) throws Exception {
        JSONObject found = source.get("artist.getTopTags", artist, title).optJSONObject("toptags");
        JSONObject owner = found == null ? null : found.optJSONObject("@attr");
        if (owner != null && owner.has("artist") && !DownloadRules.key(owner.optString("artist")).equals(DownloadRules.key(artist))) return;
        collect(found, genres, others);
    }
    /** Nessun tag va perso: quelli che non sono generi restano nel campo separato "tags". */
    private static void collect(JSONObject container, LinkedHashMap<String,String> genres, LinkedHashMap<String,String> others) {
        if (container == null) return;
        Object raw = container.opt("tag");
        JSONArray values = raw instanceof JSONArray ? (JSONArray)raw : raw instanceof JSONObject ? new JSONArray().put(raw) : new JSONArray();
        for (int i=0; i<values.length(); i++) {
            JSONObject value=values.optJSONObject(i);
            String name=DownloadRules.text(value == null ? values.optString(i) : value.optString("name"));
            if (name.isEmpty()) continue;
            if (GenreRules.isGenre(name)) genres.putIfAbsent(GenreRules.key(name),name);
            else others.putIfAbsent(name.toLowerCase(Locale.ROOT),name);
        }
    }
    /** One client per queue: bounded cache and rate limiting, never saved to disk. */
    public static final class Client {
        private final Map<String,JSONObject> cache = new LinkedHashMap<>();
        private long nextRequest, retryAfter;
        public Resolved enrich(JSONObject info, JSONObject searchTrack, String apiKey, DownloadBackend.Cancellation cancellation) throws Exception {
            long deadline = System.nanoTime() + 12_000_000_000L;
            return resolve(info, searchTrack, apiKey.isEmpty() ? null : (method,artist,title) -> {
                cancellation.check();
                String key = method + "\n" + artist + "\n" + title;
                if (cache.containsKey(key)) return cache.get(key);
                long now = System.currentTimeMillis();
                if (now < retryAfter) throw new IOException();
                if (nextRequest > now) Thread.sleep(Math.min(300,nextRequest-now));
                cancellation.check();
                if (System.nanoTime() >= deadline) throw new IOException();
                String query = "method=" + method + "&format=json&autocorrect=0&api_key=" + encode(apiKey) + "&artist=" + encode(artist);
                if (!method.startsWith("artist.")) query += "&track=" + encode(title);
                HttpURLConnection connection = (HttpURLConnection)new URL("https://ws.audioscrobbler.com/2.0/?" + query).openConnection();
                connection.setConnectTimeout(4000); connection.setReadTimeout(4000); connection.setInstanceFollowRedirects(false);
                nextRequest = System.currentTimeMillis() + 300;
                try {
                    int status=connection.getResponseCode();
                    if (status==429 || status==503) { retryAfter=System.currentTimeMillis()+60_000; throw new IOException(); }
                    // 400/404 possono contenere "brano non trovato", che non è un guasto.
                    if (status!=200 && status!=400 && status!=404) throw new IOException();
                    ByteArrayOutputStream out=new ByteArrayOutputStream();
                    InputStream body=status==200?connection.getInputStream():connection.getErrorStream();
                    if (body==null) throw new IOException();
                    try(InputStream in=body) {
                        byte[] buffer=new byte[8192]; int n;
                        while((n=in.read(buffer))!=-1) {
                            cancellation.check();
                            if (out.size()+n>2*1024*1024 || System.nanoTime()>=deadline) throw new IOException();
                            out.write(buffer,0,n);
                        }
                    }
                    JSONObject json=new JSONObject(out.toString("UTF-8"));
                    if (json.optInt("error")==6) json=new JSONObject(); // Brano non trovato: prova la lettura successiva.
                    else if (status!=200) throw new IOException();
                    if (json.has("error")) { if (json.optInt("error")==29) retryAfter=System.currentTimeMillis()+60_000; throw new IOException(); }
                    if(cache.size()>=200) cache.remove(cache.keySet().iterator().next());
                    cache.put(key,json);return json;
                } finally { connection.disconnect(); }
            });
        }
        private static String encode(String value) throws Exception { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()); }
    }
}
