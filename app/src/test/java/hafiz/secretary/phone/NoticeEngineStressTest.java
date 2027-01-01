package hafiz.secretary.phone;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.*;

/** Seeded permutations of production document and authorization operations. No network. */
public class NoticeEngineStressTest {
    @Test public void tenThousandIndependentEditsKeepOtherFieldsAndRejectStalePatches() {
        String[] role={"समन्वयक","संयोजक","Coordinator"};
        String[] site={"स्थळ","स्थान","Venue"};
        String[] who={"रेखा","मंगेश","रवी देशपांडे","नीला पाटील","सुनीता","रजत","Lata","Ajay"};
        String[] where={"समाज मंदिर","उद्यान","कमळ सभागृह","कार्यालय","मैदान","Club House","Main Hall"};
        Random random=new Random(20270101);
        for (int i=0;i<10_000;i++) {
            String label="case "+i;
            String person=who[random.nextInt(who.length)];
            String location=where[random.nextInt(where.length)];
            String clock=(1+random.nextInt(8))+":00";
            String date=(10+random.nextInt(18))+"/03/2027";
            String amount="₹"+(501+i);
            String join=random.nextBoolean()?"\n":"\n\n";
            String coordinator=role[i%3]+": ";
            String venue=site[(i/3)%3]+": ";
            String[] lines={"विषय: सभा "+i,"बैठक "+date+" रोजी संध्याकाळी "+clock+" वाजता.",
                    venue+location+".",coordinator+person+".","संपर्क: "+person+".","शुल्क "+amount+"."};
            String source=String.join(join,lines);
            NoticeDocument before=new NoticeDocument(source,i);
            assertEquals(label,"सभा "+i,before.subject);
            assertEquals(label,3,before.slots.size());
            assertNull(label,before.unique(person,"अनिल"));
            assertNull(label,before.unique("absent","अजय"));
            String from,to;
            NoticeDetail.Field target=null;
            switch (i%5) {
                case 0 -> {
                    from=coordinator+person;
                    to=coordinator+"निखिल";
                    target=NoticeDetail.Field.COORDINATOR;
                    lines[3]=to+".";
                }
                case 1 -> {
                    from=venue+location;
                    to=venue+"आनंद भवन";
                    target=NoticeDetail.Field.VENUE;
                    lines[2]=to+".";
                }
                case 2 -> {
                    from=clock;
                    to="9:30";
                    lines[1]="बैठक "+date+" रोजी संध्याकाळी 9:30 वाजता.";
                }
                case 3 -> {
                    from=date;
                    to="29/03/2027";
                    lines[1]="बैठक 29/03/2027 रोजी संध्याकाळी "+clock+" वाजता.";
                }
                default -> {
                    from=amount;
                    to="₹"+(12_001+i);
                    lines[5]="शुल्क "+to+".";
                }
            }
            NoticeDocument.Patch patch=before.unique(from,to);
            assertNotNull(label,patch);
            String result=patch.apply(before);
            assertEquals(label,String.join(join,lines),result);
            NoticeDocument after=new NoticeDocument(result,i+1);
            assertEquals(label,"",before.validateFields(after,"",target,false));
            assertNull(label,patch.apply(after));
            assertEquals(label,source,before.text);
            assertTrue(label,after.facts.containsKey("date"));
            assertTrue(label,after.facts.containsKey("time"));
            assertTrue(label,after.facts.containsKey("amount"));
            if (i%5==0) {
                assertTrue(label,result.contains("संपर्क: "+person+"."));
                assertFalse(label,before.validateFields(after,"वेळ बदला",null,false).isEmpty());
            }
        }
    }

    @Test public void fiveThousandReorderedCallbacksCannotBorrowAnotherTurnsAuthority() {
        Random random=new Random(338461);
        ConversationTurn controller=new ConversationTurn();
        ConversationTurn foreign=new ConversationTurn();
        var phases=ConversationTurn.Phase.values();
        for (int i=0;i<5_000;i++) {
            String label="event order "+i;
            int revision=random.nextInt(99);
            var current=new ConversationTurn.State(i*2,revision,ConversationTurn.Phase.EDIT);
            String original=controller.issue(current,true);
            assertTrue(label,controller.accepts(original,current));
            assertEquals(label,original,controller.issue(current,true));
            String other=foreign.issue(current,true);
            assertFalse(label,controller.accepts(other,current));
            var next=new ConversationTurn.State(i*2+1,revision,ConversationTurn.Phase.EDIT);
            var changed=new ConversationTurn.State(i*2,revision+1,ConversationTurn.Phase.EDIT);
            var pending=new ConversationTurn.State(i*2,revision,phases[random.nextInt(phases.length)]);
            List<ConversationTurn.State> outOfOrder=Arrays.asList(changed,next,pending);
            Collections.shuffle(outOfOrder,random);
            for (var stale:outOfOrder)
                if (!current.equals(stale)) assertFalse(label,controller.accepts(original,stale));
            var busy=new ConversationTurn.State(i*2,revision,switch (i%4) {
                case 0 -> ConversationTurn.Phase.LISTENING;
                case 1 -> ConversationTurn.Phase.READING;
                case 2 -> ConversationTurn.Phase.CAMERA;
                default -> ConversationTurn.Phase.CHOICE;
            });
            String during=controller.issue(busy,true);
            assertFalse(label,controller.accepts(during,busy));
            assertFalse(label,controller.accepts(original,current));
            var finalState=random.nextBoolean()?next:changed;
            String fresh=controller.issue(finalState,true);
            assertFalse(label,controller.accepts(original,finalState));
            assertFalse(label,controller.accepts(during,finalState));
            assertTrue(label,controller.accepts(fresh,finalState));
            if (random.nextBoolean()) controller.revoke();
            else assertEquals(label,"",controller.issue(finalState,false));
            assertFalse(label,controller.accepts(fresh,finalState));
            String renewed=controller.issue(finalState,true);
            assertNotEquals(label,fresh,renewed);
            assertFalse(label,controller.accepts(fresh,finalState));
            assertTrue(label,controller.accepts(renewed,finalState));
        }
    }
}
