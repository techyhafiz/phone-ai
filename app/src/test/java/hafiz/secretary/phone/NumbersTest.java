package hafiz.secretary.phone;

import static org.junit.Assert.*;

import org.junit.Test;

public class NumbersTest {
    @Test public void formattingAndInternationalDigits() {
        assertEquals("+919820451732", Numbers.clean("+91 98204 51732"));
        assertEquals("4155550101", Numbers.clean("(415) 555-0101"));
        assertEquals("123", Numbers.clean("١٢٣"));
        assertEquals("123", Numbers.clean("1\u00a02\u20113"));
        assertTrue(Numbers.callable("18005550107,4;123#"));
        assertTrue(Numbers.callable("*123#"));
    }

    @Test public void neverDialsAPartialOrInvalidDestination() {
        for (String text : new String[]{"", " ", "+", "1+2", "123abc456", "tel:123", "123@host",
                ",234", ";123", "+;12", "911\n123", "1".repeat(129)}) {
            assertFalse(text, Numbers.callable(Numbers.clean(text)));
        }
    }

    @Test public void t9AndAccentedSearch() {
        String name = "Sofía Wu";
        assertEquals("7634298", Numbers.t9(name));
        assertEquals("22233344455566677778889999", Numbers.t9("abcdefghijklmnopqrstuvwxyz"));
        for (String query : new String[]{"sofia", "wu", "7634", "555-01", "+1 415"}) {
            assertTrue(Numbers.match(Numbers.fold(name), Numbers.t9(name), "+14155550101",
                    query, Numbers.clean(query)));
        }
        assertFalse(Numbers.match(Numbers.fold(name), Numbers.t9(name), "+14155550101", "9876", "9876"));
    }

    @Test public void incomingCallAndSimSelectionTakePrecedenceOverAnActiveCall() {
        assertTrue(PhoneService.priority(android.telecom.Call.STATE_RINGING) >
                PhoneService.priority(android.telecom.Call.STATE_ACTIVE));
        assertTrue(PhoneService.priority(android.telecom.Call.STATE_SELECT_PHONE_ACCOUNT) >
                PhoneService.priority(android.telecom.Call.STATE_HOLDING));
        assertEquals(0, PhoneService.priority(android.telecom.Call.STATE_DISCONNECTED));
    }
}
