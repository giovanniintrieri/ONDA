package it.onda.player;

import org.json.*;
import org.junit.Test;
import java.io.IOException;
import java.util.*;
import static org.junit.Assert.*;

public class DownloadMetadataTest {
    private JSONObject video() throws Exception {return new JSONObject().put("title","Artist - Song (Official Music Video)").put("duration",180);}
    private JSONObject match() throws Exception {return new JSONObject("{\"track\":{\"name\":\"Song\",\"artist\":{\"name\":\"Artist\"},\"duration\":\"180000\",\"album\":{\"title\":\"Album\"},\"toptags\":{\"tag\":[{\"name\":\"Rock\"},{\"name\":\"Italian\"}]}}}");}
    @Test public void noKeyKeepsYoutubeAndCleansOnlyDecorations() throws Exception {
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(video(),null);
        assertEquals("Song",result.tags.getString("title"));assertEquals("Artist",result.tags.getString("artist"));
    }
    @Test public void structuredFieldsWin() throws Exception {
        JSONObject info=video().put("track","Title").put("artists",new JSONArray().put("One").put("Two")).put("album","Album").put("genre","Rock");
        JSONObject tags=DownloadMetadata.fallback(info);
        assertEquals("Title",tags.getString("title"));assertEquals("One; Two",tags.getString("artist"));assertEquals("Album",tags.getString("album"));
    }
    @Test public void uploaderCanChooseOrientationButCannotInventArtist() throws Exception {
        JSONObject reversed=new JSONObject().put("title","Song - Artist").put("channel","Artist - Topic");
        assertEquals("Song",DownloadMetadata.fallback(reversed).getString("title"));
        assertEquals("Artist",DownloadMetadata.fallback(reversed).getString("artist"));
        assertEquals("",DownloadMetadata.fallback(new JSONObject().put("title","Song").put("channel","Label")).getString("artist"));
    }
    @Test public void specialVersionsNeverBecomeTheStudioVersion() throws Exception {
        for(String suffix:new String[]{" (Live)"," (Remix)"," - Acoustic"," (Sped Up)"," (Remastered 2024)"}) {
            JSONObject info=video().put("title","Artist - Song"+suffix);
            DownloadMetadata.Resolved result=DownloadMetadata.resolve(info,(m,a,t)->m.equals("track.getInfo")?match():new JSONObject());
            assertEquals("Song"+suffix,result.tags.getString("title"));assertEquals("Artist",result.tags.getString("artist"));
            assertEquals("",result.tags.getString("album"));
            boolean remix=suffix.contains("Remix")||suffix.contains("Sped");
            assertEquals(suffix,remix?"":"Rock",result.tags.getString("genre"));
        }
    }
    @Test public void allTagsAreKeptDeduplicatedAndSemicolonSeparated() throws Exception {
        List<String> calls=new ArrayList<>();
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(video(),(method,artist,title)->{
            calls.add(method);
            return method.equals("track.getInfo")?match():new JSONObject("{\"toptags\":{\"@attr\":{\"artist\":\"Artist\",\"track\":\"Song\"},\"tag\":[{\"name\":\"rock\"},{\"name\":\"Favourites\"},{\"name\":\"1990s\"}]}}");
        });
        assertEquals(Arrays.asList("track.getInfo","track.getTopTags"),calls);
        assertEquals("Rock",result.tags.getString("genre"));assertEquals("Italian; Favourites; 1990s",result.tags.getString("tags"));assertEquals("Album",result.tags.getString("album"));
    }
    @Test public void artistTagsAreFallbackWhenTrackHasNone() throws Exception {
        List<String> calls=new ArrayList<>();
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(video(),(method,artist,title)->{
            calls.add(method);
            if(method.equals("track.getInfo")){JSONObject result1=match();result1.getJSONObject("track").remove("toptags");return result1;}
            return new JSONObject("{\"toptags\":{\"tag\":{\"name\":\"Pop\"}}}");
        });
        assertEquals("artist.getTopTags",calls.get(1));assertEquals("Pop",result.tags.getString("genre"));
    }
    @Test public void wrongOwnerAndDurationCannotOverwriteMetadata() throws Exception {
        for(String field:new String[]{"name","artist","duration"}) {
            DownloadMetadata.Resolved result=DownloadMetadata.resolve(video(),(method,artist,title)->{
                JSONObject response=match();JSONObject track=response.getJSONObject("track");
                track.put(field,field.equals("artist")?new JSONObject().put("name","Other"):field.equals("duration")?"240000":"Other");return response;
            });
            assertEquals("",result.tags.getString("album"));assertEquals("Song",result.tags.getString("title"));
        }
    }
    @Test public void foreignTagResponseIsIgnored() throws Exception {
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(video(),(method,artist,title)->method.equals("track.getInfo")?match():new JSONObject("{\"toptags\":{\"@attr\":{\"artist\":\"Other\"},\"tag\":[{\"name\":\"Wrong\"}]}}"));
        assertEquals("Rock",result.tags.getString("genre"));assertEquals("Italian",result.tags.getString("tags"));
    }
    @Test public void networkFailureStillReturnsUsableMetadata() throws Exception {
        DownloadMetadata.Resolved first=DownloadMetadata.resolve(video(),(m,a,t)->{throw new IOException("upstream URL with key");});
        assertEquals("Song",first.tags.getString("title"));assertFalse(first.note.contains("key"));
        DownloadMetadata.Resolved second=DownloadMetadata.resolve(video(),(m,a,t)->{if(m.equals("track.getInfo"))return match();throw new IOException();});
        assertEquals("Album",second.tags.getString("album"));assertEquals("Rock",second.tags.getString("genre"));
    }
    private JSONObject glueVideo() throws Exception {
        return new JSONObject().put("id","GlueSong123").put("title","Glue Song - Beabadoobee ORIGINAL VERSION").put("channel","Music channel").put("duration",180);
    }
    private JSONObject glueSelection() throws Exception {
        return DownloadMetadata.searchTrack("https://youtu.be/GlueSong123?t=10","the glue song","beabadoobee");
    }
    @Test public void selectedIdentityFixesReversedVideoAndDrivesEveryLastFmRequest() throws Exception {
        JSONObject info=glueVideo();
        assertEquals("Beabadoobee",DownloadMetadata.fallback(info).getString("title"));
        assertEquals("Glue Song",DownloadMetadata.fallback(info).getString("artist"));
        List<String> calls=new ArrayList<>();
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(info,glueSelection(),(method,artist,title)->{
            assertEquals("beabadoobee",artist);assertEquals("the glue song",title);calls.add(method);
            if(method.equals("track.getInfo")) {
                JSONObject response=match();
                response.getJSONObject("track").put("name",title).put("artist",new JSONObject().put("name",artist));
                return response;
            }
            return new JSONObject().put("toptags",new JSONObject().put("tag",new JSONArray().put(new JSONObject().put("name","rock")).put(new JSONObject().put("name","Indie"))));
        });
        assertEquals(Arrays.asList("track.getInfo","track.getTopTags"),calls);
        assertEquals("the glue song",result.tags.getString("title"));assertEquals("beabadoobee",result.tags.getString("artist"));
        assertEquals("the glue song.mp3",DownloadRules.filename(result.tags.getString("title")));
        assertEquals("Album",result.tags.getString("album"));assertEquals("Rock; Indie",result.tags.getString("genre"));
    }
    @Test public void restoredSelectionSurvivesMissingKeyAndNetworkFailure() throws Exception {
        JSONObject restored=new JSONObject(new JSONObject().put("searchTrack",glueSelection()).toString()).getJSONObject("searchTrack");
        DownloadMetadata.Source unavailable=(m,a,t)->{throw new IOException("upstream URL with key");};
        for(DownloadMetadata.Source source:new DownloadMetadata.Source[]{null,unavailable}) {
            DownloadMetadata.Resolved result=DownloadMetadata.resolve(glueVideo(),restored,source);
            assertEquals("the glue song",result.tags.getString("title"));assertEquals("beabadoobee",result.tags.getString("artist"));
            assertEquals("",result.tags.getString("album"));assertEquals("",result.tags.getString("genre"));
            assertFalse(result.note.contains("key"));assertFalse(result.note.contains("YouTube"));
        }
    }
    @Test public void selectedIdentityDoesNotInheritUnrelatedStructuredTags() throws Exception {
        JSONObject info=glueVideo().put("track","Wrong title").put("artists",new JSONArray().put("Wrong artist")).put("album","Wrong album").put("genre","Wrong genre");
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(info,glueSelection(),null);
        assertEquals("the glue song",result.tags.getString("title"));assertEquals("beabadoobee",result.tags.getString("artist"));
        assertEquals("",result.tags.getString("album"));assertEquals("",result.tags.getString("genre"));
    }
    @Test public void selectionCannotLeakToAnotherVideoOrReplaceSpecialVersions() throws Exception {
        JSONObject other=video().put("id","OtherSong12");
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(other,glueSelection(),null);
        assertEquals("Song",result.tags.getString("title"));assertEquals("Artist",result.tags.getString("artist"));
        for(String suffix:new String[]{" (Live)"," (Remix)"," (Cover)"," (Sped Up)"}) {
            JSONObject special=glueVideo().put("title","beabadoobee - Glue Song"+suffix);
            result=DownloadMetadata.resolve(special,glueSelection(),(m,a,t)->new JSONObject());
            assertTrue(result.tags.getString("title").endsWith(suffix));
        }
    }
    @Test public void selectionStillRejectsWrongLastFmIdentityAndDuration() throws Exception {
        JSONObject selected=DownloadMetadata.searchTrack("https://youtu.be/GlueSong123","Song","Artist");
        for(String field:new String[]{"name","artist","duration"}) {
            DownloadMetadata.Resolved result=DownloadMetadata.resolve(glueVideo(),selected,(method,artist,title)->{
                if(!method.equals("track.getInfo"))return new JSONObject();
                JSONObject response=match();
                response.getJSONObject("track").put(field,field.equals("artist")?new JSONObject().put("name","Other"):field.equals("duration")?"240000":"Other");
                return response;
            });
            assertEquals("Song",result.tags.getString("title"));assertEquals("Artist",result.tags.getString("artist"));
            assertEquals("",result.tags.getString("album"));assertEquals("",result.tags.getString("genre"));
        }
    }
    @Test public void incompleteSelectionCannotOverwriteVideoMetadata() throws Exception {
        JSONObject selected=glueSelection();selected.remove("artist");
        assertEquals("Glue Song",DownloadMetadata.resolve(glueVideo(),selected,null).tags.getString("artist"));
        for(String field:new String[]{"title","artist"}) {
            try {
                DownloadMetadata.searchTrack("https://youtu.be/GlueSong123",field.equals("title")?" \n ":"Song",field.equals("artist")?" \t ":"Artist");
                fail("Both title and artist must be present");
            }catch(IllegalArgumentException expected){}
        }
    }

