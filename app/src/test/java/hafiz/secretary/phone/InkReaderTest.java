package hafiz.secretary.phone;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class InkReaderTest {
    private static final String DRAFT="बैठक\nस्थळ: जुने कार्यालय.\nसंपर्क: सुधीर.";
    private static final NoticeDetail.Request VENUE=new NoticeDetail.Request(
            NoticeDetail.Field.VENUE,NoticeDetail.Source.PHOTO);

    @Test public void shortCropsCanRankButCannotConfirm() {
        InkReading read=InkReading.rank(List.of("लता","लता","मालता","मालता"),List.of());
        assertEquals("मालता",read.first());
        assertEquals("लता",read.other());
        assertFalse(read.corroborated());
        assertEquals(InkReading.EMPTY,InkReading.rank(List.of(),List.of()));
    }

    @Test public void secondaryPenAnswerCanBreakTieButDoesNotCorroborate() {
        InkReading read=InkReading.rank(List.of("सतीश","सचिन"),List.of("सचीन","सचिन"));
        assertEquals("सचिन",read.first());
        assertFalse(read.corroborated());
        assertEquals("सतीश",read.other());
        InkReading penOnly=InkReading.rank(List.of(),List.of("अनिता","अनिशा"));
        assertEquals("अनिता",penOnly.first());
        assertEquals("अनिशा",penOnly.other());
        assertFalse(penOnly.corroborated());
    }

    @Test public void cloudDoesNotSilentlyReplaceMatchingIndependentReaders() {
        InkReading read=InkReading.rank(List.of("अंजली","अंजली"),List.of("अंजली"));
        assertTrue(read.corroborated());
        InkReading delayed=read.withOnline("अंजू","");
        assertEquals("अंजली",delayed.first());
        assertEquals("अंजू",delayed.other());
    }

    @Test public void venueKeepsSpellingAndRequiresTwoMatches() {
        String source="स्थळ: शिवाजी उद्यान";
        assertEquals(source,VenueSheet.agreed(VENUE,DRAFT,List.of("स्थळः शिवाजी उद्यान",
                "स्थळ - शिवाजी उद्यान","")));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of(source,"","")));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of(source,source,"स्थळ: वेगळे उद्यान")));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of(source,source,source+"\n"+source)));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of("शिवाजी उद्यान","शिवाजी उद्यान")));
    }

    @Test public void repeatedVenueAndEmbeddedInstructionStayUnresolved() {
        String source="स्थळ: सागर कार्यालय";
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT+"\nस्थळ: व्यासपीठ.",List.of(source,source)));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of("स्थळ: सही करा","स्थळ: सही करा")));
        assertEquals("",VenueSheet.agreed(VENUE,DRAFT,List.of("स्थळ: [?]","स्थळ: [?]")));
    }

    @Test public void rejectOutOfRangeBatchesBeforeAllocation() {
        assertThrows(IllegalArgumentException.class,()->new InkSheet(0));
        assertThrows(IllegalArgumentException.class,()->new InkSheet(21));
    }
}
