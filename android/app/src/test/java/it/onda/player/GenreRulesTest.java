package it.onda.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class GenreRulesTest {
    @Test public void recognizesGenres() {
        for(String tag:new String[]{"Rock","Hip-Hop","hip hop","rap italiano","italian pop","80s disco","Drum and Bass","R&B","rhythm and blues","singer-songwriter","Post-Punk","alternative rock","Lo-Fi","k-pop","Trip-Hop","electronic","bedroom pop","cantautorato","Canzone d'autore","deep house"})
            assertTrue(tag,GenreRules.isGenre(tag));
    }
    @Test public void rejectsOtherTags() {
        for(String tag:new String[]{"seen live","favourites","2010s","female vocalists","italian","love","my rock collection","best pop songs","beautiful","Artista","","summer 2019","chill"})
            assertFalse(tag,GenreRules.isGenre(tag));
    }
    @Test public void spellingVariantsShareOneKey() {
        assertEquals(GenreRules.key("Hip-Hop"),GenreRules.key("hip hop"));assertEquals(GenreRules.key("R&B"),GenreRules.key("RnB"));
        assertEquals(GenreRules.key("Indie-Rock"),GenreRules.key("indie rock"));
    }
}
