package dev.yuvaan.carhome;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// What a spoken line asks for. English and Hinglish: "navigate to India Gate",
// "India Gate le chalo", "play Arijit Singh", "Arijit ke gaane bajao", "next".
final class VoiceCommand {
    enum Kind { OPEN, NAVIGATE, PLAY_MUSIC, PLAY_VIDEO, NEXT, PREVIOUS, PAUSE, RESUME, FUEL, SEARCH,
        HOME, PUMP, KIDS, KIDS_OFF, MAP, LIGHT_ON, LIGHT_OFF, LOUDER, SOFTER }

    final Kind kind;
    final String query;

    private VoiceCommand(Kind kind, String query) {
        this.kind = kind;
        this.query = query;
    }

    // What the box understands by itself, word for word (see Ears).
    private static final Map<String, Kind> OFFLINE = new LinkedHashMap<>();

    private static void offline(Kind k, String... phrases) {
        for (String p : phrases) OFFLINE.put(p, k);
    }

    static {
        offline(Kind.RESUME, "गाना बजाओ", "गाना चलाओ", "गाना लगाओ", "गाने बजाओ");
        offline(Kind.NEXT, "अगला गाना", "अगला गाना लगाओ", "अगला गाना बजाओ", "गाना बदलो");
        offline(Kind.PREVIOUS, "पिछला गाना", "पिछला गाना लगाओ");
        offline(Kind.PAUSE, "गाना बंद करो", "गाना रोको");
        offline(Kind.HOME, "घर चलो", "घर ले चलो");
        offline(Kind.PUMP, "पेट्रोल पंप दिखाओ", "पेट्रोल पंप चलो", "पेट्रोल पंप ले चलो", "डीजल पंप दिखाओ");
        // "मोड चालू करो": in noise the first word gets lost, and no other mode exists.
        offline(Kind.KIDS, "किड्स मोड चालू करो", "किड्स मोड लगाओ", "बच्चों वाला मोड लगाओ", "मोड चालू करो");
        offline(Kind.KIDS_OFF, "किड्स मोड बंद करो", "मोड बंद करो");
        offline(Kind.MAP, "मैप खोलो", "नक्शा खोलो");
        offline(Kind.LIGHT_ON, "लाइट जलाओ", "लाइट चालू करो");
        offline(Kind.LIGHT_OFF, "लाइट बंद करो", "लाइट बुझाओ");
        offline(Kind.LOUDER, "आवाज़ बढ़ाओ", "आवाज़ तेज़ करो");
        offline(Kind.SOFTER, "आवाज़ कम करो", "आवाज़ धीमी करो");
    }

    static Collection<String> offlinePhrases() {
        return OFFLINE.keySet();
    }

    // null when it isn't exactly one of the phrases above.
    static VoiceCommand offline(String heard) {
        Kind k = OFFLINE.get(heard);
        return k == null ? null : new VoiceCommand(k, null);
    }

    private static final Pattern NAV_EN = Pattern.compile(
            "^(?:navigate|navigation|directions?|route|take me|drive|go|chalo|le chalo)(?: me)?(?: to| towards| for)? (.+)$");
    private static final Pattern NAV_HI = Pattern.compile(
            "^(.+?) (?:le chalo|chalo|jana hai|ka rasta(?: batao| dikhao)?|ki direction|navigate karo)$");
    private static final Pattern OPEN = Pattern.compile("^(?:open|launch) (.+?)(?: app)?$|^(.+?)(?: app)? (?:kholo|khol do|open karo)$");
    private static final Pattern PLAY_EN = Pattern.compile("^(?:play|put on|start) (.+)$");
    private static final Pattern PLAY_HI = Pattern.compile("^(.+?) (?:bajao|chalao|lagao|sunao|play karo)$");
    private static final Pattern FUEL = Pattern.compile(
            "^(?:₹ ?|rs ?)?(\\d{2,5}) ?(?:₹|rs|rupees?|rupaye|rupay|rupye)? ?(?:ka|ke|ki|worth of)? ?(?:petrol|diesel|fuel|tel)\\b.*$");
    private static final Pattern VIDEO = Pattern.compile(
            "^(?:(?:play|put on|start|show) (.+)|(.+?) (?:bajao|chalao|lagao|sunao|dikhao|play karo))$");
    private static final Pattern ON_VIDEO = Pattern.compile("^(.+?) (?:on|in|par|pe) youtube$");
    private static final Pattern ON_MUSIC = Pattern.compile("^(.+?) (?:on|in|par|pe) (?:youtube music|yt music|you tube music|spotify)$");

