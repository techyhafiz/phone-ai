package hafiz.secretary.phone;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static hafiz.secretary.phone.SecretaryPrompt.array;
import static hafiz.secretary.phone.SecretaryPrompt.obj;
import static org.junit.Assert.*;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;
import org.junit.Test;

/** Injected evidence only. Exercises arbitration and the pad lifecycle, not OCR accuracy. */
public class PenEvidenceTest {
    @Test public void fastConversationalNameCannotOutrunDelayedInkOrCommitAnUnseenSpelling() {
        getInstrumentation().runOnMainSync(() -> {
            InkDecision scan=new InkDecision();
            assertNull(scan.remote("संजय",true));
            assertNull(scan.softDeadline());
            assertFalse(scan.offered());
            InkReading ink=scan.device(InkReading.local("निशा","निशा"));
            assertNotNull(ink);
            assertEquals("निशा",ink.first());
            assertTrue(ink.other().isEmpty());
            assertTrue(scan.complete());
            List<String> extra=new ArrayList<>();
            scan.alternatives(extra::add);
            assertFalse(extra.contains("संजय"));
            assertNull(scan.remote("संजय",false));
            assertNull(scan.device(InkReading.local("संजय","संजय")));
            assertNull(scan.softDeadline());

            InkDecision missing=new InkDecision();
            assertNull(missing.remote("संजय",true));
            assertEquals(InkReading.EMPTY,missing.device(InkReading.EMPTY));
            assertNull(missing.softDeadline());

            InkDecision late=new InkDecision();
            assertNull(late.device(InkReading.local("सविता","")));
            assertEquals("सविता",late.softDeadline().first());
            assertNull(late.remote("सुनीता",false));
            extra.clear();
            late.alternatives(extra::add);
            assertTrue(extra.contains("सुनीता"));
            assertNull(late.softDeadline());
        });
    }

