package hafiz.secretary.phone;

import static androidx.test.platform.app.InstrumentationRegistry.getArguments;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.*;

import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

/** Emulator-only acceptance run with live Gemini audio, tools and OCR. */
@RunWith(Parameterized.class)
public final class LiveNoticeTest {
    private static final String TAG="SecretaryLive50";
    private static final String INPUT="/data/local/tmp/phoneai-live50/";
    private static final String MODEL="gemini-4-live";
    private static final byte[] QUIET=new byte[3200];
    private static JSONArray cases;
    private static String key;
    private static SSLContext tunnelTls;
    private static X509TrustManager tunnelTrust;
    private final int index;
    private final List<String> failures=new ArrayList<>();
    private final SocketBudget sockets=new SocketBudget();
    private ActivityScenario<SecretaryActivity> screen;
    private LiveLink live;
    private JSONObject fixture;
    private int turns;

    @Parameterized.Parameters(name="Live notice {0}")
    public static List<Integer> caseNumbers() {
        int first=Integer.parseInt(getArguments().getString("firstCase","1"));
        int count=Integer.parseInt(getArguments().getString("caseCount","1"));
        if (first<1 || count<1 || first+count>51) throw new IllegalArgumentException("Use cases 1 through 50");
        List<Integer> numbers=new ArrayList<>();
        for (int id=first;id<first+count;id++) numbers.add(id);
        return numbers;
    }

    public LiveNoticeTest(int index) { this.index=index; }

