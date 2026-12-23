package it.onda.player;

import java.text.Normalizer;
import java.util.*;

/** Separa i generi musicali dagli altri tag di Last.fm ("seen live", "favourites", "2010s"…). */
public final class GenreRules {
    private GenreRules() {}
    /** Parole che da sole indicano un genere. */
    private static final Set<String> GENRES = words(
        "rock pop metal punk jazz blues soul funk disco house techno trance dubstep trap rap hiphop rnb reggae reggaeton dancehall ska dub " +
        "folk country bluegrass americana gospel classical opera baroque ambient electronic electronica electro edm idm dance drumandbass jungle " +
        "grime drill garage hardcore hardstyle emo screamo grunge shoegaze dreampop newwave nowave synthpop synthwave vaporwave chillwave darkwave coldwave " +
        "industrial noise drone experimental avantgarde gothic goth indie alternative indietronica singersongwriter cantautore cantautorato lofi chillout chillhop downtempo triphop " +
        "latin salsa bachata merengue cumbia samba bossanova tango flamenco fado afrobeat afrobeats afropop amapiano soca calypso kpop jpop cpop jrock krock citypop " +
        "metalcore deathcore grindcore djent sludge doom thrash britpop postpunk postrock posthardcore psychedelia psychobilly rockabilly swing bebop bigband " +
        "soundtrack hyperpop phonk eurodance eurobeat italodance italodisco krautrock mathrock newage worldmusic celtic neapolitan neomelodico tarantella pizzica " +
        "breakbeat breakcore glitch bigbeat acidjazz nujazz neosoul motown doowop stoner surf powerpop electropop electroclash electroswing " +
        "hardrock softrock deathmetal blackmetal numetal poprock folkrock indierock indiepop minimal chanson schlager mpb choro forro zouk kizomba rai kuduro musical");
    /** Parole ammesse solo accanto a un genere: "classic rock", "italian pop", "80s disco". */
    private static final Set<String> MODIFIERS = words(
        "classic alternative progressive prog psychedelic hard soft heavy melodic symphonic technical death black doom power speed glam art math post nu neo new old school oldschool " +
        "acid deep tech tropical future bass big beat bedroom dream chamber baroque acoustic electric vocal smooth cool free modern contemporary traditional roots southern west east coast " +
        "underground conscious gangsta political alt garage space desert viking pagan christian latin street teen adult orchestral instrumental dark cloud emo sad pop minimal " +
        "italian italo italiano italiana italiani american british uk us english irish scottish french german spanish portuguese brazilian mexican cuban jamaican african nigerian korean japanese chinese " +
        "swedish norwegian finnish danish icelandic russian polish greek turkish arabic indian australian canadian european euro latino and n music musica");
    private static final String[][] PHRASES = {
        {"hip hop","hiphop"},{"r and b","rnb"},{"r n b","rnb"},{"r b","rnb"},{"rhythm and blues","rnb"},{"drum and bass","drumandbass"},{"drum n bass","drumandbass"},{"drum bass","drumandbass"},{"dnb","drumandbass"},
        {"new wave","newwave"},{"no wave","nowave"},{"dark wave","darkwave"},{"cold wave","coldwave"},{"dream pop","dreampop"},{"synth pop","synthpop"},{"synth wave","synthwave"},{"singer songwriter","singersongwriter"},
        {"lo fi","lofi"},{"chill out","chillout"},{"trip hop","triphop"},{"bossa nova","bossanova"},{"k pop","kpop"},{"j pop","jpop"},{"c pop","cpop"},{"j rock","jrock"},{"k rock","krock"},{"city pop","citypop"},
        {"post punk","postpunk"},{"post rock","postrock"},{"post hardcore","posthardcore"},{"avant garde","avantgarde"},{"big band","bigband"},{"math rock","mathrock"},{"new age","newage"},{"world music","worldmusic"},
        {"break beat","breakbeat"},{"big beat","bigbeat"},{"neo soul","neosoul"},{"doo wop","doowop"},{"electro pop","electropop"},{"hard rock","hardrock"},{"soft rock","softrock"},{"nu metal","numetal"},
        {"death metal","deathmetal"},{"black metal","blackmetal"},{"pop rock","poprock"},{"folk rock","folkrock"},{"indie rock","indierock"},{"indie pop","indiepop"},{"power pop","powerpop"},
        {"italo disco","italodisco"},{"italo dance","italodance"},{"acid jazz","acidjazz"},{"nu jazz","nujazz"},{"canzone d autore","cantautorato"},{"electro swing","electroswing"}
    };
    private static Set<String> words(String value) { return new HashSet<>(Arrays.asList(value.split(" "))); }
    private static String canonical(String tag) {
        String value = " " + Normalizer.normalize(DownloadRules.text(tag), Normalizer.Form.NFKD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
        for (String[] phrase : PHRASES) value = value.replace(" " + phrase[0] + " ", " " + phrase[1] + " ");
        return value.trim();
    }
    public static boolean isGenre(String tag) {
        boolean found = false;
        for (String word : canonical(tag).split(" ")) {
            if (GENRES.contains(word)) found = true;
            else if (!MODIFIERS.contains(word) && !word.matches("(?:19|20)?\\d0s")) return false;
        }
        return found;
    }
    /** "Hip-Hop", "hip hop" e "HipHop" sono lo stesso genere. */
    public static String key(String tag) { return canonical(tag).replace(" ", ""); }
}