    @Test public void newStrokeSupersedesOldScanAndOnlyTheConfirmedOptionEditsTheNotice() throws Exception {
        var instrumentation=getInstrumentation();
        Context app=instrumentation.getTargetContext();
        assertTrue("Run on a disposable emulator",Build.HARDWARE.contains("ranchu")
                || Build.HARDWARE.contains("goldfish"));
        assertEquals("Install the preview with permissions so no dialog interrupts the test",
                PackageManager.PERMISSION_GRANTED,app.checkSelfPermission(Manifest.permission.RECORD_AUDIO));
        String original="सभेची सूचना\nसमन्वयक: संजय.\nसंपर्क: संजय.";
        assertTrue(SecretaryStore.draft(app,original));
        CountDownLatch firstScan=new CountDownLatch(1), releaseFirst=new CountDownLatch(1);
        AtomicInteger requests=new AtomicInteger();
        ActivityLifecycleCallback inject=(activity,stage) -> {
            if (stage!=Stage.PRE_ON_CREATE || !(activity instanceof SecretaryActivity a)) return;
            // Install before onCreate. begin() sees a pre-existing link and never
            // starts the microphone or a call service. No interceptor calls proceed.
            var client=new OkHttpClient.Builder().addInterceptor(chain -> {
                int number=requests.incrementAndGet();
                if (number==1) {
                    firstScan.countDown();
                    try {
                        if (!releaseFirst.await(8,TimeUnit.SECONDS)) throw new IOException("First scan was not released");
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        throw new IOException(stopped);
                    }
                }
                String spelling=number==1?"संजय":"दीपाली | नितीन";
                String response=obj("candidates",array(obj("finishReason","STOP",
                        "content",obj("parts",array(obj("text",spelling)))))).toString();
                return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("offline").body(ResponseBody.create(response,MediaType.get("application/json"))).build();
            });
            LiveLink offline=new LiveLink(a,"",client,(request,listener) -> {
                throw new AssertionError("A pen test must not open a socket");
            });
            try { field(a,"live").set(a,offline); }
            catch (IllegalAccessException error) { throw new AssertionError(error); }
        };
        var lifecycle=ActivityLifecycleMonitorRegistry.getInstance();
        instrumentation.runOnMainSync(() -> lifecycle.addLifecycleCallback(inject));
        try (ActivityScenario<SecretaryActivity> screen=ActivityScenario.launch(SecretaryActivity.class)) {
            List<JSONObject> results=new ArrayList<>();
            WordEntry[] opened={null};
            screen.onActivity(a -> {
                assertNull(get(a,"audio"));
                assertNull(get(a,"localReader"));
                a.finalSpeech("समन्वयकाचं नाव हाताने लिहून बदला.");
                a.tool("write_word",obj(),results::add);
                opened[0]=(WordEntry)get(a,"wordEntry");
                assertNotNull(opened[0]);
            });
            WordEntry pad=opened[0];
            View surface=(View)get(pad,"pad");
            await(screen,() -> surface.isAttachedToWindow() && surface.getWidth()>0 && surface.getHeight()>0,4000);
            screen.onActivity(a -> stroke(surface,.25f));
            assertTrue("Automatic scan did not start after finger-up",firstScan.await(
                    WordEntry.COUNTDOWN_SECONDS+6,TimeUnit.SECONDS));
            int[] oldScan={0};
            screen.onActivity(a -> {
                assertTrue(pad.scanning());
                assertNotNull(pad.strokes());
                oldScan[0]=(int)get(pad,"activeScan");
                stroke(surface,.6f);
                assertFalse(pad.scanning());
                assertTrue(pad.reading().isEmpty());
            });
            releaseFirst.countDown();
            await(screen,() -> requests.get()==2 && !pad.reading().isEmpty(),
                    (WordEntry.COUNTDOWN_SECONDS+8)*1000L);
            screen.onActivity(a -> {
                assertFalse(pad.scanning());
                assertTrue((int)get(pad,"activeScan")>oldScan[0]);
                assertEquals("दीपाली",pad.reading());
                assertEquals("नितीन",pad.otherReading());
                pad.recognized(oldScan[0],"संजय");
                pad.offerAlternative(oldScan[0],"संजय");
                assertEquals("दीपाली",pad.reading());
                assertEquals("नितीन",pad.otherReading());
                assertTrue(pad.spokenSelection("हो").isEmpty());
                assertEquals("नितीन",pad.spokenSelection("दुसरा"));
                assertTrue(results.isEmpty());
                assertEquals(original,SecretaryStore.draft(a));
                tap(pad,"नितीन");
                assertEquals("नितीन",pad.reading());
                assertTrue(results.isEmpty());
                assertEquals(original,SecretaryStore.draft(a));
                tap(pad,"बरोबर आहे");
                assertEquals(1,results.size());
                assertEquals("नितीन",results.get(0).optString("selected_detail"));
                assertTrue(results.get(0).toString(),results.get(0).optBoolean("draft_updated"));
                assertNull(get(a,"wordEntry"));
                a.wordDone(pad,"संजय");
                assertEquals(1,results.size());
                assertEquals(original.replace("समन्वयक: संजय","समन्वयक: नितीन"),SecretaryStore.draft(a));
                assertNull(get(a,"audio"));
                assertEquals(2,requests.get());
            });
        } finally {
            releaseFirst.countDown();
            instrumentation.runOnMainSync(() -> lifecycle.removeLifecycleCallback(inject));
            SecretaryStore.draft(app,"");
        }
    }

    private static Field field(Object target,String name) {
        try {
            Field result=target.getClass().getDeclaredField(name);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
    private static Object get(Object target,String name) {
        try { return field(target,name).get(target); }
        catch (IllegalAccessException error) { throw new AssertionError(error); }
    }
    private static void await(ActivityScenario<SecretaryActivity> screen,BooleanSupplier ready,long timeout) {
        long until=SystemClock.elapsedRealtime()+timeout;
        boolean[] complete={false};
        do {
            screen.onActivity(a -> complete[0]=ready.getAsBoolean());
            if (complete[0]) return;
            SystemClock.sleep(80);
        } while (SystemClock.elapsedRealtime()<until);
        fail("The handwriting screen did not finish its transition");
    }
    private static void stroke(View surface,float x) {
        long start=SystemClock.uptimeMillis();
        int[] events={MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP};
        for (int i=0;i<events.length;i++) {
            MotionEvent event=MotionEvent.obtain(start,start+i,events[i],surface.getWidth()*(x+.065f*i),
                    surface.getHeight()*(.22f+.24f*i),0);
            try { assertTrue(surface.dispatchTouchEvent(event)); }
            finally { event.recycle(); }
        }
    }
    private static View label(View v,String text) {
        if (v.getVisibility()!=View.VISIBLE) return null;
        if (v instanceof TextView t && text.contentEquals(t.getText())) return v;
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
            View found=label(g.getChildAt(i),text);
            if (found!=null) return found;
        }
        return null;
    }
    private static void tap(WordEntry pad,String text) {
        View v=label(pad,text);
        assertNotNull(text,v);
        while (!v.isClickable() && v.getParent() instanceof View parent) v=parent;
        assertTrue("Button "+text,v.performClick());
    }
}