    /** Last.fm simulato: conosce solo i brani indicati come "Artista|Brano|ascoltatori|secondi". */
    private DownloadMetadata.Source catalog(String... songs) {
        return (method,artist,title)->{
            if(!method.equals("track.getInfo"))return new JSONObject();
            for(String song:songs) {
                String[] p=song.split("\\|");
                if(DownloadRules.key(p[0]).equals(DownloadRules.key(artist))&&DownloadRules.key(p[1]).equals(DownloadRules.key(title)))
                    return new JSONObject().put("track",new JSONObject().put("name",p[1]).put("artist",new JSONObject().put("name",p[0])).put("listeners",p[2])
                        .put("duration",Integer.parseInt(p[3])*1000).put("album",new JSONObject().put("title","Album"))
                        .put("toptags",new JSONObject().put("tag",new JSONArray().put(new JSONObject().put("name","pop")).put(new JSONObject().put("name","seen live")))));
            }
            return new JSONObject();
        };
    }
    private void check(String video,String channel,String title,String artist,boolean verified,String... songs) throws Exception {
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(new JSONObject().put("title",video).put("channel",channel).put("duration",200),catalog(songs));
        assertEquals(video,title,result.tags.getString("title"));assertEquals(video,artist,result.tags.getString("artist"));assertEquals(video,verified,result.verified);
        assertEquals(video,verified?"pop":"",result.tags.getString("genre"));
    }
    @Test public void commonYoutubeTitlesAreRecognized() throws Exception {
        String song="Artista|Brano|50000|200";
        check("Artista - Brano (Official Video) ft. Ospite","x","Brano (feat. Ospite)","Artista",true,song);
        check("Artista feat. Ospite - Brano","x","Brano (feat. Ospite)","Artista",true,song);
        check("Artista & Ospite - Brano [Official Visualizer]","x","Brano (feat. Ospite)","Artista",true,song);
        check("Artista - Brano (prod. Tizio)","x","Brano","Artista",true,song);
        check("Artista - Brano | Testo","x","Brano","Artista",true,song);
        check("Artista: Brano","x","Brano","Artista",true,song);
        check("Artista \"Brano\" (Official Video)","x","Brano","Artista",true,song);
        check("Brano - Artista ORIGINAL VERSION","x","Brano","Artista",true,song);
        check("Brano","ArtistaVEVO","Brano","Artista",true,song);
        check("Believer","ImagineDragonsVEVO","Believer","Imagine Dragons",true,"Imagine Dragons|Believer|900000|204");
        check("Måneskin - ZITTI E BUONI (Official Video – Sanremo 2021)","ManeskinVEVO","ZITTI E BUONI","Måneskin",true,"Måneskin|ZITTI E BUONI|900000|195");
        check("PSY - GANGNAM STYLE(강남스타일) M/V","officialpsy","Gangnam Style","PSY",true,"PSY|Gangnam Style|900000|200");
        check("Simon & Garfunkel - The Boxer","x","The Boxer","Simon & Garfunkel",true,"Simon & Garfunkel|The Boxer|900000|200");
    }
    @Test public void popularReadingBeatsWrongUserSubmissions() throws Exception {
        check("Glue Song - Beabadoobee ORIGINAL VERSION","Music","Glue Song","beabadoobee",true,"Glue Song|Beabadoobee|12|200","beabadoobee|Glue Song|800000|200");
        check("Artista - Brano","x","Brano","Artista",true,"Artista|Brano|90|200");
    }
    @Test public void titlesContainingVersionWordsAreNotVersions() throws Exception {
        check("Oasis - Live Forever","x","Live Forever","Oasis",true,"Oasis|Live Forever|900000|200");
        check("Artista - Cover Me","x","Cover Me","Artista",true,"Artista|Cover Me|5000|200");
        check("Artista - Brano - Live at Wembley","x","Brano - Live at Wembley","Artista",true,"Artista|Brano|5000|200");
        check("Artista - Brano live at Wembley","x","Brano live at Wembley","Artista",true,"Artista|Brano|5000|200");
    }
    @Test public void unknownSongsAreKeptAndMarkedUnverified() throws Exception {
        check("Artista - Brano","x","Brano","Artista",false);
        check("Video qualunque","Canale","Video qualunque","",false);
        check("(Official Video)","Canale","(Official Video)","",false);
    }
    @Test public void musicVideosMayBeLongerButNotShorter() throws Exception {
        check("Artista - Brano","x","Brano","Artista",true,"Artista|Brano|5000|120");
        check("Artista - Brano","x","Brano","Artista",false,"Artista|Brano|5000|230");
        check("Artista - Brano","x","Brano","Artista",false,"Artista|Brano|5000|60");
    }
    @Test public void attemptsAreBounded() throws Exception {
        int[] calls={0};
        DownloadMetadata.resolve(new JSONObject().put("title","A & B feat. C - D & E - F | G: H (Live)").put("channel","Z").put("duration",200),(m,a,t)->{calls[0]++;return new JSONObject();});
        assertTrue(calls[0]<=9);
    }