    static VoiceCommand parse(String spoken) {
        String s = spoken == null ? "" : spoken.toLowerCase(Locale.ROOT)
                .replaceAll("[.,!?]", " ").replaceAll("^(?:ok google|hey google|please) ", "")
                .replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return new VoiceCommand(Kind.SEARCH, "");

        switch (s) {
            case "next": case "next song": case "skip": case "agla gana": case "agla gaana": case "next gaana":
                return new VoiceCommand(Kind.NEXT, null);
            case "previous": case "previous song": case "back": case "pichla gana": case "pichla gaana":
                return new VoiceCommand(Kind.PREVIOUS, null);
            case "pause": case "stop": case "stop music": case "pause music": case "band karo": case "gaana band karo": case "gana band karo":
                return new VoiceCommand(Kind.PAUSE, null);
            case "resume": case "play": case "continue": case "play music": case "gaana chalao": case "gana chalao":
                return new VoiceCommand(Kind.RESUME, null);
            case "ghar chalo": case "ghar le chalo": case "take me home": case "go home": case "navigate home": case "navigate to home":
                return new VoiceCommand(Kind.HOME, null);
            case "petrol pump": case "petrol pump dikhao": case "petrol pump chalo": case "petrol pump le chalo": case "nearest petrol pump":
                return new VoiceCommand(Kind.PUMP, null);
            case "kids mode": case "kids mode on": case "kids mode chalu karo": case "kids mode lagao":
                return new VoiceCommand(Kind.KIDS, null);
            case "exit kids mode": case "kids mode off": case "kids mode band karo":
                return new VoiceCommand(Kind.KIDS_OFF, null);
            case "light jalao": case "light chalu karo": case "lights on": case "light on":
                return new VoiceCommand(Kind.LIGHT_ON, null);
            case "light band karo": case "light bujhao": case "lights off": case "light off":
                return new VoiceCommand(Kind.LIGHT_OFF, null);
            case "awaaz badhao": case "awaz badhao": case "aawaz badhao": case "volume up": case "volume badhao":
                return new VoiceCommand(Kind.LOUDER, null);
            case "awaaz kam karo": case "awaz kam karo": case "aawaz kam karo": case "volume down": case "volume kam karo":
                return new VoiceCommand(Kind.SOFTER, null);
        }

        // "2000 ka petrol dala", "1,500 rupees diesel full tank": query is the amount.
        Matcher f = FUEL.matcher(s.replaceAll("(?<=\\d) (?=\\d{3}\\b)", ""));
        if (f.matches()) return new VoiceCommand(Kind.FUEL, f.group(1));

        Matcher o = OPEN.matcher(s);
        if (o.matches()) return new VoiceCommand(Kind.OPEN, (o.group(1) != null ? o.group(1) : o.group(2)).trim());

        s = s.replaceAll("\\b(youtube|you tube|spotify|music) pay\\b", "$1 pe"); // how Google hears "pe"
        // "youtube pe peppa pig lagao", "peppa pig youtube pe chalao", "cartoon dikhao"
        boolean youtube = s.matches(".*\\byou ?tube\\b.*") && !s.matches(".*\\b(?:you ?tube|yt) music\\b.*");
        String bare = s.replaceAll("\\b(?:on|in|par|pe|me) you ?tube\\b|\\byou ?tube (?:on|par|pe|me)\\b|\\byou ?tube\\b", " ")
                .replaceAll("\\s+", " ").trim();
        Matcher v = VIDEO.matcher(bare);
        if (v.matches() && (youtube || bare.matches(".*\\b(?:cartoons?|videos?|rhymes?|poems?)\\b.*"))) {
            return new VoiceCommand(Kind.PLAY_VIDEO, (v.group(1) != null ? v.group(1) : v.group(2)).trim());
        }

        Matcher m;
        if ((m = NAV_EN.matcher(s)).matches() || (m = NAV_HI.matcher(s)).matches()) {
            return new VoiceCommand(Kind.NAVIGATE, m.group(1).trim());
        }
        if ((m = PLAY_EN.matcher(s)).matches() || (m = PLAY_HI.matcher(s)).matches()) {
            String q = m.group(1).trim();
            Matcher on;
            if ((on = ON_MUSIC.matcher(q)).matches()) return new VoiceCommand(Kind.PLAY_MUSIC, songs(on.group(1)));
            if ((on = ON_VIDEO.matcher(q)).matches()) return new VoiceCommand(Kind.PLAY_VIDEO, on.group(1).trim());
            return new VoiceCommand(Kind.PLAY_MUSIC, songs(q));
        }
        return new VoiceCommand(Kind.SEARCH, spoken.trim());
    }

    // "arijit ke gaane" -> "arijit songs", which finds a playlist where "arijit"
    // or "happy" alone finds one song; "kesariya gaana" -> "kesariya".
    private static String songs(String q) {
        String t = q.replaceAll(" (?:(?:ke|ka|ki) )?(?:gaane|gane|songs)$", " songs")
                .replaceAll(" (?:(?:ke|ka|ki) )?(?:song|gaana|gana)$", "").trim();
        return t.isEmpty() ? q.trim() : t;
    }

    @Override
    public String toString() {
        return kind + (query == null ? "" : " [" + query + "]");
    }
}
