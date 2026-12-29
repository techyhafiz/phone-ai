package hafiz.secretary.phone;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static hafiz.secretary.phone.SecretaryPrompt.obj;
import static org.junit.Assert.*;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import okhttp3.OkHttpClient;
import org.json.JSONObject;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

/** Replays finalized caller speech and model tool requests on Android, without Gemini credentials. */
@RunWith(Parameterized.class)
public class NoticeConversationTest {
    private static final String[] TOPICS={"Water", "Lift", "Security", "Parking", "Repairs",
            "Gardening", "Accounts", "Festival", "Solar", "Fire Drill"};
    private static final String[] LOCATIONS={"Lotus", "Cedar", "Amber", "Rose", "Pearl",
            "Sapphire", "River", "Silver", "Pine", "Maple"};
    private static ActivityLifecycleCallback inject;
    private static Context app;
    private ActivityScenario<SecretaryActivity> screen;
    private final String topic;
    private final String location;
    private final int locale;
    private final int wording;
    private int turns;

    @Parameterized.Parameters(name="{0} notice, {1} Hall, language {2}, wording {3}")
    public static List<Object[]> conversations() {
        var cases=new ArrayList<Object[]>();
        for (int topic=0;topic<TOPICS.length;topic++) {
            for (int hall=0;hall<LOCATIONS.length;hall++) {
                cases.add(new Object[]{TOPICS[topic],LOCATIONS[hall],(topic+hall)%3,(topic+2*hall)%3});
            }
        }
        return cases;
    }
    public NoticeConversationTest(String topic,String location,int locale,int wording) {
        this.topic=topic;
        this.location=location;
        this.locale=locale;
        this.wording=wording;
    }
    @BeforeClass public static void configureEmulator() {
        assertTrue("Use a disposable Android emulator",Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"));
        var instrumentation=getInstrumentation();
        app=instrumentation.getTargetContext();
        inject=(activity,stage) -> {
            if (stage==Stage.PRE_ON_CREATE && activity instanceof SecretaryActivity secretary) {
                var link=new LiveLink(secretary,"offline-conversation-test",new OkHttpClient.Builder(),(request,listener) -> {
                    throw new AssertionError("Conversation fixtures must not make a WebSocket connection");
                });
                try {
                    Field field=SecretaryActivity.class.getDeclaredField("live");
                    field.setAccessible(true);
                    field.set(secretary,link);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            }
        };
        instrumentation.runOnMainSync(() -> ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(inject));
    }
    @Before public void openSecretary() {
        assertTrue(SecretaryStore.draft(app,""));
        screen=ActivityScenario.launch(SecretaryActivity.class);
    }
    @After public void closeSecretary() {
        if (screen!=null) screen.close();
    }
    @AfterClass public static void removeOfflineLinkInjection() {
        if (inject!=null) getInstrumentation().runOnMainSync(
                () -> ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(inject));
    }

    @Test public void createEditReviewAndSaveInFifteenTurns() {
        int previousNumber=SecretaryStore.last(app);
        String hall=location+" Hall";
        String room=location+" Room";
        String opening=localized("बैठकीची सूचना","बैठक की सूचना","Meeting notice")+" · "+topic;
        String draft=opening+"\n"+localized("बैठक","बैठक","Meeting")+" 4:00 PM · "+hall
                +"\nParking Rules apply.\nDiscuss Parking Rules.";
        String moved=draft.replace(hall,room);
        String nextTime=switch (wording) { case 0 -> "5:00 PM"; case 1 -> "6:30 PM"; default -> "9:15 AM"; };
        String later=moved.replace("4:00 PM",nextTime);
        String plural=later.replace("Parking Rules","Visitor Rules");
        String returned=later.replace(room,hall);
        String card=localized("ओळखपत्र आणा.","पहचान पत्र लाएँ।","Bring your membership card.");
        String appended=returned+"\n"+card;
        String newCard=localized("सदस्य कार्ड आणा","सदस्य कार्ड लाएँ","Bring your member card");
        String oldCard=card.substring(0,card.length()-1);
        String finalDraft=appended.replace(oldCard,newCard);
        String initialLanguage=localized("Marathi","Hindi","English");
        String[] showTicket={""};

        turn(localized("मराठीत बोला","हिंदी में बोलिए","Please speak English"),activity -> {
            assertEquals(initialLanguage,context(activity).optString("spoken_language"));
            assertEquals("",body(activity));
        });
        turn(localized("बैठकीची सूचना लिहा.","बैठक की सूचना लिखिए।","Draft a notice for the meeting.")
                +" "+topic+" 4:00 PM "+hall,activity -> {
            JSONObject result=edit(activity,"",draft);
            assertTrue(result.toString(),result.optBoolean("draft_updated"));
            assertEquals(draft,body(activity));
        });
        turn(localized("मसुदा दाखवा","मसौदा दिखाओ","Show the draft"),activity -> {
            showTicket[0]=read(activity).optString("ticket");
            assertTrue(tool(activity,"show",obj("text",draft)).optBoolean("displayed"));
            assertFalse(edit(activity,hall,"Wrong Room").optBoolean("draft_updated"));
            assertEquals(draft,body(activity));
        });
        String venueEdit=wording==1?"Change the venue to "+room+".":substitute(hall,room);
        turn(venueEdit,activity -> {
            if (wording==1) {
                JSONObject result=edit(activity,hall,room);
                assertTrue(result.toString(),result.optBoolean("draft_updated"));
            }
            assertEquals(moved,body(activity));
            assertFalse(tool(activity,"write_notice",obj("ticket",showTicket[0],"old",room,"replacement","Wrong Room"))
                    .optBoolean("draft_updated"));
        });
        String timeEdit=wording==0 ? "Change the meeting time from 4:00 PM to "+nextTime+"."
                : substitute("4:00 PM",nextTime);
        turn(timeEdit,activity -> assertEquals(later,body(activity)));
        turn(substitute("Parking Rules","Visitor Rules"),activity -> {
            JSONObject result=edit(activity,"Parking Rules apply.","Visitor Rules apply.");
            assertTrue(result.optString("error").contains("more than once"));
            assertEquals(later,body(activity));
        });
        turn("Replace all Parking Rules with Visitor Rules.",activity -> assertEquals(plural,body(activity)));
        turn("Please reply in English.",activity -> {
            assertEquals("English",context(activity).optString("spoken_language"));
            assertTrue(context(activity).optBoolean("spoken_language_requested"));
            assertFalse(edit(activity,room,"Wrong Location").optBoolean("draft_updated"));
            activity.assistantText("मी आता इंग्रजीत बोलत आहे.");
            assertEquals("Waiting for an English reply",callStatus(activity));
            assertEquals(plural,body(activity));
        });
        turn("Undo the last change.",activity -> assertEquals(later,body(activity)));
        turn(substitute(room,hall),activity -> {
            assertEquals(returned,body(activity));
            assertEquals("English",context(activity).optString("spoken_language"));
        });
        turn("Add a line at the end. "+card,activity -> {
            assertTrue(edit(activity,"Discuss Parking Rules.","Discuss Parking Rules.\n"+card).optBoolean("draft_updated"));
            assertEquals(appended,body(activity));
        });
        String readOrKeep=wording==1 ? "Do not change "+hall+" to a different location."
                : localized("वाचून दाखवा.","मसौदा पढ़कर सुनाओ।","Read it back.");
        turn(readOrKeep,activity -> {
            assertFalse(edit(activity,hall,"Wrong Location").optBoolean("draft_updated"));
            assertEquals(appended,body(activity));
        });
        turn("Replace "+oldCard+" with "+newCard+".",activity -> assertEquals(finalDraft,body(activity)));
        turn(localized("फक्त सेव्ह करा.","बस सेव कर दीजिए।","Save it."),
                activity -> assertTrue(context(activity).optBoolean("waiting_for_signature_answer")));
        turn(localized("सहीशिवाय सेव्ह करा.","बिना सही के सेव कर दीजिए।","Save without a signature."),activity -> {});

        long deadline=SystemClock.elapsedRealtime()+8_000;
        boolean[] cleared={false};
        while (!cleared[0] && SystemClock.elapsedRealtime()<deadline) {
            if (SecretaryStore.last(app)==previousNumber+1) screen.onActivity(activity -> {
                JSONObject active=read(activity).optJSONObject("context");
                cleared[0]=active!=null && active.optString("draft").isEmpty();
            });
            if (!cleared[0]) SystemClock.sleep(20);
        }
        assertTrue("The notice should be saved and the working draft cleared",cleared[0]);
        int saved=SecretaryStore.last(app);
        assertEquals(previousNumber+1,saved);
        assertEquals(finalDraft,SecretaryStore.record(app,saved).optString("text"));
        assertFalse(SecretaryStore.signed(app,saved));
        assertTrue(SecretaryStore.pdf(app,saved).isFile());
        assertEquals(15,turns);
    }

    private void turn(String caller,Consumer<SecretaryActivity> verify) {
        try {
            screen.onActivity(activity -> {
                activity.transcript(caller);
                verify.accept(activity);
            });
        } catch (AssertionError | RuntimeException failure) {
            throw new AssertionError("Caller turn "+(turns+1)+". "+caller,failure);
        }
        turns++;
    }
    private String localized(String mr,String hi,String en) {
        return locale==0 ? mr : locale==1 ? hi : en;
    }
    private String substitute(String old,String replacement) {
        if (wording==1) return localized("नाही, "+old+" ऐवजी "+replacement+" करा.",
                "नहीं, "+old+" की जगह "+replacement+" लिखिए।","Actually, replace "+old+" with "+replacement+".");
        if (wording==2) return localized(old+" नको, "+replacement+" करा.",
                old+" नहीं, "+replacement+" लिखो।","Instead of "+old+", use "+replacement+".");
        return localized(old+" ऐवजी "+replacement+" करा.",old+" की जगह "+replacement+" लिखिए.",
                "Replace "+old+" with "+replacement+".");
    }
    private static JSONObject tool(SecretaryActivity activity,String name,JSONObject args) {
        JSONObject[] result={null};
        activity.tool(name,args,value -> result[0]=value);
        assertNotNull("Expected a synchronous tool reply for "+name,result[0]);
        return result[0];
    }
    private static JSONObject read(SecretaryActivity activity) { return tool(activity,"read_context",obj()); }
    private static JSONObject context(SecretaryActivity activity) { return read(activity).optJSONObject("context"); }
    private static String body(SecretaryActivity activity) { return context(activity).optString("draft"); }
    private static JSONObject edit(SecretaryActivity activity,String old,String replacement) {
        return tool(activity,"write_notice",obj("ticket",read(activity).optString("ticket"),"old",old,"replacement",replacement));
    }
    private static String callStatus(SecretaryActivity activity) {
        try {
            Field field=SecretaryActivity.class.getDeclaredField("currentStatus");
            field.setAccessible(true);
            return (String)field.get(activity);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