    @BeforeClass public static void readFixtures() throws Exception {
        Assume.assumeTrue("Explicit live model test only","true".equals(getArguments().getString("liveGemini4")));
        assertTrue("Use a disposable emulator",Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"));
        assertEquals("hafiz.secretary.phone.preview",getInstrumentation().getTargetContext().getPackageName());
        if (readersOnly()) {
            cases=new JSONArray(new String(input("cases.json"),StandardCharsets.UTF_8));
            return;
        }
        try {
            key=new String(input("credential"),StandardCharsets.UTF_8).trim();
        } finally {
            try (var access=getInstrumentation().getUiAutomation().executeShellCommand("rm -f "+INPUT+"credential")) { }
        }
        assertTrue("Test credential required",key.length()>20);
        cases=new JSONArray(new String(input("cases.json"),StandardCharsets.UTF_8));
        if (Integer.parseInt(getArguments().getString("liveTunnelPort","0"))!=0) {
            var root=CertificateFactory.getInstance("X.509").generateCertificate(
                    new ByteArrayInputStream(input("windows-test-root.der")));
            KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null,null);
            trust.setCertificateEntry("windows-verified-test-root",root);
            var factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trust);
            tunnelTrust=(X509TrustManager)factory.getTrustManagers()[0];
            tunnelTls=SSLContext.getInstance("TLS");
            tunnelTls.init(null,new X509TrustManager[]{tunnelTrust},null);
        } else {
            awaitEmulatorDns();
        }
    }

    private static void awaitEmulatorDns() throws UnknownHostException {
        long deadline=SystemClock.elapsedRealtime()+50_000;
        while (true) {
            try {
                InetAddress.getAllByName("generativelanguage.googleapis.com");
                return;
            } catch (UnknownHostException unavailable) {
                if (SystemClock.elapsedRealtime()>=deadline) throw unavailable;
                SystemClock.sleep(1_200);
            }
        }
    }

    @Test public void sameCallUsesVoiceImageHandwritingAndOptions() throws Exception {
        fixture=cases.getJSONObject(index-1);
        Log.i(TAG,"case="+index+" start model="+MODEL+" distance_profile="+fixture.getInt("profile"));
        assertTrue(SecretaryStore.draft(getInstrumentation().getTargetContext(),fixture.getString("draft")));
        ActivityLifecycleCallback injector=(activity,stage) -> {
            if (stage!=Stage.PRE_ON_CREATE || !(activity instanceof SecretaryActivity secretary)) return;
            assertNull("The call activity should only be created once",live);
            OkHttpClient.Builder transport=new OkHttpClient.Builder().retryOnConnectionFailure(false);
            int port=Integer.parseInt(getArguments().getString("liveTunnelPort","0"));
            if (port!=0) {
                transport.proxy(new Proxy(Proxy.Type.HTTP,new InetSocketAddress("127.0.0.1",port)));
                transport.sslSocketFactory(tunnelTls.getSocketFactory(),tunnelTrust);
            }
            if (readersOnly()) transport.addInterceptor(chain -> { throw new IOException("Reader check only"); });
            live=new LiveLink(secretary,readersOnly()?"":key,transport,sockets);
            sockets.client=(OkHttpClient)get(live,"client");
            set(live,"model",1);
            set(secretary,"live",live);
            set(secretary,"reviewer",live.reviewer());
        };
        runOnUi(() -> ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(injector));
        try (var activity=ActivityScenario.launch(SecretaryActivity.class)) {
            screen=activity;
            if (readersOnly()) {
                checkOnDeviceReaders();
                assertEquals(0,sockets.voice+sockets.transcribe);
                return;
            }
            screen.onActivity(secretary -> {
                assertNotNull(live);
                SecretaryCallService.start(secretary);
                live.open();
            });
            assertTrue("The requested live and transcription sockets did not complete setup",
                    await(state -> state.audioRunning,16_000,false));
            screen.onActivity(secretary -> ((CallAudio)get(secretary,"audio")).stopCapture());
            SystemClock.sleep(1200);

            String add=fixture.getString("addMustContain");
            checkTurn("voice_add",fixture.getString("add"),s -> s.draft.contains(add),10_000);
            checkTurn("change_to_five","five",s -> timeIs(s,"5:00 PM"),9_000);
            checkTurn("change_to_six","six",s -> timeIs(s,"6:00 PM"),9_000);
            String lastTime=fixture.getString("finalTime");
            checkTurn("repeat_time_correction",fixture.getString("finalTimeClip"),s -> timeIs(s,lastTime),9_000);

            photo();
            checkTurn("ask_for_name","name_question",State::modelReplied,7_500);
            State beforeName=readState();
            boolean direct=checkTurn("bare_name","amit",s -> hasName(s,"अमित"),9_000);
            // Keep the strict first attempt in failures. Only exercise one actual UI tap
            // or one fresh spoken clarification, never modify app state from the test.
            State heard=readState();
            // Only synthetic fixtures reach this instrumentation. Production logs contain no names.
            Log.i(TAG,"case="+index+" name_evidence stt="+oneLine((String)getActivityField("primaryName"),64)
                    +" live="+oneLine((String)getActivityField("secondaryName"),64)
                    +" shown="+oneLine(heard.opt1,64)+" | "+oneLine(heard.opt2,64));
            boolean unsafe=!direct && !beforeName.draft.equals(heard.draft);
            boolean corrected=false;
            String method="none";
            if (!direct && !unsafe && alive()) {
                String expected="अमित";
                if (expected.equals(heard.opt1) || expected.equals(heard.opt2)) {
                    method="tap";
                    corrected=tap(expected,(ViewGroup)getActivityField("stage"))
                            && await(s -> hasName(s,expected),2500,true);
                } else {
                    method="voice";
                    corrected=tryTurn("confirm_name",s -> hasName(s,expected),8_000);
                }
            }
            Log.i(TAG,"case="+index+" name_check direct="+direct+" unsafe="+unsafe+" method="+method
                    +" corrected="+corrected+" result="+oneLine(readState().draft,440));
            chooseName();
            useHandwriting();
            String ink=fixture.getString("ink");
            checkTurn("display_only_name","show_name",s -> compact(s.detail).equals(compact(ink)),8_000);
            checkTurn("read_corrected_details","read_details",State::modelReplied,8_000);
            record("final_retains_edits",state -> timeIs(state,lastTime) && state.draft.contains(add)
                    && compact(state.draft).contains(compact(string("venue"))) && hasName(state,ink));
            assertEquals("Exactly one requested voice connection",1,sockets.voice);
            record("original_transcribe_socket",sockets.transcribe==1);
            record("voice_socket_still_open",alive());
            assertEquals("No connection beyond the test budget",0,sockets.blocked);
            assertTrue(String.join(", ",failures),failures.isEmpty());
        } finally {
            runOnUi(() -> {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(injector);
                if (live!=null) live.close();
            });
            Log.i(TAG,"case="+index+" summary turns="+turns+" voice="+sockets.voice+" transcribe="+sockets.transcribe
                    +" blocked="+sockets.blocked+" failures="+String.join(",",failures));
        }
    }

    private static boolean readersOnly() {
        return "true".equals(getArguments().getString("readersOnly"));
    }

    private void checkOnDeviceReaders() throws Exception {
        var reader=new LocalReader();
        try {
            byte[] jpeg=input(String.format(Locale.ROOT,"photo-%02d.jpg",index));
            String draft=fixture.getString("draft");
            var request=new NoticeDetail.Request(NoticeDetail.Field.VENUE,NoticeDetail.Source.PHOTO);
            var photo=new java.util.concurrent.CompletableFuture<String>();
            screen.onActivity(a -> {
                reader.prepareInk("mr");
                reader.photo(jpeg,request,draft,photo::complete);
            });
            String seen=photo.get(15,java.util.concurrent.TimeUnit.SECONDS);
            Log.i(TAG,"reader case="+index+" venue_match="+compact(seen).contains(compact(string("venue")))
                    +" venue="+oneLine(seen,90));
            screen.onActivity(a -> a.tool("write_word",new JSONObject(),ignored -> {}));
            getInstrumentation().waitForIdleSync();
            SystemClock.sleep(300);
            JSONArray strokes=new JSONArray(new String(input("ink-"+fixture.getInt("inkIndex")+".json"),StandardCharsets.UTF_8));
            draw(strokes);
            var ink=new java.util.concurrent.CompletableFuture<InkReading>();
            byte[][] raster={null,null};
            screen.onActivity(a -> {
                WordEntry editor=(WordEntry)get(a,"wordEntry");
                Object pad=get(editor,"pad");
                try {
                    var snapshot=pad.getClass().getDeclaredMethod("snapshot");
                    snapshot.setAccessible(true);
                    raster[0]=(byte[])snapshot.invoke(pad);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                assertNotNull(raster[0]);
                assertNotNull(editor.strokes());
                raster[1]=editor.normalizedInk();
                reader.readInk(editor.strokes(),raster[0],editor.normalizedInk(),ink::complete);
                a.wordDone("");
            });
            InkReading local=ink.get(18,java.util.concurrent.TimeUnit.SECONDS);
            String pen=local.first();
            InkDecision decision=new InkDecision();
            assertNull(decision.remote("किशोर",true));
            InkReading visible=decision.device(local);
            assertNotNull(visible);
            assertTrue(visible.first().equals(local.first()) || visible.first().equals(local.other()));
            assertTrue(visible.other().equals(local.first()) || visible.other().equals(local.other()));
            Log.i(TAG,"pen_result case="+index+" first="+local.first()+" other="+local.other()+" agreed="+local.corroborated());
            // Diagnostics for recorded, synthetic test inputs only.
            if (index<=5) {
                for(byte[] variant:raster) if(variant!=null) {
                    android.graphics.Bitmap bits=InkSheet.decode(variant,1024);
                    var sample=InkGeometry.fromBitmap(bits);
                    bits.recycle();
                    if(sample==null) continue;
                    var template=Class.forName(InkGeometry.class.getName()+"$Templates");
                    var ctor=template.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    var fonts=ctor.newInstance();
                    var render=template.getDeclaredMethod("render",String.class);
                    render.setAccessible(true);
                    var shapes=new java.util.TreeMap<Double,String>();
                    long start=SystemClock.elapsedRealtime();
                    var own=(InkGeometry.Shape)render.invoke(fonts,pen);
                    for(String candidate:InkGeometry.hypotheses(pen)) {
                        var outline=(InkGeometry.Shape)render.invoke(fonts,candidate);
                        if(outline!=null) shapes.put(sample.error(outline),candidate);
                    }
                    Log.i(TAG,"outline case="+index+" base="+sample.error(own)+" ms="+(SystemClock.elapsedRealtime()-start)
                        +" matches="+shapes.entrySet().stream().limit(5).collect(java.util.stream.Collectors.toList()));
                }
            }
            if (seen.isEmpty()) {
                android.graphics.Bitmap source=InkSheet.decode(jpeg,1536);
                VenueSheet views=new VenueSheet(source);
                try (var recognizer=com.google.mlkit.vision.text.TextRecognition.getClient(
                    new com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions.Builder().build())) {
                    var response=com.google.android.gms.tasks.Tasks.await(recognizer.process(
                      com.google.mlkit.vision.common.InputImage.fromBitmap(views.image,0)),12,java.util.concurrent.TimeUnit.SECONDS);
                    Log.i(TAG,"plate case="+index+" reads="+oneLine(views.readings(response).toString(),420));
                }
            }
            screen.onActivity(a -> {
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                a.nameAudioEnded(a.nameTurn(),null);
                assertTrue("The spoken name must stay active",a.nameTurn()>=0);
            });
            if (index==1) SystemClock.sleep(3400);
            screen.onActivity(a -> {
                java.util.List<JSONObject> replies=new java.util.ArrayList<>();
                a.tool("write_word",new JSONObject(),replies::add);
                assertEquals(1,replies.size());
                assertTrue(replies.get(0).optBoolean("pending"));
                assertNull(get(a,"wordEntry"));
                Log.i(TAG,"reader case="+index+" retained_spoken_name=true");
                a.finalSpeech("नाव दीपाली आहे.");
                assertEquals(draft,SecretaryStore.draft(a));
                a.finalSpeech(". दीपाली.");
                assertEquals(draft.replace("नंतर कळवू","दीपाली"),SecretaryStore.draft(a));
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                a.finalSpeech("नाव नितीने.");
                assertEquals(draft.replace("नंतर कळवू","दीपाली"),SecretaryStore.draft(a));
                a.finalSpeech(". नितीन.");
                assertEquals(draft.replace("नंतर कळवू","नितीन"),SecretaryStore.draft(a));
                a.finalSpeech(". आनंद आणि शरद ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
                a.finalSpeech("दुसरा");
                assertEquals(draft.replace("नंतर कळवू","शरद"),SecretaryStore.draft(a));
                Log.i(TAG,"reader case="+index+" split_repeat_choice=true");
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                a.finalSpeech("हॅलो");
                a.finalSpeech("नाव सुनंदा आहे.");
                a.finalSpeech("झालं का?");
                assertEquals(draft.replace("नंतर कळवू","शरद"),SecretaryStore.draft(a));
                a.finalSpeech("हो बरोबर आहे.");
                assertEquals(draft.replace("नंतर कळवू","सुनंदा"),SecretaryStore.draft(a));
                a.finalSpeech("समन्वयकाचं नाव हाताने लिहून बदला.");
                a.tool("write_word",new JSONObject(),ignored -> {});
                WordEntry editor=(WordEntry)get(a,"wordEntry");
                editor.recognized(0,"माधव","मानव");
                a.finalSpeech("दुसरा");
                assertEquals(draft.replace("नंतर कळवू","मानव"),SecretaryStore.draft(a));
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                a.finalSpeech("नाव.");
                a.finalSpeech(". संगीता आहे.");
                assertEquals(draft.replace("नंतर कळवू","मानव"),SecretaryStore.draft(a));
                a.finalSpeech(". संगीता.");
                assertEquals(draft.replace("नंतर कळवू","संगीता"),SecretaryStore.draft(a));
                a.finalSpeech("रवि आणि संगीता ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
                a.finalSpeech("हो");
                a.finalSpeech("दुसरा");
                assertEquals(draft.replace("नंतर कळवू","संगीता"),SecretaryStore.draft(a));
                Log.i(TAG,"reader case="+index+" interrupted_name_and_spoken_ink=true split_label=true");
            });
        } finally { reader.close(); }
    }

    private void photo() throws Exception {
        if (!tryTurn("photo",s -> s.waitingPhoto,10_000)
                && !tryTurn("photo_again",s -> s.waitingPhoto,8_000)) {
            record("photo_request",false);
            return;
        }
        record("photo_request",true);
        byte[] jpeg=input(String.format(Locale.ROOT,"photo-%02d.jpg",index));
        screen.onActivity(a -> a.capturedFromPreview((int)get(a,"previewGeneration"),jpeg));
        String venue=fixture.getString("venue");
        boolean finished=await(s -> !s.photoBusy,125_000,true);
        boolean read=finished && compact(readState().photo).contains(compact(venue));
        record("photo_text",read);
        if (read) {
            Predicate<State> venueApplied=s -> compact(s.draft).contains(compact(venue));
            boolean changed=await(venueApplied,5_000,true) || tryTurn("photo_apply",venueApplied,10_000);
            record("photo_venue_change",changed);
        }
        if (!finished && !tap("रद्द करा",null)) tap("Cancel",null);
    }

    private void chooseName() throws Exception {
        boolean displayed=checkTurn("two_options","choice",s -> s.twoChoices(),10_000);
        if (!displayed) return;
        String selected=fixture.getString("pick");
        State options=readState();
        String target=compact(options.opt1).contains(compact(selected))?options.opt1:
                compact(options.opt2).contains(compact(selected))?options.opt2:"";
        Log.i(TAG,"case="+index+" choice_labels="+oneLine(options.opt1,100)+" | "+oneLine(options.opt2,100)
                +" requested_pick="+selected);
        boolean tapped=!target.isEmpty() && tap(target,(ViewGroup)getActivityField("stage"));
        record("choice_selection",tapped && await(s -> compact(s.selection).equals(compact(target)),3500,true));
        Predicate<State> applied=s -> hasName(s,selected);
        record("choice_applied",await(applied,5_000,true) || tryTurn("choice_apply",applied,9_000));
    }

    private void useHandwriting() throws Exception {
        boolean opened=tryTurn("handwriting",s -> s.pad,9_000);
        if (!opened) {
            tap("लिहा",null);
            opened=await(s -> s.pad,3500,true);
        }
        record("handwriting_pad",opened);
        if (!opened) return;
        JSONArray strokes=new JSONArray(new String(input("ink-"+fixture.getInt("inkIndex")+".json"),StandardCharsets.UTF_8));
        draw(strokes);
        String word=fixture.getString("ink");
        await(s -> !s.inkResult.isEmpty(),125_000,true);
        boolean recognized=compact(readState().inkResult).equals(compact(word));
        record("handwriting_recognition",recognized);
        screen.onActivity(a -> {
            WordEntry editor=(WordEntry)get(a,"wordEntry");
            if (editor!=null) Log.i(TAG,"case="+index+" ink_evidence shown="+oneLine(editor.reading(),80)
                    +" | "+oneLine(editor.otherReading(),80));
        });
        if (!recognized && !readState().inkResult.isEmpty()) {
            boolean tapped=tap(word,(ViewGroup)getActivityField("stage"));
            recognized=tapped && await(s -> compact(s.inkResult).equals(compact(word)),1500,true);
            Log.i(TAG,"case="+index+" ink_alternative selected="+recognized);
        }
        if (!recognized) {
            tap("रद्द करा",null);
            return;
        }
        boolean accepted=tap("बरोबर आहे",null);
        record("handwriting_accepted",accepted && await(s -> compact(s.selection).equals(compact(word)),3500,true));
        Predicate<State> applies=s -> hasName(s,word);
        record("handwriting_correction",await(applies,7_000,true) || tryTurn("handwriting_apply",applies,10_000));
    }

    private boolean checkTurn(String name,String clip,Predicate<State> expected,long ms) throws Exception {
        boolean passed=tryTurn(clip,expected,ms);
        record(name,passed);
        return passed;
    }

    private boolean tryTurn(String clip,Predicate<State> expected,long ms) throws Exception {
        if (!alive() && !await(s -> alive(),14_000,false)) return false;
        turns++;
        byte[] audio=input("audio"+fixture.getInt("profile")+"/"+clip+".pcm");
        State before=readState();
        for (int at=0;at<audio.length;at+=QUIET.length) {
            if (!alive()) return false;
            live.send(Arrays.copyOfRange(audio,at,at+QUIET.length));
            SystemClock.sleep(100);
        }
        long ended=SystemClock.elapsedRealtime();
        boolean matched=await(s -> s.speechNumber>before.speechNumber && expected.test(s.withReplyAfter(before.responseAt)),ms,true);
        State state=readState();
        Log.i(TAG,"case="+index+" clip="+clip+" matched="+matched+" response="+(state.responseAt>before.responseAt)
                +" wait_ms="+(SystemClock.elapsedRealtime()-ended)+" heard="
                +(state.speechNumber>before.speechNumber?oneLine(state.words,220):"[no final transcript]"));
        return matched;
    }

    private boolean await(Predicate<State> condition,long ms,boolean audio) {
        long end=SystemClock.elapsedRealtime()+ms;
        do {
            if (condition.test(readState())) return true;
            if (audio && sockets.blocked!=0) return false;
            if (audio && alive()) live.send(QUIET);
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime()<end);
        return false;
    }

    private boolean alive() { return live!=null && sockets.blocked==0 && live.readyForCallAudio(); }

    private void record(String label,Predicate<State> check) { record(label,check.test(readState())); }

    private void record(String label,boolean passed) {
        if (!passed) failures.add(label);
        State s=readState();
        Log.i(TAG,"case="+index+" step="+label+" pass="+passed+" draft="+oneLine(s.draft,440)
                +" photo="+oneLine(s.photo,120)+" ink="+oneLine(s.inkResult,75));
    }

    private State readState() {
        State[] state={null};
        screen.onActivity(a -> {
            try {
                JSONObject data=new JSONObject(a.snapshot());
                NoticeSession session=(NoticeSession)get(a,"session");
                WordEntry editor=(WordEntry)get(a,"wordEntry");
                TextView result=editor==null?null:(TextView)get(editor,"exact");
                TextView detail=findText((ViewGroup)get(a,"stage"),null);
                state[0]=new State(data.optString("draft"),data.optString("latest"),(String)get(session,"photo"),
                        (String)get(session,"choice"),(String)get(a,"firstChoice"),(String)get(a,"secondChoice"),
                        get(a,"pendingPhoto")!=null && get(a,"camera")!=null,get(a,"pendingPhoto")!=null,editor!=null,
                        result==null || !result.isShown()?"":result.getText().toString(),
                        detail==null?"":detail.getText().toString(),a.callAudioRunning(),(long)get(a,"lastAssistantTextAt"),
                        session.speechNumber(),false);
            } catch (org.json.JSONException e) { throw new AssertionError(e); }
        });
        return state[0];
    }

    private Object getActivityField(String field) {
        Object[] value={null};
        screen.onActivity(a -> value[0]=get(a,field));
        return value[0];
    }

    private boolean tap(String title,ViewGroup container) {
        boolean[] clicked={false};
        screen.onActivity(a -> {
            View root=container==null?a.getWindow().getDecorView():container;
            TextView label=findText(root,title);
            View button=label;
            while (button!=null && !button.isClickable()) button=button.getParent() instanceof View parent?parent:null;
            if (button!=null && button.isEnabled() && button.isShown()) clicked[0]=button.performClick();
        });
        return clicked[0];
    }

    private void draw(JSONArray strokes) {
        screen.onActivity(a -> {
            View pad=(View)get(get(a,"wordEntry"),"pad");
            long now=SystemClock.uptimeMillis();
            for (int i=0;i<strokes.length();i++) {
                JSONArray points=strokes.optJSONArray(i);
                for (int p=0;p<points.length();p++) {
                    JSONArray xy=points.optJSONArray(p);
                    float x=(float)(0.19+0.62*xy.optDouble(0))*pad.getWidth();
                    float y=(float)(0.26+0.41*xy.optDouble(1))*pad.getHeight();
                    int action=p==0?MotionEvent.ACTION_DOWN:p==points.length()-1?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
                    MotionEvent contact=MotionEvent.obtain(now,now,action,x,y,0);
                    pad.dispatchTouchEvent(contact);
                    contact.recycle();
                }
            }
        });
    }

    private static TextView findText(View root,String expected) {
        if (!root.isShown()) return null;
        if (root instanceof TextView t && !t.getText().toString().trim().isEmpty()
                && (expected==null || compact(t.getText().toString()).equals(compact(expected)))) return t;
        if (root instanceof ViewGroup group) for (int n=0;n<group.getChildCount();n++) {
            TextView match=findText(group.getChildAt(n),expected);
            if (match!=null) return match;
        }
        return null;
    }

    private static boolean timeIs(State snapshot,String expected) {
        List<String> times=NoticeChecks.facts(snapshot.draft).getOrDefault("time",Collections.emptyList());
        return !times.isEmpty() && times.stream().allMatch(expected::equals);
    }

    private static boolean hasName(State snapshot,String name) {
        String expected=compact(name);
        return Arrays.stream(snapshot.draft.split("\\n")).anyMatch(line ->
                (line.contains("समन्वयक") || line.contains("संपर्क")) && compact(line).contains(expected));
    }

    private String string(String key) { return fixture.optString(key); }

    private static String compact(String s) { return NoticeChecks.normal(s).replaceAll("[\\p{P}\\p{Z}]+",""); }

    private static String oneLine(String s,int size) {
        String flattened=s.replaceAll("\\s+"," ").trim();
        return flattened.substring(0,Math.min(flattened.length(),size));
    }

    private static byte[] input(String relative) throws IOException {
        if (!relative.matches("[a-zA-Z0-9_./-]+") || relative.contains("..")) throw new IOException("Invalid fixture path");
        try (var stream=new ParcelFileDescriptor.AutoCloseInputStream(
                getInstrumentation().getUiAutomation().executeShellCommand("cat "+INPUT+relative))) {
            var result=new java.io.ByteArrayOutputStream();
            byte[] block=new byte[8192];
            int count;
            while ((count=stream.read(block))!=-1) result.write(block,0,count);
            if (result.size()==0) throw new IOException("Fixture unavailable: "+relative);
            return result.toByteArray();
        }
    }

    private static void runOnUi(Runnable action) { getInstrumentation().runOnMainSync(action); }

    private static Object get(Object target,String name) {
        try { return field(target,name).get(target); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void set(Object target,String name,Object value) {
        try { field(target,name).set(target,value); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static Field field(Object target,String name) throws ReflectiveOperationException {
        Field field=target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private record State(String draft,String words,String photo,String selection,String opt1,String opt2,
                         boolean waitingPhoto,boolean photoBusy,boolean pad,String inkResult,String detail,boolean audioRunning,
                         long responseAt,int speechNumber,boolean modelReplied) {
        boolean twoChoices() {
            return !opt1.isEmpty() && !opt2.isEmpty() && !compact(opt1).equals(compact(opt2));
        }
        State withReplyAfter(long time) {
            return new State(draft,words,photo,selection,opt1,opt2,waitingPhoto,photoBusy,pad,inkResult,detail,
                    audioRunning,responseAt,speechNumber,responseAt>time);
        }
    }

    private static final class SocketBudget implements WebSocket.Factory {
        OkHttpClient client;
        volatile int voice,transcribe,blocked;

        @Override public WebSocket newWebSocket(Request request,WebSocketListener listener) {
            String model=(String)get(listener,"name");
            if (SecretaryPrompt.TRANSCRIBE.equals(model) && transcribe<3) transcribe++;
            else if (MODEL.equals(model) && voice==0) voice++;
            else {
                blocked++;
                Log.i(TAG,"denied_additional_socket model="+model);
                return new BlockedSocket(request);
            }
            Log.i(TAG,"opening model="+model);
            WebSocket upstream=client.newWebSocket(request,new WebSocketListener() {
                @Override public void onOpen(WebSocket socket,Response response) { listener.onOpen(socket,response); }
                @Override public void onMessage(WebSocket socket,String text) { listener.onMessage(socket,text); }
                @Override public void onMessage(WebSocket socket,ByteString bytes) { listener.onMessage(socket,bytes); }
                @Override public void onClosing(WebSocket socket,int code,String reason) {
                    Log.i(TAG,"provider_close model="+model+" code="+code+" reason="+oneLine(reason.replace(key,"[redacted]"),240));
                    listener.onClosing(socket,code,reason);
                }
                @Override public void onClosed(WebSocket socket,int code,String reason) { listener.onClosed(socket,code,reason); }
                @Override public void onFailure(WebSocket socket,Throwable error,Response response) { listener.onFailure(socket,error,response); }
            });
            return MODEL.equals(model)?new ObservedSocket(upstream):upstream;
        }
    }

    private record ObservedSocket(WebSocket upstream) implements WebSocket {
        @Override public Request request() { return upstream.request(); }
        @Override public long queueSize() { return upstream.queueSize(); }
        @Override public boolean send(ByteString bytes) { return upstream.send(bytes); }
        @Override public boolean close(int code,String reason) { return upstream.close(code,reason); }
        @Override public void cancel() { upstream.cancel(); }

        @Override public boolean send(String message) {
            if (message.startsWith("{\"toolResponse\":")) logToolError(message);
            return upstream.send(message);
        }

        private static void logToolError(String message) {
            try {
                JSONArray responses=new JSONObject(message).getJSONObject("toolResponse").getJSONArray("functionResponses");
                for (int i=0;i<responses.length();i++) {
                    JSONObject response=responses.getJSONObject(i);
                    String error=response.getJSONObject("response").optString("error");
                    if (!error.isEmpty()) {
                        Log.i(TAG,"tool_error tool="+response.optString("name")+" detail="
                                +oneLine(error.replace(key,"[redacted]"),260));
                    }
                }
            } catch (org.json.JSONException ignored) { }
        }
    }

    private record BlockedSocket(Request request) implements WebSocket {
        @Override public long queueSize() { return 0; }
        @Override public boolean send(String ignored) { return false; }
        @Override public boolean send(ByteString ignored) { return false; }
        @Override public boolean close(int ignored,String reason) { return true; }
        @Override public void cancel() { }
    }
}
