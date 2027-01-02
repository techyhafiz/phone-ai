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

    @Test public void shapeSearchNeverRewritesAWholeWordOrMixesScripts() {
        Set<String> variants=InkGeometry.hypotheses("नग");
        assertTrue(variants.contains("नाग"));
        assertTrue(variants.contains("नगा"));
        assertTrue(variants.contains("कनग"));
        assertFalse(variants.contains("कनाग"));
        for (String word:variants) assertEquals(3,word.length());
        for (String reject:List.of("","जॉन Doe","क्","डाा","का?","कखगघ","123","क ख"))
            assertTrue(reject,InkGeometry.hypotheses(reject).isEmpty());
        assertFalse(InkGeometry.hypotheses("नाग").contains("नााग"));
    }

    @Test public void twoInkWidthsMustIndependentlySeparateTheSameBestOption() {
        var pen=new InkGeometry.Match(3.0);
        var raw=new InkGeometry.Match(2.8);
        pen.check("नाग",1.6);
        pen.check("नगा",2.2);
        assertFalse(pen.consistentWith(null));
        raw.check("नगा",1.74);
        assertFalse(pen.consistentWith(raw));
        raw.check("नाग",1.42);
        assertTrue(pen.consistentWith(raw));
        raw.check("नगु",1.46);
        assertFalse(pen.consistentWith(raw));
        var poor=new InkGeometry.Match(5.2);
        poor.check("नाग",2.5);
        assertFalse(pen.consistentWith(poor));
        var noBase=new InkGeometry.Match(Double.POSITIVE_INFINITY);
        noBase.check("नाग",1.42);
        assertFalse(pen.consistentWith(noBase));
    }

    @Test public void closestShapeStillRequiresAQualityAndRunnerUpMargin() {
        assertFalse(InkGeometry.confident(1.0,.10,1.7));
        assertFalse(InkGeometry.confident(2.0,.60,.65));
        assertFalse(InkGeometry.confident(3.0,1.4,2.7));
        assertFalse(InkGeometry.confident(1.45,1.03,1.50));
        assertFalse(InkGeometry.confident(Double.POSITIVE_INFINITY,.15,2.7));
        assertTrue(InkGeometry.confident(2.4,.48,1.6));
    }

    @Test public void outlineDistanceChecksBothMissingAndUnexpectedInk() {
        int w=100,h=70;
        int[] input=new int[w*h];
        Arrays.fill(input,0xffffffff);
        assertNull(InkGeometry.measure(input,w,h));
        for (int y=6;y<63;y++) for (int x=3;x<97;x++)
            if (y<12 || x>=17 && x<24 || x>=78 && x<85) input[y*w+x]=0xff101010;
        var original=InkGeometry.measure(input,w,h);
        assertNotNull(original);
        assertEquals(0,original.error(original),0);
        for (int y=12;y<63;y++) for (int x=48;x<55;x++) input[y*w+x]=0xff101010;
        var extra=InkGeometry.measure(input,w,h);
        assertNotNull(extra);
        assertTrue(original.error(extra)>.4);
        assertEquals(original.error(extra),extra.error(original),1e-6);
        InkReading agreed=new InkReading("धन","",true);
        assertSame(agreed,InkGeometry.verify(extra,agreed,List.of("धन"),Long.MAX_VALUE));
        InkReading uncertain=new InkReading("धन","धून",false);
        assertSame(uncertain,InkGeometry.verify(null,uncertain,List.of("धन"),Long.MAX_VALUE));
        assertSame(uncertain,InkGeometry.verify(extra,uncertain,List.of("धन"),0));
    }
}
