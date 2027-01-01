package hafiz.secretary.phone;

import android.content.Context;
import java.util.Random;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import static hafiz.secretary.phone.SecretaryPrompt.obj;
import static org.junit.Assert.*;

/**
 * Session integration at the final transcript, recognized value and tool boundary.
 * The speech and OCR results are injected. The final assertion is the one-shot
 * authorization to export. Device tests cover the actual PDF and Android share UI.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,shadows=NoticeJourneyStressTest.WorkingDraft.class)
public class NoticeJourneyStressTest {
    // Exercise normal serialization and stale-version checks without 15,000
    // Robolectric file commits. Crypto and durable storage have their own tests.
    @Implements(value=SecretaryStore.class,isInAndroidSdk=false)
    public static class WorkingDraft {
        static String text="",checks="";
        static long version;
        @Implementation protected static String draft(Context c) { return text; }
        @Implementation protected static String draftChecks(Context c) { return checks; }
        @Implementation protected static String draftReference(Context c) { return ""; }
        @Implementation protected static boolean draft(Context c,String next,String encoded) {
            text=next;
            checks=encoded;
            version++;
            return true;
        }
        @Implementation protected static SecretaryStore.DraftVersion draftVersion(Context c) {
            return new SecretaryStore.DraftVersion(Long.toString(version),null,null,null);
        }
    }

    private static String ticket(NoticeSession session) {
        String value=session.read().optString("ticket");
        assertFalse(value.isEmpty());
        return value;
    }
    private static void change(NoticeSession session,String from,String to,String expected) {
        JSONObject command=obj("ticket",ticket(session),"old",from,"replacement",to);
        int before=session.revision;
        assertEquals(session.words,"",session.change(command,false));
        assertEquals(expected,session.draft);
        assertEquals(expected,WorkingDraft.text);
        assertEquals(before+1,session.revision);
        assertFalse("Duplicate edit must fail",session.change(command,false).isEmpty());
        assertEquals(expected,session.draft);
        assertEquals(before+1,session.revision);
    }
    private static String field(NoticeSession s,String from,String to) {
        var patch=s.detailEdit();
        assertNotNull(s.words,patch);
        assertTrue(s.words,patch.exact());
        assertEquals(to,patch.value());
        String expected=s.draft.replace(from,to);
        assertNotEquals(s.draft,expected);
        change(s,patch.old(),patch.replacement(),expected);
        return expected;
    }

    @Test public void oneThousandMultiTurnJourneysWithCorrectionsAndDelayedEdits() {
        Context app=RuntimeEnvironment.getApplication();
        Random random=new Random(47017);
        String[] venues={"नक्षत्र सभागृह","जाई मंडप","सरस्वती भवन","परिषद कक्ष","मुक्तांगण","सह्याद्री सभागृह"};
        String[] spoken={"नंदन","प्रतीक","स्वरा","सचिन","कुमुद","सुनील","मृणाल","नम्रता"};
        String[] written={"रेवती","नितीन","शंकर","विनायक","श्वेता","अभिजीत","गीतांजली","स्नेहल"};
        String[] choices={"धनश्री","निखिल","शरद","संजय","रवि","किरण"};
        String[] topics={"पुनर्विकास","सभेची वेळ","दुरुस्ती","स्वच्छता","रंगकाम","पाणीपुरवठा"};
        String[] answers={"पहिला","दुसरा","पहला","दूसरा","first","second"};
        int turns=0;
        for (int i=0;i<1_000;i++) {
            try {
                WorkingDraft.draft(app,"","");
                NoticeSession s=new NoticeSession(app);
                String topic=topics[random.nextInt(topics.length)];
                String venue=venues[random.nextInt(venues.length)];
                String name=spoken[random.nextInt(spoken.length)];
                String ink=written[random.nextInt(written.length)];
                String first=choices[i%3], second=choices[3+random.nextInt(3)];
                String answer=answers[i%answers.length];
                String chosen=i%2==0?first:second;
                String draft="विषय: "+topic+" "+(1000+i)+"\nसभा संध्याकाळी ४:०० वाजता.\n"
                        +"स्थळ: कार्यालय.\nसमन्वयक: अभय.\nसंपर्क: मीनल.";
                s.heard("सभेची सूचना लिहा");
                change(s,"",draft,draft);
                String addition=(i%2==0?"सर्वांनी उपस्थित रहावे.":"सभेची नोंद घ्यावी.");
                s.heard("शेवटी ही ओळ जोडा. "+addition);
                String tail="संपर्क: मीनल.";
                // Use a standalone new line to avoid changing an existing role.
                draft+="\n"+addition;
                change(s,tail,tail+"\n"+addition,draft);
                String delayed=ticket(s);
                String initial=draft;
                s.interim();
                assertFalse(s.check(obj("ticket",delayed)).isEmpty());
                s.heard(switch (i%3) {
                    case 0 -> "चार ऐवजी पाच वाजता करा";
                    case 1 -> "समय चार नहीं 5:00 बजे कर दीजिए.";
                    default -> "change the time from four to five pm";
                });
                draft=draft.replace("४:००","५:००");
                change(s,"४:००","५:००",draft);
                s.heard("पाच ऐवजी सहा वाजता करा");
                draft=draft.replace("५:००","६:००");
                change(s,"५:००","६:००",draft);
                boolean revert=i%4==0;
                s.heard(revert?"सहा ऐवजी पाच वाजता करा":"सहा ऐवजी सात वाजता करा");
                String last=revert?"५:००":"७:००";
                draft=draft.replace("६:००",last);
                change(s,"६:००",last,draft);
                assertFalse(s.change(obj("ticket",delayed,"old",last,"replacement","४:००"),false).isEmpty());
                assertEquals(draft,s.draft);

                s.heard("नवीन स्थळ कागदावर आहे. फोटो वाचून स्थळ बदला.");
                assertTrue(s.expectsPhoto());
                s.waitingCamera=true;
                assertFalse(s.check(obj("ticket",ticket(s))).isEmpty());
                s.waitingCamera=false;
                s.photoRead("स्थळ: "+venue);
                draft=field(s,"कार्यालय",venue);
                s.heard("समन्वयकाचं नाव मला विचारा.");
                s.heard(i%2==0?"हॅलो":"झालं का?");
                assertTrue(s.expectsName());
                s.heard(name);
                draft=field(s,"अभय",name);
                String request=first+" आणि "+second+" ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.";
                s.heard(request);
                assertArrayEquals(new String[]{first,second},NoticeDetail.options(request));
                assertTrue(s.expectsOptions());
                s.waitingChoice=true;
                String picked=NoticeChecks.spokenChoice(answer,first,second);
                assertEquals(chosen,picked);
                s.heardSelection(answer);
                s.picked(picked);
                draft=field(s,name,chosen);

                s.heard("समन्वयकाचं नाव हाताने लिहून बदला.");
                s.waitingChoice=true;
                s.heardSelection("बरोबर आहे.");
                s.picked(ink,true);
                draft=field(s,chosen,ink);
                assertEquals(initial.replace("४:००",last).replace("कार्यालय",venue).replace("अभय",ink),draft);
                assertEquals("",s.finalCheck());
                int priorTurns=s.speechNumber();
                if (i%2==0) {
                    String stale=ticket(s);
                    s.gap();
                    s=new NoticeSession(app);
                    assertEquals(draft,s.draft);
                    assertEquals("",s.finalCheck());
                    assertFalse(s.check(obj("ticket",stale)).isEmpty());
                } else priorTurns=0;
                s.heard("समन्वयकाचं फक्त नाव स्क्रीनवर मोठं दाखवा.");
                assertEquals(ink,s.displayOnly());
                assertFalse(s.change(obj("ticket",ticket(s),"old",ink,"replacement",name),false).isEmpty());
                s.heard("वेळ आणि स्थळ सांगा.");
                assertEquals("",s.review(obj("ticket",ticket(s))));
                s.heard("पाठवा");
                assertEquals("",s.requestApproval(obj("ticket",ticket(s))));
                assertTrue(s.share);
                assertFalse(s.authorizeSignature(obj("ticket",ticket(s),"sign","yes")).isEmpty());
                boolean sign=i%3!=1;
                s.heard(sign?"हो":"नाही");
                String permit=ticket(s);
                assertFalse(s.authorizeSignature(obj("ticket",permit,"sign",sign?"no":"yes")).isEmpty());
                JSONObject finish=obj("ticket",permit,"sign",sign?"yes":"no");
                assertEquals("",s.authorizeSignature(finish));
                s.consumeApproval();
                assertFalse(s.authorizeSignature(finish).isEmpty());
                assertFalse(s.approved());
                assertEquals(draft,WorkingDraft.text);
                int count=priorTurns+s.speechNumber();
                assertTrue(count>=15);
                turns+=count;
            } catch (AssertionError|RuntimeException failure) {
                throw new AssertionError("Scripted case "+i+" with seed 47017 failed: "+failure.getMessage(),failure);
            }
        }
        assertEquals(17_000,turns);
    }
}
