package hafiz.secretary.phone;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class InkDecisionTest {
    private static final InkReading PEN=new InkReading("प्राची","प्राचीता",false);

    @Test public void conversationalGuessNeverWinsEvenIfItBeatsTheLocalReaderAndDeadline() {
        InkDecision scan=new InkDecision();
        assertNull(scan.remote("सुनील",true));
        assertNull(scan.softDeadline());
        assertEquals(PEN,scan.device(PEN));
        assertNull(scan.remote("विनय",false));
        assertNull(scan.device(InkReading.EMPTY));
        ArrayList<String> values=new ArrayList<>();
        scan.alternatives(values::add);
        assertEquals(List.of("प्राची","प्राचीता"),values);
    }
    @Test public void inCallAnswerWithoutPadEvidenceCannotInsertAnything() {
        InkDecision scan=new InkDecision();
        assertNull(scan.device(InkReading.EMPTY));
        assertNull(scan.softDeadline());
        assertEquals(InkReading.EMPTY,scan.remote("प्रीती",true));
        assertFalse(scan.hasRemoteEvidence());
    }
    @Test public void independentReadCanSupplyANameButMustWaitForThePenOrTheDeadline() {
        InkDecision scan=new InkDecision();
        assertNull(scan.remote("चेतन",false));
        assertEquals("चेतन",scan.softDeadline().first());
        assertNull(scan.device(PEN));
        assertTrue(scan.complete());
        ArrayList<String> values=new ArrayList<>();
        scan.alternatives(values::add);
        assertTrue(values.contains(PEN.first()));
        assertNull(scan.softDeadline());
    }
    @Test public void canBreakATieBetweenTwoActualReadingsButNeverOverruleAgreement() {
        for (boolean agree:List.of(false,true)) {
            InkDecision scan=new InkDecision();
            assertNull(scan.device(new InkReading(PEN.first(),PEN.other(),agree)));
            InkReading read=scan.remote(PEN.other(),true);
            assertEquals(agree?PEN.first():PEN.other(),read.first());
            assertEquals(agree,read.corroborated());
        }
    }
    @Test public void aSlowCloudReaderCannotChangeTheDisplayedSpelling() {
        InkDecision scan=new InkDecision();
        assertNull(scan.device(PEN));
        assertEquals(PEN,scan.softDeadline());
        assertFalse(scan.complete());
        assertNull(scan.remote("वंदना",false));
        assertTrue(scan.complete());
        assertNull(scan.softDeadline());
    }
    @Test public void everyOrderingEmitsAtMostOnceAndNoUnrelatedCallNameLeaks() {
        var orders=List.of("DRT","DTR","RDT","RTD","TDR","TRD");
        for (String order:orders) for (int flags=0;flags<32;flags++) {
            boolean chat=(flags&1)!=0;
            InkReading local=(flags&2)==0?PEN:InkReading.EMPTY;
            String remote=(flags&4)==0?"प्रशांत":"";
            InkDecision scan=new InkDecision();
            int count=0;
            for (char event:order.toCharArray()) {
                InkReading result=switch(event) {
                    case 'D' -> scan.device(local);
                    case 'R' -> scan.remote(remote,chat);
                    default -> scan.softDeadline();
                };
                if ((flags&8)!=0 && event=='D') assertNull(scan.device(PEN));
                if ((flags&16)!=0 && event=='R') assertNull(scan.remote("अविनाश",false));
                if (result==null) continue;
                count++;
                if (chat) {
                    assertNotEquals("प्रशांत",result.first());
                    assertNotEquals("प्रशांत",result.other());
                }
                assertNotEquals("अविनाश",result.first());
                assertEquals(local.first().isEmpty() && (chat || remote.isEmpty()),result.first().isEmpty());
            }
            assertEquals(order,1,count);
            assertTrue(scan.complete());
        }
    }
}
