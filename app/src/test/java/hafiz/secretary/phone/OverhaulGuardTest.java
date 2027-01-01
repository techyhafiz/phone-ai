package hafiz.secretary.phone;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverhaulGuardTest {
    @Test public void serviceLimitsAreIndependentAndHonourTheConfiguredDelay() {
        var gate=new ReaderAvailability();
        gate.response("photo",429,"700",1000,0);
        assertFalse(gate.available("photo",700999));
        assertTrue(gate.available("ink",1001));
        gate.response("photo",200,null,1002,0);
        assertFalse(gate.available("photo",1003));
        assertTrue(gate.available("photo",701000));
        gate.response("photo",429,"not a date",701001,0);
        assertFalse(gate.available("photo",780000));
        gate.response("photo",200,null,900000,0);
        gate.response("photo",503,null,900000,0);
        assertTrue(gate.available("photo",915000));
        assertEquals(90000,ReaderAvailability.retryMs("Thu, 1 Jan 1970 00:01:30 GMT",0));
    }
    @Test public void loginChangeClearsBackoffWithoutReusingOldCallbacks() {
        ReaderAvailability old=ReaderAvailability.current();
        ReaderAvailability.keyChanged();
        old.response("ink",429,"180",0,0);
        assertTrue(ReaderAvailability.current().available("ink",1000));
    }
    @Test public void duplicateOrReassignedContactsCannotPassAsRewrite() {
        var doc=new NoticeDocument("Contact: Raj.\nContact: Jai.\nContact: Ajay.",2);
        var next=new NoticeDocument("Contact: Raj.\nContact: Jai.\nContact: Jai.",3);
        assertFalse(doc.validateFields(next,"please rewrite",null,true).isEmpty());
        assertEquals(3,doc.paragraphs.size());
        assertNull(doc.unique("Contact: ","XYZ"));
    }
}