    private String artistGenre(String video,String channel,String... artists) throws Exception {
        DownloadMetadata.Resolved result=DownloadMetadata.resolve(new JSONObject().put("title",video).put("channel",channel).put("duration",200),(m,a,t)->{
            if(m.equals("artist.getTopTags"))for(String known:artists)if(known.equalsIgnoreCase(a))
                return new JSONObject().put("toptags",new JSONObject().put("tag",new JSONArray().put(new JSONObject().put("name","shoegaze")).put(new JSONObject().put("name","seen live"))));
            return new JSONObject();
        });
        assertFalse(result.verified);return result.tags.getString("genre");
    }
    @Test public void unknownSongUsesGenresOfItsArtist() throws Exception {
        assertEquals("shoegaze",artistGenre("Artista - Brano raro","Etichetta","Artista"));
        assertEquals("shoegaze",artistGenre("Artista & Ospite - Brano raro","Etichetta","Artista"));
        assertEquals("shoegaze",artistGenre("Artista - Doppio","Artista","Artista","Doppio"));
        assertEquals("",artistGenre("Artista - Doppio","Etichetta","Artista","Doppio"));
        assertEquals("",artistGenre("Artista - Brano (Remix)","Artista","Artista"));
        assertEquals("",artistGenre("Artista - Brano raro","Etichetta"));
    }
}
