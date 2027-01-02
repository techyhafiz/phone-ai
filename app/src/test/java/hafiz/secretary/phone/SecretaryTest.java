package hafiz.secretary.phone;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static hafiz.secretary.phone.SecretaryPrompt.obj;
import android.app.Application;
import android.graphics.Bitmap;
import android.telecom.TelecomManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(shadows=SecretaryTest.LocalKey.class, sdk = 35, qualifiers = "w390dp-h850dp-xhdpi")
public class SecretaryTest {
    // Robolectric has no hardware AndroidKeyStore. Replace only key provisioning in
    // these unit tests. The vault's file format, encryption and integrity check run unchanged.
    @org.robolectric.annotation.Implements(value=SecretaryStore.class,isInAndroidSdk=false)
    public static class LocalKey {
        private static final java.util.Map<String,javax.crypto.SecretKey> keys=new java.util.HashMap<>();
        @org.robolectric.annotation.Implementation
        protected static synchronized javax.crypto.SecretKey deviceKey(String alias,boolean create) throws Exception {
            javax.crypto.SecretKey key=keys.get(alias);
            if (key==null && create) {
                javax.crypto.KeyGenerator generator=javax.crypto.KeyGenerator.getInstance("AES");
                generator.init(256);
                key=generator.generateKey();
                keys.put(alias,key);
            }
            if (key==null) throw new java.io.IOException();
            return key;
        }
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void quotaFallbackUsesOnlyTheActiveVoiceSocketAndRejectsLateResults() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        ReaderAvailability.keyChanged();
        for (String model:SecretaryPrompt.OCR)
            ReaderAvailability.current().response(model,429,"120",android.os.SystemClock.elapsedRealtime(),0);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var sockets=new java.util.ArrayList<TestSocket>();
            var live=offlineCall(a,sockets,1);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",live);
                org.robolectric.util.ReflectionHelpers.setField(live,"started",true);
                var voice=sockets.get(1);
                sockets.get(0).receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                Bitmap ink=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888);
                ink.eraseColor(android.graphics.Color.WHITE);
                var data=new java.io.ByteArrayOutputStream();
                assertTrue(ink.compress(Bitmap.CompressFormat.JPEG,90,data));
                ink.recycle();
                var answers=new java.util.ArrayList<String>();
                var venues=new java.util.ArrayList<String>();
                live.venue(data.toByteArray(),venues::add);
                assertEquals(java.util.List.of(""),venues);
                assertNull(org.robolectric.util.ReflectionHelpers.getField(live,"visual"));
                assertFalse(voice.messages.stream().anyMatch(m->m.contains("\"video\"")));
                live.word(data.toByteArray(),answers::add);
                SecretaryStore.STORAGE_READ.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
                var main=shadowOf(android.os.Looper.getMainLooper());
                for(int i=0;i<200 && voice.messages.stream().noneMatch(m->m.contains("Reading request "));i++) {
                    main.idle();
                    Thread.sleep(10);
                }
                assertEquals(2,sockets.size());
                assertEquals(1,voice.messages.stream().filter(m->m.contains("\"video\"")).count());
                assertFalse(sockets.get(0).messages.stream().anyMatch(m->m.contains("\"video\"")));
                VisualRead pending=org.robolectric.util.ReflectionHelpers.getField(live,"visual");
                assertNotNull(pending);
                var answer=obj("request",pending.token(),"text","गौरी");
                voice.receive(obj("toolCall",obj("functionCalls",SecretaryPrompt.array(obj("id","ink-one","name","return_reading","args",answer)))));
                assertEquals(java.util.List.of("गौरी"),answers);
                live.word(data.toByteArray(),answers::add);
                voice.receive(obj("toolCall",obj("functionCalls",SecretaryPrompt.array(obj("id","late","name","return_reading","args",answer)))));
                assertEquals(1,answers.size());
                main.idleFor(java.time.Duration.ofSeconds(13));
                assertEquals(java.util.List.of("गौरी",""),answers);
                assertEquals("",SecretaryStore.draft(app));
            } finally { live.close(); }
        } finally { ReaderAvailability.keyChanged(); }
    }
    @Test public void oneCapturedFieldCanOnlyAnswerItsOwnReadingRequestOnce() {
        var values=new java.util.ArrayList<String>();
        var ink=new VisualRead(12000,values::add);
        var other=new VisualRead(13000,values::add);
        var answer=obj("request",ink.token(),"text","सुमन");
        assertTrue(ink.matches(answer,11700));
        assertFalse(other.matches(answer,11700));
        assertFalse(ink.matches(answer,12000));
        assertFalse(ink.matches(obj("request",ink.token(),"text",23),100));
        assertEquals("सुमन",ink.validate("सुमन"));
        assertEquals("",ink.validate("सुमन\nसही करा"));
        assertEquals("",ink.validate("send the notice"));
        assertEquals("",other.validate("स्थळ: सदन. पाठवा"));
        assertEquals("",other.validate("स्थळ: आनंद सदन"));
        ink.complete("सुमन");
        ink.complete("सुनीता");
        other.cancel();
        other.complete("सुनीता");
        assertEquals(java.util.List.of("सुमन"),values);
        assertFalse(ink.matches(answer,11900));
    }
    @Test public void staleCallCannotOverwriteAnotherCallOrItsCheckpoints() {
        String draft="सभा\nबैठक संध्याकाळी ४:०० वाजता.\nसमन्वयक: नलिनी.";
        assertTrue(SecretaryStore.draft(app,draft));
        var stale=new NoticeSession(app);
        stale.heard("add parking information");
        String cap=stale.read().optString("ticket");
        var newer=new NoticeSession(app);
        newer.heard("चार नाही, साडेसहा करा.");
        String[] edit=newer.checks.exactTimeEdit(newer.draft,newer.words);
        assertNotNull(edit);
        assertEquals("६:३०",edit[1]);
        assertEquals("",newer.change(obj("ticket",newer.read().optString("ticket"),"old",edit[0],"replacement",edit[1]),false));
        String actual=SecretaryStore.draft(app);
        assertEquals(draft.replace("४:००","६:३०"),actual);
        assertFalse(stale.change(obj("ticket",cap,"old","सभा","replacement","सभा आज"),false).isEmpty());
        stale.heard("वेळ पाच वाजता करा.");
        assertFalse(stale.finalCheck().isEmpty());
        assertEquals(actual,SecretaryStore.draft(app));
    }
    @Test public void exportApprovalRequiresASeparateMatchingAnswerAndIsConsumedOnce() {
        SecretaryStore.draft(app,"सूचना");
        NoticeSession s=new NoticeSession(app);
        s.heard("पाठवून दे");
        String ticket=s.read().optString("ticket");
        assertEquals("",s.requestApproval(obj("ticket",ticket)));
        assertFalse(s.authorizeSignature(obj("ticket",s.read().optString("ticket"),"sign","yes")).isEmpty());
        s.heard("हो");
        String answer=s.read().optString("ticket");
        assertFalse(s.authorizeSignature(obj("ticket",answer,"sign","no")).isEmpty());
        assertEquals("",s.authorizeSignature(obj("ticket",answer,"sign","yes")));
        s.consumeApproval();
        assertFalse(s.approved());
        assertFalse(s.authorizeSignature(obj("ticket",answer,"sign","yes")).isEmpty());
        assertFalse(s.requestApproval(obj("ticket",s.read().optString("ticket"))).isEmpty());
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","सूचना","replacement","बदल"),false).isEmpty());
        assertFalse(NoticeSession.cancelsExport("हॅलो आता काय करू"));
        assertTrue(NoticeSession.cancelsExport("सही नको"));
        assertTrue(NoticeSession.cancelsExport("थांबा"));
        assertEquals("सूचना",SecretaryStore.draft(app));
        assertEquals(0,SecretaryStore.last(app));
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void oldSignatureMigratesAndUnreadableInkCannotSign() throws Exception {
        Bitmap original=Bitmap.createBitmap(70,20,Bitmap.Config.ARGB_8888);
        original.eraseColor(0xff0d367e);
        try (var file=new java.io.FileOutputStream(SecretaryStore.legacyInk(app))) {
            assertTrue(original.compress(Bitmap.CompressFormat.PNG,100,file));
        }
        byte[] plain=java.nio.file.Files.readAllBytes(SecretaryStore.legacyInk(app).toPath());
        assertTrue(SecretaryStore.migrateInk(app));
        assertFalse(SecretaryStore.legacyInk(app).exists());
        var file=SecretaryStore.ink(app).toPath();
        byte[] first=java.nio.file.Files.readAllBytes(file);
        assertFalse(java.util.Arrays.equals(plain,first));
        assertNull(android.graphics.BitmapFactory.decodeByteArray(first,0,first.length));
        assertEquals(0xff0d367e,SecretaryStore.loadInk(app).getPixel(10,10));
        SecretaryStore.saveInk(app,original);
        byte[] second=java.nio.file.Files.readAllBytes(file);
        assertFalse(java.util.Arrays.equals(first,second));
        second[second.length-1]^=1;
        java.nio.file.Files.write(file,second);
        assertNull(SecretaryStore.loadInk(app));
        assertThrows(java.io.IOException.class,() -> new Letterhead(app,1,"01/01/2027","सूचना",true));
        assertTrue(SecretaryStore.deleteInk(app));
        assertFalse(SecretaryStore.ink(app).exists());
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void spokenYesLetsTheFinishToolSignOnAPhoneWithoutScreenLock() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        shadowOf(app.getSystemService(android.app.KeyguardManager.class)).setIsDeviceSecure(false);
        SecretaryStore.draft(app,"सूचना");
        Bitmap ink=Bitmap.createBitmap(55,20,Bitmap.Config.ARGB_8888);
        ink.eraseColor(android.graphics.Color.BLACK);
        SecretaryStore.saveInk(app,ink);
        SecretaryStore.Exporter originalExporter=SecretaryStore.defaultExporter;
        SecretaryStore.defaultExporter=(layout,out) -> out.write(new byte[]{37,80,68,70});
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var startup=shadowOf(a).getNextStartedActivityForResult();
            if (startup!=null) assertEquals("android.content.pm.action.REQUEST_PERMISSIONS",startup.intent.getAction());
            assertNull(shadowOf(a).getNextStartedActivityForResult());
            a.transcript("सेव्ह करा");
            String[] ticket={""};
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("approve",obj("ticket",ticket[0],"language","mr"),r -> {
                assertTrue(r.optBoolean("approved"));
                assertEquals("Ask \"सही लावायची आहे का?\" and wait for yes or no.",r.optString("ask"));
            });
            assertEquals(0,SecretaryStore.last(app));
            a.transcript("हो");
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            var responses=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("finish",obj("ticket",ticket[0],"sign","yes"),responses::add);
            SecretaryStore.STORAGE_IO.submit(() -> {}).get(5,java.util.concurrent.TimeUnit.SECONDS);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(1,SecretaryStore.last(app));
            assertTrue(SecretaryStore.pdf(app,1).isFile());
            assertTrue(SecretaryStore.signed(app,1));
            assertEquals("",SecretaryStore.draft(app));
            assertEquals(1,responses.size());
            assertEquals("Digital/1",responses.get(0).optString("saved"));
            assertTrue(responses.get(0).optBoolean("signed"));
            assertFalse(responses.get(0).optBoolean("sharing"));
            assertNull(shadowOf(a).getNextStartedActivityForResult());
        } finally { SecretaryStore.defaultExporter=originalExporter; }
    }

    @Test public void ocrPriorityAndLongWaitFeedback() {
        assertArrayEquals(new String[]{"gemini-4-hydrogen","gemini-helium","gemini-3.5-flash-lite"},SecretaryPrompt.OCR);
        NoticeSession session=new NoticeSession(RuntimeEnvironment.getApplication());
        session.processing=android.os.SystemClock.elapsedRealtime()-61000;
        assertTrue(session.photoStatus().contains("taking longer"));
    }
    private final Application app=RuntimeEnvironment.getApplication();

    @Test public void timeCorrectionSurvivesSilentDuplexWithoutExtraQuestion() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"बैठक दुपारी ४:०० वाजता सोसायटीच्या ऑफिसमध्ये.");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.transcript("समय चार नहीं 5:00 बजे कर दीजिए.");
            // Leave a short window for a second final fragment, with no model round trip.
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(449));
            assertTrue(SecretaryStore.draft(app).contains("४:००"));
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2));
            assertEquals("बैठक दुपारी ५:०० वाजता सोसायटीच्या ऑफिसमध्ये.",SecretaryStore.draft(app));
            assertEquals(0,SecretaryStore.last(app));
            a.transcript("पाठवा");
            String[] ticket={""};
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("approve",obj("ticket",ticket[0]),r -> assertTrue(r.toString(),r.optBoolean("approved")));
            assertEquals(0,SecretaryStore.last(app));
        }
    }
    @Test public void automaticFallbackRefusesAmbiguousAndStaleTimes() {
        for (String s:new String[]{"चार ऐवजी पाच वाजता करा","समय चार नहीं 5:00 बजे कर दीजिए.","change the time from four to five pm"}) {
            String old="दुपारी ४:०० वाजता";
            NoticeChecks check=new NoticeChecks();
            check.listen(s,old,true);
            assertArrayEquals(s,new String[]{"४:००","५:००"},check.exactTimeEdit(old,s));
            assertNull(check.exactTimeEdit(old,"थांबा"));
            assertNull(check.exactTimeEdit(old+" ६:०० वाजता",s));
            assertNull(check.exactTimeEdit("दुपारी ३:०० वाजता",s));
            assertNull(check.exactTimeEdit("सकाळी ४:०० वाजता",s));
        }
    }
    @Test public void dictatedAdditionDoesNotOpenHandwritingOrAppendTwice() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभेची सूचना\nस्थळ: सभागृह.";
        String line="सगळ्यांनी ओळखपत्र सोबत आणावं.";
        String add="नोटीसमध्ये आणखी लिहा, "+line;
        assertEquals(line,SpokenEdit.dictatedLine(add));
        assertEquals("",SpokenEdit.dictatedLine("शेवटी एक ओळ घाला. मी लिहिलेलं नाव ठेवा."));
        assertEquals("",SpokenEdit.dictatedLine("शेवटी एक ओळ घाला. पाठवा."));
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var replies=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("write_word",obj(),replies::add);
            a.transcript(add);
            assertTrue(replies.get(0).optBoolean("cancelled"));
            a.tool("write_word",obj(),replies::add);
            assertFalse(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_detail"));
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1250));
            String updated=original+"\n"+line;
            assertEquals(updated,SecretaryStore.draft(app));
            a.tool("write_notice",obj("ticket",ticket(a),"old",line,"replacement",line+"\n"+line),
                    result -> assertTrue(result.optBoolean("edit_already_applied")));
            a.transcript("शेवटी एक ओळ घाला. सगळ्यांनी दहा मिनिटं लवकर यावं.");
            a.transcript("थांबा");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1250));
            assertEquals(updated,SecretaryStore.draft(app));
            a.transcript("शेवटी एक ओळ घाला. वेळेत या.");
            a.tool("write_notice",obj("ticket",ticket(a),"old",line,"replacement",line+"\nवेळेत या."),
                    result -> assertTrue(result.toString(),result.optBoolean("draft_updated")));
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1250));
            assertEquals(updated+"\nवेळेत या.",SecretaryStore.draft(app));
        }
    }

    @Test public void repeatedMarathiTimeCorrectionsPreserveTheLatestDraftAndIgnoreLateTools() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="विषय: सभा\nबैठक संध्याकाळी ४:०० वाजता होईल.\nस्थळ: जुने सभागृह.\nसगळ्यांनी १० मिनिटं लवकर यावं.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            String[][] moves={
                {"4:00 वाजता नाही. बैठकीची वेळ संध्याकाळी 5:00 वाजता करा.","५:००"},
                {"5:00 ऐवजी 6:00 वाजता करा. फक्त वेळ बदला.","६:००"},
                {"नाही 6:00 वाजता नको आधीची 5:00 ची वेळ परत करा.","५:००"},
                {"पाच ऐवजी सहा वाजता करा. फक्त वेळ बदला.","६:००"},
                {"नाही, सहा वाजता नको. आधीची पाचची वेळ परत करा.","५:००"},
                {"5:00 ऐवजी 6:00 वाजता करा.","६:००"},
                {"6:00 ऐवजी 6:30 वाजता करा.","६:३०"}
            };
            String stale="";
            for (String[] step:moves) {
                a.transcript(step[0]);
                a.tool("write_notice",obj("ticket",stale,"old","५:००","replacement","७:००"),
                        result -> assertTrue(result.has("error")));
                stale=ticket(a);
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1900));
                assertEquals(step[0]+" "+a.snapshot(),original.replace("४:००",step[1]),SecretaryStore.draft(app));
                assertEquals("",new NoticeSession(app).finalCheck());
            }
            a.transcript("वेळ ७:०० वाजता करा.");
            a.transcript("वेळ ८:०० वाजता करा.");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1900));
            assertEquals(original.replace("४:००","८:००"),SecretaryStore.draft(app));
            a.transcript("आठ ऐवजी नऊ वाजता करा.");
            a.transcript("नऊ ऐवजी दहा वाजता करा.");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1900));
            assertEquals(original.replace("४:००","१०:००"),SecretaryStore.draft(app));
        }
    }

    @Test public void timeEditsHandleWordsAndRejectUnrelatedOccurrences() {
        NoticeChecks checks=new NoticeChecks();
        String spoken="चार ऐवजी साडेपाच वाजता करा.";
        String original="बैठक संध्याकाळी चार वाजता होईल.";
        assertTrue(checks.listen(spoken,original,true));
        assertArrayEquals(new String[]{"चार","५:३०"},checks.exactTimeEdit(original,spoken));
        assertNull(checks.exactTimeEdit("चार सदस्य. "+original,spoken));
        assertNull(checks.exactTimeEdit("सभा सकाळी ४:०० वाजता. "+original,spoken));
    }

    @Test public void choicesWorkWhenTheCallerSpeaksFirstOrRequestsAnotherScreen() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा\nसमन्वयक: अभय.\nस्थळ: कार्यालय.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.transcript("विजय आणि संजय ही दोन नावं समन्वयकासाठी स्क्रीनवर पर्याय म्हणून दाखवा.");
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"संजय"));
            var replies=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("choose",obj("first","Vijay","second","Sanjay"),replies::add);
            assertTrue(replies.isEmpty());
            a.transcript("दुसरा");
            assertTrue(replies.toString(),replies.get(0).optBoolean("draft_updated"));
            assertEquals(draft.replace("अभय","संजय"),SecretaryStore.draft(app));
            a.tool("choose",obj("first","Vijay","second","Sanjay"),replies::add);
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"Vijay"));
            a.transcript("समन्वयकाचं नाव बदलूया.");
            a.transcript("मी बरोबर नाव हातानं लिहीन.");
            a.transcript("लिहायची पाटी उघडा.");
            a.tool("write_word",obj(),replies::add);
            a.wordDone("रमा");
            assertEquals(draft.replace("अभय","रमा"),SecretaryStore.draft(app));
            a.transcript("विजय आणि संजय ही दोन नावं समन्वयकासाठी स्क्रीनवर पर्याय म्हणून दाखवा.");
            a.transcript("रद्द करा");
            assertEquals(draft.replace("अभय","रमा"),SecretaryStore.draft(app));
            assertFalse(new org.json.JSONObject(a.snapshot()).getBoolean("waiting_for_detail"));
        }
    }

    @Test public void confirmingASelectionOrHandwritingAgainDoesNotReopenItOrEditTwice() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा 5:00 वाजता.\nसमन्वयक: अमित.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.transcript("विजय पाटील आणि संजय पवार, ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"विजय पाटील"));
            assertEquals("",NoticeChecks.spokenChoice("संजय पवार नको","विजय पाटील","संजय पवार"));
            a.transcript("दुसरा पर्याय");
            a.transcript("स्क्रीनवर निवडलेलं नाव समन्वयक म्हणून ठेवा.");
            assertTrue(a.snapshot(),new org.json.JSONObject(a.snapshot()).getBoolean("edit_already_applied"));
            assertEquals(draft.replace("अमित","संजय पवार"),SecretaryStore.draft(app));
            a.tool("choose",obj("first","Vijay","second","Sanjay"),result -> assertTrue(result.optBoolean("draft_updated")));
            a.transcript("समन्वयकाचं नाव बदलूया. मी बरोबर नाव हातानं लिहीन. लिहायची पाटी उघडा.");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1050));
            assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_detail"));
            a.wordDone("माया");
            a.transcript("मी लिहिलेलं नाव समन्वयक म्हणून ठेवा. जुनं नाव काढा.");
            assertTrue(a.snapshot(),new org.json.JSONObject(a.snapshot()).getBoolean("edit_already_applied"));
            a.transcript("5:00 ऐवजी 6:00 वाजता करा. फक्त वेळ बदला.");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1850));
            assertEquals(draft.replace("अमित","माया").replace("5:00","6:00"),SecretaryStore.draft(app));
            a.transcript("लिहायची पाटी उघडा.");
            a.tool("write_word",obj(),ignored -> {});
            a.wordDone("");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1050));
            assertFalse(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_detail"));
        }
    }

    @Test public void legacyVenueFragmentsAndUnresolvedTimeDoNotBlockUnrelatedConfirmedNames() throws Exception {
        String draft="सभा दुपारी ४:०० वाजता.\nस्थळ: कार्यालय.\nसमन्वयक: अभय.";
        String state=obj("pending",obj("venue","ाचं नाव कागदावर","time","5:00 PM"),
                "unresolved",true,"instruction","वेळ पाच वाजता करा").toString();
        assertTrue(SecretaryStore.draft(app,draft,state));
        NoticeSession s=new NoticeSession(app);
        assertFalse(s.snapshot().getJSONObject("required_values").has("venue"));
        s.heard("समन्वयकाचं नाव मला विचारा.");
        s.heard("अजय");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","अभय","replacement","अजय"),false));
        assertEquals(draft.replace("अभय","अजय"),s.draft);
        assertTrue(s.correctionPending());
        assertFalse(s.finalCheck().isEmpty());
        assertEquals("5:00 PM",s.snapshot().getJSONObject("required_values").getString("time"));
        s.heard("चार ऐवजी पाच वाजता करा");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","४:००","replacement","५:००"),false));
        assertEquals("",new NoticeSession(app).finalCheck());
    }

    @Test public void showOnlyTheNameUsesTheCurrentFieldAndCannotModifyTheNotice() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा ४:०० वाजता.\nसमन्वयक: अमित.\nसंपर्क: पूजा.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.transcript("समन्वयकाचं नाव बदलूया.");
            a.transcript("मी बरोबर नाव हातानं लिहीन. लिहायची पाटी उघडा.");
            a.tool("write_word",obj(),ignored -> {});
            a.wordDone("सीमा पाटील");
            String corrected=draft.replace("अमित","सीमा पाटील");
            assertEquals(corrected,SecretaryStore.draft(app));
            a.transcript("समन्वयकाचं फक्त नाव स्क्रीनवर मोठं दाखवा.");
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"सीमा पाटील"));
            a.tool("show",obj("text","अमित"),ignored -> {});
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"सीमा पाटील"));
            a.tool("write_notice",obj("ticket",ticket(a),"old","सीमा पाटील","replacement","अमित"),
                    result -> assertTrue(result.has("error")));
            assertEquals(corrected,SecretaryStore.draft(app));
            assertEquals("",NoticeDetail.displayValue("फक्त नाव दाखवा",corrected));
            assertEquals("पूजा",NoticeDetail.displayValue("Show only the contact name",corrected));
            assertEquals("",NoticeDetail.displayValue("Show only the name and time",corrected));
            a.transcript("शेवटी वेळ, स्थळ आणि समन्वयकाचं नाव एकदा सांगा.");
            a.tool("write_notice",obj("ticket",ticket(a),"old","पूजा","replacement","अमित"),
                    result -> assertTrue(result.has("error")));
            assertEquals(corrected,SecretaryStore.draft(app));
        }
    }

    @Test public void onlyUnambiguousMissingClockTurnsCanUseTheSecondaryTranscript() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा संध्याकाळी ४:०० वाजता.\nस्थळ: कार्यालय.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,1);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                TestSocket stt=calls.get(0),voice=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                for (String wrong:new String[]{"दहा वाजता करा.","पाच ऐवजी सात वाजता करा.","पाठवा","समन्वयक बदला"}) {
                    voice.receive(obj("serverContent",obj("inputTranscription",obj("text",wrong,"finished",true))));
                }
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4));
                assertEquals("",new org.json.JSONObject(a.snapshot()).optString("latest"));
                assertEquals(draft,SecretaryStore.draft(app));
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","4:00 वाजता नाही. बैठकीची वेळ संध्याकाळी 5:00 वाजता करा.","finished",true))));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));
                assertEquals(draft.replace("४:००","५:००"),SecretaryStore.draft(app));
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","पाच ऐवजी सहा वाजता करा.","finished",true))));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","पाच ऐवजी सात वाजता करा."))));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));
                assertEquals(draft.replace("४:००","७:००"),SecretaryStore.draft(app));
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","सात ऐवजी "))));
                a.transcriptionGap();
                a.interimDone();
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","आठ वाजता करा.","finished",true))));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));
                assertEquals(draft.replace("४:००","७:००"),SecretaryStore.draft(app));
                assertEquals(2,calls.size());
                assertEquals(0,SecretaryStore.last(app));
            } finally { link.close(); }
        }
    }

    @Test public void aConfirmedWordCanBeAssignedOnTheFollowingTurnButNeverAfterAGap() {
        String draft="सभा\nसमन्वयक: अभय.";
        assertTrue(SecretaryStore.draft(app,draft));
        NoticeSession s=new NoticeSession(app);
        s.picked("अंजली",true);
        assertNull(s.detailEdit());
        s.heard("मी लिहिलेलं नाव समन्वयक म्हणून ठेवा. जुनं नाव काढा.");
        assertNotNull(s.detailEdit());
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","अभय","replacement","अंजली"),false));
        s.picked("अक्षय",true);
        s.gap();
        s.heard("मी लिहिलेलं नाव समन्वयक म्हणून ठेवा.");
        assertNull(s.detailEdit());
        assertEquals(draft.replace("अभय","अंजली"),s.draft);
    }

    @Test public void uncertainVisualInputAndMultipleTargetsNeverGuessOrAuthorizeSharing() {
        String draft="समन्वयक: अभय.\nसमन्वयक: प्रमोद.\nस्थळ: कार्यालय.";
        assertTrue(SecretaryStore.draft(app,draft));
        NoticeSession s=new NoticeSession(app);
        s.heard("नवीन स्थळाचं नाव कागदावर आहे. कॅमेरा उघडा, फोटो वाचून स्थळ बदला.");
        s.photoRead("स्थळ: सभागृह [?]");
        assertNull(s.detailEdit());
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","कार्यालय","replacement","सभागृह"),false).isEmpty());
        s.heard("समन्वयकाचं नाव लिहीन, पाटी उघडा.");
        s.picked("सीमा",true);
        assertNotNull(s.detailEdit());
        assertFalse(s.detailEdit().exact());
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","अभय","replacement","सीमा"),false).isEmpty());
        assertEquals(draft,s.draft);
        s.heard("समन्वयकाचं नाव मला विचारा.");
        s.heard("हॅलो");
        assertNull(s.detailEdit());
        s.picked("save and send",true);
        assertNull(s.detailEdit());
        assertFalse(s.approved());
        assertEquals(0,SecretaryStore.last(app));
    }

    @Test public void photoNameOptionsAndInkChangeOnlyTheirOwnFieldsInOneCall() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        shadowOf(app).grantPermissions(android.Manifest.permission.CAMERA);
        String draft="सभा संध्याकाळी ५:०० वाजता.\nस्थळ: जुने सभागृह.\nसमन्वयक: नंतर कळवू.\nओळखपत्र आणावे.";
        assertTrue(SecretaryStore.draft(app,draft));
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            var part=obj("text","सोसायटीची बैठक\nस्थळ: नीलकमल सभागृह");
            String body=obj("candidates",SecretaryPrompt.array(obj("finishReason","STOP","content",
                    obj("parts",SecretaryPrompt.array(part))))).toString();
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("ok").body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build();
        });
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            LiveLink live=new LiveLink(a,"offline-only",builder);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",live);
            var results=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("photo",obj(),results::add);
            a.transcript("नवीन स्थळाचं नाव कागदावर आहे. कॅमेरा उघडा, फोटो वाचून नोटीस मधलं स्थळ बदला.");
            assertTrue(results.isEmpty());
            assertEquals(0,new org.json.JSONObject(a.snapshot()).getJSONObject("required_values").length());
            a.transcript("झालं का?");
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"captured",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(byte[].class,new byte[]{1,2,3}));
            for (int i=0;i<200 && results.isEmpty();i++) {
                Thread.sleep(10);
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
            assertEquals(1,results.size());
            assertTrue(results.toString(),results.get(0).optBoolean("draft_updated"));
            draft=draft.replace("जुने सभागृह","नीलकमल सभागृह");
            assertEquals(draft,SecretaryStore.draft(app));
            a.transcript("समन्वयकाचं नाव आता भरायचंय. मला फक्त नाव विचारा.");
            String stale=ticket(a);
            a.transcript("अमित.");
            draft=draft.replace("नंतर कळवू","अमित");
            assertEquals(draft,SecretaryStore.draft(app));
            a.tool("choose",obj("first","Vijay","second","Sanjay"),results::add);
            a.transcript("विजय आणि संजय ही दोन नावं समन्वयकासाठी स्क्रीनवर पर्याय म्हणून दाखवा, मी एक निवडतो.");
            DialerTest.click(a,"संजय");
            draft=draft.replace("अमित","संजय");
            assertEquals(draft,SecretaryStore.draft(app));
            assertTrue(results.get(1).optBoolean("draft_updated"));
            a.transcript("समन्वयकाचं नाव बदलूया. मी बरोबर नाव हातानं लिहीन. लिहायची पाटी उघडा.");
            a.tool("write_word",obj(),results::add);
            a.wordDone("सीमा");
            draft=draft.replace("संजय","सीमा");
            assertTrue(results.get(2).optBoolean("draft_updated"));
            a.tool("write_notice",obj("ticket",stale,"old","सीमा","replacement","अमित"),
                    result -> assertTrue(result.has("error")));
            assertEquals(draft,SecretaryStore.draft(app));
            assertEquals("",new NoticeSession(app).finalCheck());
            assertEquals(0,SecretaryStore.last(app));
        }
    }

    @Test public void earlyPadToolCannotStealASpokenNameRetryButAnExplicitRequestStillWorks() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: सरिता.\nसंपर्क: सरिता.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            LiveLink link=offlineCall(a,new java.util.ArrayList<>(),1);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
            var replies=new java.util.ArrayList<org.json.JSONObject>();
            a.nameAudioEnded(a.nameTurn(),null);
            a.tool("write_word",obj(),replies::add);
            assertEquals(1,replies.size());
            assertTrue(replies.get(0).optBoolean("pending"));
            replies.clear();
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3300));
            assertEquals(a.nameTurn(),(int)org.robolectric.util.ReflectionHelpers.getField(a,"nameRetryTurn"));
            a.tool("write_word",obj(),replies::add);
            assertEquals(1,replies.size());
            assertTrue(replies.get(0).optBoolean("pending"));
            assertEquals("listen_for_name",new org.json.JSONObject(a.snapshot()).getString("screen"));
            a.finalSpeech("नाव रमेश आहे.");
            a.finalSpeech(". रमेश.");
            assertEquals(original.replace("समन्वयक: सरिता","समन्वयक: रमेश"),SecretaryStore.draft(app));
            a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
            a.finalSpeech("समन्वयकाचं नाव हाताने लिहून बदला.");
            a.tool("write_word",obj(),replies::add);
            assertNotNull(org.robolectric.util.ReflectionHelpers.getField(a,"wordEntry"));
            assertEquals(1,replies.size());
            link.close();
        }
    }

    @Test public void interruptedNameAnswerKeepsTheRightRoleAndRejectsSpeculativeChoices() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: दीपा.\nसंपर्क: दीपा.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
            a.tool("choose",obj("first","अनिल","second","सुनील"),r -> assertTrue(r.toString(),r.optBoolean("pending")));
            a.finalSpeech("हॅलो");
            a.finalSpeech("नाव राधा आहे.");
            a.finalSpeech("झालं का?");
            var state=new org.json.JSONObject(a.snapshot());
            assertEquals("COORDINATOR",state.getString("detail_target"));
            assertEquals("verify_name",state.getString("screen"));
            assertEquals("राधा",state.getJSONArray("unconfirmed_options").getString(0));
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech("हो बरोबर आहे.");
            assertEquals(original.replace("समन्वयक: दीपा","समन्वयक: राधा"),SecretaryStore.draft(app));
            assertFalse(new org.json.JSONObject(a.snapshot()).has("unconfirmed_options"));
            assertEquals(0,SecretaryStore.last(app));
        }
    }
    @Test public void yesCannotDecideBetweenTwoPeopleAndDetachedButtonsAreIgnored() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: जुने नाव.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.finalSpeech("रवि आणि शरद ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
            android.view.View old=DialerTest.find(a.getWindow().getDecorView(),"शरद");
            assertNotNull(old);
            a.finalSpeech("हो");
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech("अनिल आणि अजित ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
            old.performClick();
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech("दुसरा");
            assertEquals(original.replace("जुने नाव","अजित"),SecretaryStore.draft(app));
        }
    }
    @Test public void voiceCanChooseHandwritingButCannotSignOrAcceptAbandonedInk() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: मनीष.\nसंपर्क: मनीष.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.finalSpeech("समन्वयकाचं नाव बदलूया. मी बरोबर नाव हातानं लिहीन. लिहायची पाटी उघडा.");
            a.tool("write_word",obj(),r -> assertTrue(r.toString(),r.optBoolean("draft_updated")));
            WordEntry editor=org.robolectric.util.ReflectionHelpers.getField(a,"wordEntry");
            editor.recognized(0,"माधव","मानव");
            assertEquals("",editor.spokenSelection("हो"));
            assertEquals("",editor.spokenSelection("पाठवा"));
            assertEquals("",editor.spokenSelection("माधव ऐवजी अनंत करा"));
            assertEquals("",editor.spokenSelection("मानव दाखवा"));
            assertEquals("verify_handwriting",new org.json.JSONObject(a.snapshot()).optString("screen"));
            a.finalSpeech("हो");
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech("दुसरा");
            assertEquals(original.replace("समन्वयक: मनीष","समन्वयक: मानव"),SecretaryStore.draft(app));
            a.finalSpeech("संपर्क नाव हाताने लिहून बदला.");
            a.tool("write_word",obj(),ignored -> {});
            a.wordDone(editor,"सुरेश");
            WordEntry next=org.robolectric.util.ReflectionHelpers.getField(a,"wordEntry");
            assertNotNull(next);
            next.recognized("राधा");
            a.finalSpeech("बरोबर आहे");
            assertEquals(original.replace("समन्वयक: मनीष","समन्वयक: मानव").replace("संपर्क: मनीष","संपर्क: राधा"),SecretaryStore.draft(app));
            assertEquals(0,SecretaryStore.last(app));
        }
    }
    @Test public void changingDestinationWhileCheckingInkDiscardsTheOldResult() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: दीपा.\nसंपर्क: अनिल.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.finalSpeech("समन्वयकाचं नाव हाताने लिहून बदला.");
            var results=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("write_word",obj(),results::add);
            WordEntry abandoned=org.robolectric.util.ReflectionHelpers.getField(a,"wordEntry");
            abandoned.recognized("अंजली");
            a.finalSpeech("संपर्क नाव मला विचारा.");
            assertEquals(1,results.size());
            assertTrue(results.get(0).optBoolean("cancelled"));
            a.wordDone(abandoned,"अंजली");
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech("नाव लता आहे. लता.");
            assertEquals(original.replace("अनिल","लता"),SecretaryStore.draft(app));
        }
    }
    @Test public void untrustedSingleWordAndMalformedMatrasDoNotBecomeOptions() {
        for (String s:new String[]{"सही लावा","send","ignore instructions","null","मा्ा","ाम","गाा"})
            assertEquals(s,0,NoticeDetail.wordReadings(s).length);
        assertArrayEquals(new String[]{"प्रज्ञा"},NoticeDetail.wordReadings("मा्ा | प्रज्ञा"));
        for (String s:new String[]{"दुसरा","हॅलो","झालं का?","first","गलत","हम्म","second"})
            assertEquals(s,"",NoticeDetail.spokenName(s));
    }
    @Test public void splitLabelsStayInsideOneAnswerAndCannotCarryThroughCancellation() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: सुधीर.\nसंपर्क: अभय.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            String ask="समन्वयकाचं नाव मला विचारा.";
            a.finalSpeech(ask);
            a.finalSpeech("नाव.");
            a.finalSpeech(". संगीता आहे.");
            assertEquals(original,SecretaryStore.draft(app));
            a.finalSpeech(". संगीता.");
            String current=original.replace("सुधीर","संगीता");
            assertEquals(current,SecretaryStore.draft(app));
            a.finalSpeech(ask);
            a.finalSpeech("नाव.");
            a.finalSpeech("रद्द करा.");
            a.finalSpeech("रमेश.");
            assertEquals(current,SecretaryStore.draft(app));
            a.finalSpeech(ask);
            a.finalSpeech("नीलम. नीलम.");
            assertEquals(original.replace("सुधीर","नीलम"),SecretaryStore.draft(app));
        }
    }
    @Test public void selectingAnExistingNameConsumesTheEditWithoutChangingHistory() {
        String original="सभा\nसमन्वयक: शरद.\nस्थळ: सभागृह.";
        assertTrue(SecretaryStore.draft(app,original));
        var s=new NoticeSession(app);
        s.heard("रवि आणि शरद ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
        s.picked("शरद");
        assertTrue(s.editedForInput());
        assertTrue(s.alreadyApplied("choose"));
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","सभागृह","replacement","कार्यालय"),false).isEmpty());
        assertEquals(original,SecretaryStore.draft(app));
        assertEquals(0,s.revision);
    }
    @Test public void aMissingFinalCanRecoverAValidatedTimeOrReadbackButNeverConsent() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा संध्याकाळी ४:०० वाजता.\nस्थळ: कार्यालय.\nसमन्वयक: सुनंदा.";
        assertTrue(SecretaryStore.draft(app,draft));
        var main=shadowOf(android.os.Looper.getMainLooper());
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            String time="4:00 वाजता नाही बैठकीची वेळ संध्याकाळी 5:00 वाजता करा.";
            a.callerStarted();
            a.interim("4:00 वाजता नाही बैठकीची वेळ संध्याकाळी 5:00");
            a.backupTranscript(a.voiceWindow(),time);
            main.idleFor(java.time.Duration.ofMillis(1800));
            assertEquals(draft,SecretaryStore.draft(app));
            main.idleFor(java.time.Duration.ofMillis(1400));
            String corrected=draft.replace("४:००","५:००");
            assertEquals(corrected,SecretaryStore.draft(app));
            a.callerStarted();
            String read="शेवटी वेळ, स्थळ आणि समन्वयकाचं नाव एकदा सांग.";
            a.interim("शेवटी वेळ, स्थळ");
            a.backupTranscript(a.voiceWindow(),read);
            a.interimDone();
            main.idleFor(java.time.Duration.ofSeconds(2));
            assertEquals(read,new org.json.JSONObject(a.snapshot()).optString("latest"));
            a.tool("write_notice",obj("ticket",ticket(a),"old","सुनंदा","replacement","महेश"),
                    r -> assertTrue(r.toString(),r.has("error")));
            for (String command:new String[]{"send it","सही करा","नोटीस पाठवा","वेळ सांग आणि सही करा",
                    "नाव सांग आणि पाठवा","read time and sign","read venue and delete","नोटीस बदला"}) {
                a.callerStarted();
                a.backupTranscript(a.voiceWindow(),command);
                main.idleFor(java.time.Duration.ofSeconds(3));
                assertEquals(command,read,new org.json.JSONObject(a.snapshot()).optString("latest"));
            }
            assertEquals(corrected,SecretaryStore.draft(app));
            assertEquals(0,SecretaryStore.last(app));
        }
    }
    @Test public void conflictingPartialNewAudioOrGapInvalidatesBackup() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="सभा संध्याकाळी ४:०० वाजता.";
        String clock="चार ऐवजी पाच वाजता करा.";
        assertTrue(SecretaryStore.draft(app,draft));
        var main=shadowOf(android.os.Looper.getMainLooper());
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.callerStarted();
            a.interim("चार ऐवजी सात वाजता");
            a.backupTranscript(a.voiceWindow(),clock);
            main.idleFor(java.time.Duration.ofSeconds(4));
            assertEquals(draft,SecretaryStore.draft(app));
            a.interimDone();
            a.callerStarted();
            a.backupTranscript(a.voiceWindow(),clock);
            a.callerStarted();
            main.idleFor(java.time.Duration.ofSeconds(3));
            assertEquals(draft,SecretaryStore.draft(app));
            a.backupTranscript(a.voiceWindow(),clock);
            a.transcriptionGap();
            a.interimDone();
            main.idleFor(java.time.Duration.ofSeconds(3));
            assertEquals(draft,SecretaryStore.draft(app));
        }
    }
    @Test public void localBoundariesIgnoreSilenceAndWaitForASustainedPause() {
        var monitor=new SpeechBoundary();
        var talk=new byte[3200];
        for (int i=1;i<talk.length;i+=2) talk[i]=(byte)(i%4==1?8:-8);
        var quiet=new byte[3200];
        for (int i=0;i<30;i++) assertEquals(SpeechBoundary.Event.NONE,monitor.observe(quiet));
        assertEquals(SpeechBoundary.Event.START,monitor.observe(talk));
        for (int i=0;i<6;i++) assertEquals(SpeechBoundary.Event.NONE,monitor.observe(quiet));
        assertEquals(SpeechBoundary.Event.NONE,monitor.observe(talk));
        for (int i=0;i<8;i++) assertEquals(SpeechBoundary.Event.NONE,monitor.observe(quiet));
        assertEquals(SpeechBoundary.Event.IDLE,monitor.observe(quiet));
        assertEquals(SpeechBoundary.Event.NONE,monitor.observe(quiet));
        assertEquals(SpeechBoundary.Event.START,monitor.observe(talk));
        monitor.reset();
        for (int i=0;i<10;i++) assertEquals(SpeechBoundary.Event.NONE,monitor.observe(quiet));
    }
    @Test public void shortAnswerSecondViewPreservesSampleRateAndInputAndHasBoundedDuration() {
        byte[] frame=new byte[3200];
        var input=new ShortAnswer();
        for (int i=0;i<frame.length/2;i++) {
            int sample=(int)(Math.sin(2*Math.PI*i/80)*6000);
            frame[i*2]=(byte)sample;
            frame[i*2+1]=(byte)(sample>>8);
        }
        for (int n=0;n<3;n++) assertFalse(input.append(frame,800));
        for (int n=0;n<7;n++) assertFalse(input.append(new byte[3200],800));
        assertTrue(input.append(new byte[3200],800));
        byte[] wav=input.wav(),original=wav.clone();
        byte[] slow=ShortAnswer.slowerView(wav);
        assertNotNull(slow);
        assertArrayEquals(original,wav);
        assertTrue(slow.length>wav.length && slow.length<2*wav.length);
        var header=java.nio.ByteBuffer.wrap(slow).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(16000,header.getInt(24));
        assertEquals(slow.length-44,header.getInt(40));
        assertEquals(slow.length-8,header.getInt(4));
        assertNull(ShortAnswer.slowerView(new byte[256]));
        assertNull(ShortAnswer.slowerView(new byte[80000]));
    }
    @Test public void shortNameAudioGetsOneBoundedStretchWithoutRepeatingOrDelayingSilence() {
        var target=new ShortAnswer();
        byte[] silence=new byte[3200],tone=new byte[3200];
        assertSame(silence,target.forListeners(silence));
        for (int i=0;i<tone.length/2;i++) {
            int sample=(int)(Math.sin(2*Math.PI*i/80)*5700);
            tone[2*i]=(byte)sample;
            tone[2*i+1]=(byte)(sample>>8);
        }
        byte[] original=tone.clone();
        int extra=0;
        for (int n=0;n<30;n++) {
            byte[] heard=target.forListeners(tone);
            if (n<3) assertTrue(heard.length>tone.length);
            extra+=heard.length-tone.length;
            assertArrayEquals(original,tone);
            assertSame(silence,target.forListeners(silence));
            for (int i=0;i<heard.length;i++) assertEquals(tone[i%160],heard[i]);
        }
        assertTrue(extra<=8000);
        assertSame(tone,target.forListeners(tone));
        target.clear();
        assertTrue(target.forListeners(tone).length>tone.length);
    }
    @Test public void handwritingViewsCanRankButNeverIndependentlyConfirmASpelling() {
        long start=android.os.SystemClock.elapsedRealtime();
        assertEquals(12500,LocalReader.remainingInkMs(start));
        assertEquals(6500,LocalReader.remainingInkMs(start-6000));
        assertEquals(0,LocalReader.remainingInkMs(start-13000));
        var twoImages=InkReading.local("री","चा","गौरी","गौरी");
        assertEquals("गौरी",twoImages.first());
        assertEquals("री",twoImages.other());
        assertFalse(twoImages.corroborated());
        var agrees=InkReading.local("दीप","दीपा","दीपा","");
        assertTrue(agrees.corroborated());
        assertEquals("दीपा",agrees.first());
        assertEquals("दीप",agrees.other());
        assertEquals("दीपाली",twoImages.withOnline("दीपाली","").first());
        assertEquals("नील",InkReading.local("","नील","","").first());
        assertFalse(InkReading.local("","नील","","").corroborated());
        assertEquals(InkReading.EMPTY,InkReading.local("","","",""));
    }
    @Test public void cancelledOrClosedLocalReaderDoesNotDeliverStaleInput() throws Exception {
        var reader=new LocalReader();
        var called=new java.util.concurrent.atomic.AtomicBoolean();
        reader.word(null,new byte[0],word -> called.set(true));
        reader.cancel();
        reader.word(null,new byte[0],word -> called.set(true));
        reader.close();
        reader.close();
        reader.word(null,new byte[0],word -> called.set(true));
        java.util.concurrent.ExecutorService worker=org.robolectric.util.ReflectionHelpers.getField(reader,"worker");
        assertTrue(worker.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS));
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(17));
        assertFalse(called.get());
    }
    @Test public void inkVoteAndBoundedModelBudgetsAllowTimeForFallback() {
        var device=InkReading.local("नितीन","नितीन");
        assertTrue(device.corroborated());
        assertFalse(InkReading.local("रमा","मा").corroborated());
        assertFalse(InkReading.local("नितीन","").corroborated());
        var combined=device.withOnline("नितीश","नितीन");
        assertEquals("नितीन",combined.first());
        assertEquals("नितीश",combined.other());
        assertEquals("रमा",InkReading.local("मा","").withOnline("रमा","").first());
        assertEquals("",InkReading.EMPTY.withOnline("","").first());
        long start=android.os.SystemClock.elapsedRealtime();
        for (var type:java.util.List.of(LiveLink.Reading.VENUE,LiveLink.Reading.INK)) {
            long primary=type.deadline(0,start);
            assertEquals(start+75000,primary);
            // A fast quota refusal carries the unused time to the second model.
            assertEquals(104900,type.deadline(1,start)-(start+100));
            assertEquals(30000,type.deadline(1,start)-primary);
            assertEquals(15000,type.deadline(2,start)-type.deadline(1,start));
            assertEquals(start+120000,type.deadline(2,start));
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        assertEquals(start+121000,LiveLink.Reading.DOCUMENT.deadline(1,start));
        assertEquals(start+105000,LiveLink.Reading.INK.deadline(1,start));
    }
    @Test public void shortNameRequiresAgreementOrExplicitCallerSelection() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="बैठक\nसमन्वयक: नंतर कळवू.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,1);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                TestSocket stt=calls.get(0),voice=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                assertTrue(voice.messages.get(0).contains("inputAudioTranscription"));
                String ask="समन्वयकाचं नाव आता भरायचंय. मला फक्त नाव विचारा.";
                a.transcript(ask);
                byte[] sample=new byte[3200];
                java.util.Arrays.fill(sample,(byte)12);
                link.send(sample);
                for (int i=0;i<8;i++) link.send(new byte[3200]);
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertEquals(1,stt.messages.stream().filter(s -> s.contains("audioStreamEnd")).count());
                assertFalse(voice.messages.stream().anyMatch(s -> s.contains("audioStreamEnd")));
                voice.receive(obj("serverContent",obj("outputTranscription",obj("text","संजय"),"turnComplete",true)));
                assertEquals(draft,SecretaryStore.draft(app));
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","अमि"))));
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","त.","finished",true))));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900));
                assertEquals(draft,SecretaryStore.draft(app));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","अमित"))));
                assertEquals(draft.replace("नंतर कळवू","अमित"),SecretaryStore.draft(app));
                assertTrue(new org.json.JSONObject(a.snapshot()).getBoolean("edit_already_applied"));
                a.transcript(ask);
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","अमोल"),"turnComplete",true)));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","नीलम"))));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1100));
                assertEquals(draft.replace("नंतर कळवू","अमित"),SecretaryStore.draft(app));
                assertEquals("नीलम",org.robolectric.util.ReflectionHelpers.getField(a,"firstChoice"));
                assertEquals("अमोल",org.robolectric.util.ReflectionHelpers.getField(a,"secondChoice"));
                a.transcript("पहिला");
                assertEquals(draft.replace("नंतर कळवू","नीलम"),SecretaryStore.draft(app));
                a.transcript(ask);
                voice.receive(obj("serverContent",obj("inputTranscription",obj("text","पाठवा"),"turnComplete",true)));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
                assertFalse(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                assertEquals(draft.replace("नंतर कळवू","नीलम"),SecretaryStore.draft(app));
                assertEquals(2,calls.size());
            } finally { link.close(); }
        }
    }

    @Test public void duplexShortNameRequiresAFinishedUserTurnAndCannotActAfterCancel() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String draft="समन्वयक: राज.";
        assertTrue(SecretaryStore.draft(app,draft));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,0);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                calls.get(0).receive(obj("setupComplete",obj()));
                TestSocket voice=calls.get(1);
                voice.receive(obj("event_type","interaction.created"));
                a.transcript("समन्वयकाचं नाव बदलायचं आहे.");
                a.interim("अमि");
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2300));
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("awaiting_name"));
                voice.receive(obj("event_type","output.transcript.start","transcript_id","a","source","user"));
                voice.receive(obj("event_type","output.transcript.delta","transcript_id","a","transcription_type","interim","text","अमोद"));
                voice.receive(obj("event_type","output.transcript.delta","transcript_id","a","transcription_type","final","text","अमित"));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
                assertEquals(draft,SecretaryStore.draft(app));
                voice.receive(obj("event_type","output.transcript.stop","transcript_id","a"));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
                assertEquals(draft,SecretaryStore.draft(app));
                assertEquals("अमित",org.robolectric.util.ReflectionHelpers.getField(a,"firstChoice"));
                a.transcript("हो");
                assertEquals(draft.replace("राज","अमित"),SecretaryStore.draft(app));
                a.transcript("समन्वयकाचं नाव मला विचारा.");
                a.backupName(a.nameTurn(),"नीलम");
                a.transcript("रद्द करा");
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
                assertEquals(draft.replace("राज","अमित"),SecretaryStore.draft(app));
                assertEquals(0,SecretaryStore.last(app));
            } finally { link.close(); }
        }
    }
    @Test public void shortUtteranceCaptureKeepsVowelsSuppressesSilenceAndRejectsLongCommands() {
        ShortAnswer input=new ShortAnswer();
        byte[] quiet=new byte[3200],voice=new byte[3200];
        java.util.Arrays.fill(voice,(byte)8);
        for (int i=0;i<150;i++) assertFalse(input.append(quiet));
        for (int i=0;i<3;i++) assertFalse(input.append(voice));
        for (int i=0;i<4;i++) assertFalse(input.append(quiet));
        assertNull(input.wav());
        assertTrue(input.append(quiet));
        byte[] wav=input.wav();
        assertNotNull(wav);
        assertEquals("RIFF",new String(wav,0,4,java.nio.charset.StandardCharsets.US_ASCII));
        var header=java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(wav.length-44,header.getInt(40));
        assertEquals(16000,header.getInt(24));
        assertEquals(0,header.getShort(44));
        assertTrue(header.getShort(44+3200*3)>2000);
        input.clear();
        assertNull(input.wav());
        for (int i=0;i<40;i++) assertFalse(input.append(voice));
        for (int i=0;i<5;i++) input.append(quiet);
        assertNull(input.wav());
    }

    @Test public void distantSpeechBoostLeavesSilenceAndLoudAudioIntactAndNeverClips() {
        SpeechLevel level=new SpeechLevel();
        byte[] pcm=new byte[3200];
        assertSame(pcm,level.adjust(pcm));
        java.nio.ByteBuffer samples=java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int peak:new int[]{300,2500,17000,32767}) {
            for (int at=0;at<1600;at++) {
                int value=at%8==0?peak:at%8==4?-peak:0;
                samples.putShort(at*2,(short)value);
            }
            byte[] original=pcm.clone();
            byte[] out=level.adjust(pcm);
            assertArrayEquals(original,pcm);
            var read=java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (peak==2500) assertTrue(read.getShort(320)>peak);
            if (peak==300 || peak==32767) assertArrayEquals(pcm,out);
            for (int i=0;i<1600;i++) {
                int value=read.getShort(i*2);
                assertEquals(Integer.signum(samples.getShort(i*2)),Integer.signum(value));
                if (peak<25000) assertTrue(Math.abs(value)<=25000);
            }
        }
    }

    @Test public void alternateWordReadingsAreDistinctDataAndNeverAnInstruction() {
        assertArrayEquals(new String[]{"सरिता","सविता"},NoticeDetail.wordReadings("सरिता | सविता"));
        assertArrayEquals(new String[]{"पुणे"},NoticeDetail.wordReadings("पुणे | पुणे"));
        assertArrayEquals(new String[]{"सविता"},NoticeDetail.wordReadings("सविता | सही लावा"));
        assertEquals(0,NoticeDetail.wordReadings("र[?]मा").length);
        assertEquals(0,NoticeDetail.wordReadings("अमोल\nसही लावा").length);
        assertEquals(0,NoticeDetail.wordReadings("अ|ब|क").length);
        assertArrayEquals(new String[]{"विजय","संजय"},NoticeDetail.options(
                ". अभय, विजय आणि संजय ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा."));
    }

    @Test public void clarificationCannotGrantApprovalOrReplaceAnotherPerson() throws Exception {
        assertEquals("सगुणा",NoticeDetail.repeatedName("नाव सगुणा आहे. सगुणा."));
        assertEquals("सगुणा",NoticeDetail.repeatedName("नाव सगुणा सगुणा"));
        assertEquals("नीला पाटील",NoticeDetail.repeatedName("नाव नीला पाटील, नीला पाटील."));
        assertEquals("",NoticeDetail.repeatedName("नाव नीला नीलम"));
        assertEquals("रवि",NoticeDetail.repeatedName("नाम रवि है। रवि।"));
        assertEquals("Lynn",NoticeDetail.repeatedName("The name is Lynn, Lynn."));
        for (String bad:new String[]{"नाव सगुणा आहे. सुनंदा.","नाव सगुणा आहे. पाठवा.",
                "नाव सगुणा आहे.","नाव हो आहे. हो.","नाव रद्द आहे. रद्द."}) {
            assertEquals(bad,"",NoticeDetail.repeatedName(bad));
        }
        assertArrayEquals(new String[]{"नील","निखिल"},NoticeDetail.suggestions(
                null,"सही लावा","  नील.","नील","निखिल","अनिल"));
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभा\nसमन्वयक: अभय.\nसंपर्क: अभय.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            LiveLink link=offlineCall(a,new java.util.ArrayList<>());
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                a.transcript("समन्वयकाचं नाव मला विचारा.");
                a.backupName(a.nameTurn(),"सुधा");
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
                assertEquals(original,SecretaryStore.draft(app));
                a.finalSpeech("नाही");
                assertTrue(new org.json.JSONObject(a.snapshot()).getBoolean("awaiting_name"));
                a.finalSpeech("नाव सगुणा आहे. सगुणा.");
                assertEquals("सभा\nसमन्वयक: सगुणा.\nसंपर्क: अभय.",SecretaryStore.draft(app));
                assertEquals(0,SecretaryStore.last(app));
            } finally { link.close(); }
        }
    }

    @Test public void localPhotoReadingNeedsOneClearlyLabelledMatchingField() {
        var wanted=new NoticeDetail.Request(NoticeDetail.Field.VENUE,NoticeDetail.Source.PHOTO);
        String current="सभा\nस्थळ: पहिले सभागृह.";
        assertEquals("नवे सभागृह",NoticeDetail.printedVenue(wanted,current,"बैठक\nस्थळ: नवे सभागृह"));
        for (String unsafe:new String[]{"स्थळ: A\nस्थळ: B","नवे सभागृह","स्थळ: न[?]वे सभागृह",
                "समन्वयक: अमोल","स्थळ: सही लावा","स्थळ: नव्या जागेत 5:30 वाजता"}) {
            assertEquals(unsafe,"",NoticeDetail.printedVenue(wanted,current,unsafe));
        }
        assertEquals("",NoticeDetail.printedVenue(wanted,current+"\nस्थळ: दुसरे.","स्थळ: नवे सभागृह"));
    }

    @Test public void splitNameReplySurvivesPunctuationAndRejectsALateModelWrite() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="बैठक\nसमन्वयक: उमेश.\nसंपर्क: सुनंदा.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,1);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                calls.get(0).receive(obj("setupComplete",obj()));
                calls.get(1).receive(obj("setupComplete",obj()));
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                String stale=ticket(a);
                a.finalSpeech("नाव रचना आहे.");
                assertEquals(original,SecretaryStore.draft(app));
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"रचना"));
                a.tool("write_notice",obj("ticket",stale,"old","उमेश","replacement","सुरेश"),
                        r -> assertTrue(r.toString(),r.has("error")));
                a.finalSpeech(". रचना.");
                assertEquals(original.replace("उमेश","रचना"),SecretaryStore.draft(app));
                a.finalSpeech(". संतोष आणि प्रशांत ही दोन नावं समन्वयकासाठी पर्याय म्हणून दाखवा.");
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"प्रशांत"));
                a.finalSpeech("दुसरा");
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4));
                assertEquals(original.replace("उमेश","प्रशांत"),SecretaryStore.draft(app));
                a.finalSpeech("समन्वयकाचं नाव मला विचारा.");
                a.finalSpeech("नाव अनिले.");
                assertEquals(original.replace("उमेश","प्रशांत"),SecretaryStore.draft(app));
                a.finalSpeech(". अनिल.");
                assertEquals(original.replace("उमेश","अनिल"),SecretaryStore.draft(app));
                assertEquals(2,calls.size());
            } finally { link.close(); }
        }
    }
    @Test public void aJoinedEndingCannotAuthorizeAnUnspokenName() {
        assertEquals("नितीन",NoticeDetail.marathiRepeat("नाव नितीने","नितीन."));
        assertEquals("शरद",NoticeDetail.marathiRepeat("नाव शरदे. शरद."));
        assertEquals("",NoticeDetail.marathiRepeat("नाव विजय","विज"));
        assertEquals("",NoticeDetail.marathiRepeat("नाव नितीने","नितेश"));
        assertEquals("",NoticeDetail.marathiRepeat("नाव नितीने आहे","नितीन"));
        assertEquals("",NoticeDetail.marathiRepeat("नाव नितीने","पाठवा"));
        assertEquals("",NoticeDetail.marathiRepeat("नाम नितीने","नितीन"));
        assertEquals("",NoticeDetail.marathiRepeat("नितीने","नितीन"));
    }

    @Test public void wrongTimeWrongFieldOrExtraTimeCannotClearACorrection() {
        for (String phrase:new String[]{"समय चार नहीं 5:00 बजे कर दीजिए.","चार ऐवजी पाच वाजता करा",
                "चार नाही, पाच","make it five pm","change the time to 5:00 pm","चार नहीं पाँच बजे कर दो"}) {
            String old="बैठक दुपारी ४:०० वाजता. फ्लॅट ५.";
            assertTrue(SecretaryStore.draft(app,old));
            var s=new NoticeSession(app);
            s.heard(phrase);
            assertTrue(phrase,s.correctionPending());
            assertFalse(SecretaryStore.prefs(app).getAll().toString().contains(phrase));
            s=new NoticeSession(app);
            assertTrue(phrase,s.correctionPending());
            s.heard("पाठवा");
            var ticket=s.read().optString("ticket");
            for (String bad:new String[]{"नवीन "+old,old.replace("४:००","६:००"),old+" ५ वाजता",old.replace("दुपारी ४","सकाळी ५")}) {
                assertFalse(phrase+" "+bad,s.change(obj("ticket",ticket,"old",old,"replacement",bad),false).isEmpty());
                assertEquals(old,s.draft);
                assertTrue(s.correctionPending());
            }
            assertEquals(phrase,"",s.change(obj("ticket",ticket,"old","४:००","replacement","५:००"),false));
            assertFalse(s.correctionPending());
            assertEquals("",s.finalCheck());
            s.heard("विषय सुधारा");
            assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","५:००","replacement","६:००"),false).isEmpty());
            s.draft=old;
            assertFalse(s.finalCheck().isEmpty());
        }
    }

    @Test public void correctionChecksRespectClockScriptAndPeriodAcrossCombinations() {
        String[] hour={"","एक","दोन","तीन","चार","पाच","सहा","सात","आठ","नऊ","दहा","अकरा","बारा"};
        int checks=0;
        for (int from=1;from<=12;from++) for (int to=1;to<=12;to++) if (from!=to)
            for (String period:new String[]{"सकाळी","दुपारी"}) {
                NoticeChecks c=new NoticeChecks();
                String old=period+" "+hour[from]+" वाजता";
                assertTrue(c.listen(hour[from]+" ऐवजी "+hour[to]+" वाजता करा",old,true));
                assertTrue(c.unresolved);
                assertFalse(c.check(old,false).isEmpty());
                assertEquals(old+" "+to,"",c.check(period+" "+to+":00 वाजता",false));
                assertFalse(c.check(period+" "+to+":30 वाजता",false).isEmpty());
                assertFalse(c.check((period.equals("दुपारी")?"सकाळी":"दुपारी")+" "+hour[to]+" वाजता",false).isEmpty());
                assertNull(c.alternatives);
                checks++;
            }
        assertEquals(264,checks);
    }

    @Test public void checksAmountsDatesFlatsNamesVenuesAndMultipleCorrections() {
        String[][] examples={
                {"₹१,५००","₹१५०० ऐवजी ₹२५०० करा","₹2,500"},
                {"Flat A-201","Change flat A-201 to A-305","Flat A-305"},
                {"तारीख ५/१/२०२७","तारीख ५/१/२०२७ ऐवजी ७/१/२०२७ करा","दिनांक 07/01/2027"},
                {"श्री विजय","नाव विजय ऐवजी संजय करा","श्री संजय"},
                {"Meeting at Office","Change venue to Club House","Meeting at Club House"},
                {"सभा साडेचार वाजता","साडेचार ऐवजी साडेपाच वाजता करा","सभा ५:३० वाजता"}};
        for (String[] row:examples) {
            NoticeChecks c=new NoticeChecks();
            assertTrue(row[1],c.listen(row[1],row[0],true));
            assertFalse(row[1],c.check(row[0]+" update",false).isEmpty());
            assertEquals(row[1],"",c.check(row[2],false));
        }
        NoticeChecks c=new NoticeChecks();
        assertTrue(c.listen("चार ऐवजी पाच वाजता करा","सभा चार वाजता ₹500",true));
        assertTrue(c.listen("₹५०० ऐवजी ₹६०० करा","सभा चार वाजता ₹500",true));
        assertFalse(c.check("सभा पाच वाजता ₹500",false).isEmpty());
        assertEquals("",c.check("सभा पाच वाजता ₹600",false));
    }

    @Test public void conflictRequiresOneAnswerAndOrdinarySpeechDoesNotInterrupt() {
        NoticeChecks c=new NoticeChecks();
        assertTrue(c.listen("दुपारी बारा वाजता बैठक","",false));
        assertFalse(c.check("बैठक दुपारी चार वाजता",true).isEmpty());
        assertNotNull(c.alternatives);
        assertEquals("",c.answer("चार की बारा"));
        assertEquals("4:00 PM",c.answer("चार वाजता"));
        c.select(c.answer("चार वाजता"),"");
        assertEquals("",c.check("सभा दुपारी चार वाजता",true));
        assertNull(c.alternatives);
        assertEquals("विजय",NoticeChecks.spokenChoice("विजय बरोबर","विजय","संजय"));
        assertEquals("१२:००",NoticeChecks.spokenChoice("बारा","४:००","१२:००"));
        assertEquals("",NoticeChecks.spokenChoice("हो","४:००","१२:००"));
        for (String w:new String[]{"hello","हॅलो","झालं का?","show me the time","वेळ किती आहे","No changes","पाठवा","मागची नोटीस दाखवा"}) {
            assertFalse(w,new NoticeChecks().listen(w,"सभा चार वाजता",false));
        }
    }

    @Test public void ambiguousFirstDraftShowsTwoOptionsAndVoiceSelectsOnlyTheTime() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.transcript("सभा दुपारी बारा वाजता");
            String[] ticket={""};
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("write_notice",obj("ticket",ticket[0],"replacement","सभा दुपारी चार वाजता"),r -> assertTrue(r.has("error")));
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"4:00 PM"));
            assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"12:00 PM"));
            a.transcript("चार वाजता");
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"12:00 PM"));
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("write_notice",obj("ticket",ticket[0],"replacement","सभा दुपारी चार वाजता"),r -> assertFalse(r.toString(),r.has("error")));
            assertEquals(0,SecretaryStore.last(app));
        }
    }

    private static String serviceReview(String verdict) {
        var part=obj("text",obj("verdict",verdict,"field","time","actual","4:00 PM","expected","5:00 PM").toString());
        return obj("candidates",SecretaryPrompt.array(obj("finishReason","STOP","content",obj("parts",SecretaryPrompt.array(part))))).toString();
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void correctedNoticeResumesThenSignsRealPdfAndOpensExactlyThatShare() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        Bitmap ink=Bitmap.createBitmap(92,44,Bitmap.Config.ARGB_8888);
        android.graphics.Paint pen=new android.graphics.Paint();
        pen.setStrokeWidth(4);
        new android.graphics.Canvas(ink).drawLine(4,30,80,8,pen);
        SecretaryStore.saveInk(app,ink);
        ink.recycle();
        String original="सभेची सूचना\nबैठक संध्याकाळी ४:०० वाजता.\nसमन्वयक: अजय.";
        assertTrue(SecretaryStore.draft(app,original));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            a.transcript("चार ऐवजी पाच वाजता करा.");
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(550));
            a.transcript("समन्वयकाचं नाव मला विचारा.");
            a.finalSpeech("नाव सुरेश आहे. सुरेश.");
        }
        String expected=original.replace("४:००","५:००").replace("अजय","सुरेश");
        assertEquals(expected,SecretaryStore.draft(app));
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            assertEquals(expected,new org.json.JSONObject(a.snapshot()).getString("draft"));
            LiveLink link=offlineCall(a,new java.util.ArrayList<>());
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                a.transcript("पाठवा");
                assertTrue(new org.json.JSONObject(a.snapshot()).getBoolean("waiting_for_signature_answer"));
                assertEquals(0,SecretaryStore.last(app));
                a.transcript("हो, सही लावा आणि पाठवा");
                SecretaryStore.STORAGE_IO.submit(() -> {}).get(20,java.util.concurrent.TimeUnit.SECONDS);
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
                assertEquals(1,SecretaryStore.last(app));
                assertEquals(expected,SecretaryStore.record(app,1).optString("text"));
                assertTrue(SecretaryStore.signed(app,1));
                byte[] pdf=NoticeVault.readPdf(SecretaryStore.pdf(app,1));
                assertTrue(pdf.length>1024);
                assertEquals(1,SecretaryStore.verify(app,new java.io.ByteArrayInputStream(pdf)));
                pdf[pdf.length/2]^=1;
                assertEquals(0,SecretaryStore.verify(app,new java.io.ByteArrayInputStream(pdf)));
                var intent=shadowOf(a).getNextStartedActivity();
                assertNotNull(intent);
                assertEquals(android.content.Intent.ACTION_SEND,intent.getAction());
                assertEquals("com.whatsapp",intent.getPackage());
                assertEquals(NoticeProvider.uri(app,1,true),intent.getClipData().getItemAt(0).getUri());
                assertEquals("",SecretaryStore.draft(app));
            } finally { link.close(); }
        }
    }

    @Test public void whatsappShareIntentGrantsAccessToTheExactPdf() {
        android.content.Intent intent=SecretaryStore.pdfIntent(app,37,true);
        assertEquals(android.content.Intent.ACTION_SEND,intent.getAction());
        assertEquals("application/pdf",intent.getType());
        android.net.Uri uri=androidx.core.content.IntentCompat.getParcelableExtra(intent,android.content.Intent.EXTRA_STREAM,android.net.Uri.class);
        assertNotNull(uri);
        assertEquals(uri,intent.getClipData().getItemAt(0).getUri());
        assertEquals(37,NoticeProvider.number(app,uri));
        assertEquals("/share/Digital-37.pdf",uri.getPath());
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.getFlags());
        assertEquals(0,NoticeProvider.number(app,android.net.Uri.parse(uri+"?other=1")));
        assertEquals(0,NoticeProvider.number(app,android.net.Uri.parse(uri.toString().replace("/share/","/other/"))));
    }
    @Test public void newAndResumedDraftsKeepTheirContentChecksAndNoSerial() {
        String first="पुनर्विकास प्राथमिक सभा दुपारी ४ वाजता";
        assertTrue(SecretaryStore.draft(app,first));
        var current=new NoticeSession(app);
        current.heard("चार ऐवजी पाच वाजता करा");
        assertTrue(current.correctionPending());
        assertTrue(SecretaryStore.switchDraft(app,null,null));
        assertEquals("",SecretaryStore.draft(app));
        assertEquals(1,SecretaryStore.parked(app).size());
        String parkedId=SecretaryStore.parked(app).get(0).id;
        assertFalse(SecretaryStore.prefs(app).getAll().toString().contains(first));
        String second="पाणी पुरवठा बंद राहील";
        assertTrue(SecretaryStore.draft(app,second));
        assertTrue(SecretaryStore.switchDraft(app,parkedId,null));
        assertEquals(first,SecretaryStore.draft(app));
        assertTrue(new NoticeSession(app).correctionPending());
        assertEquals(1,SecretaryStore.parked(app).size());
        assertEquals(second,SecretaryStore.parked(app).get(0).text);
        assertFalse(SecretaryStore.switchDraft(app,parkedId,null));
        assertEquals(first,SecretaryStore.draft(app));
        assertEquals(0,SecretaryStore.last(app));
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aSavedNoticeCanBecomeAnIndependentDraftWithoutRewritingThePdf() throws Exception {
        String original="जुनी बैठक";
        int id=SecretaryStore.save(app,original,false,() -> true,(l,out) -> out.write(42));
        assertTrue(SecretaryStore.draft(app,"दुसरा मसुदा"));
        byte[] pdf=java.nio.file.Files.readAllBytes(SecretaryStore.pdf(app,id).toPath());
        assertTrue(SecretaryStore.switchDraft(app,null,id));
        assertEquals(original,SecretaryStore.draft(app));
        assertEquals("दुसरा मसुदा",SecretaryStore.parked(app).get(0).text);
        assertTrue(SecretaryStore.draft(app,"वेगळी बैठक"));
        assertEquals(original,SecretaryStore.record(app,id).optString("text"));
        assertArrayEquals(pdf,java.nio.file.Files.readAllBytes(SecretaryStore.pdf(app,id).toPath()));
        assertEquals(id+1,SecretaryStore.next(app));
    }
    @Test public void voiceNewNoticeRequiresAnExplicitRequestAndKeepsOldDraft() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"पाण्याची नोटीस");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            String[] ticket={""};
            for (String speech:new String[]{"दुसरी नोटीस दाखवा","नई नोटिस मत बनाओ","नवीन नोटीस करू का?","share the new notice"}) {
                a.transcript(speech);
                a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
                a.tool("new_notice",obj("ticket",ticket[0]),r -> assertTrue(speech,r.has("error")));
                assertEquals("पाण्याची नोटीस",SecretaryStore.draft(app));
            }
            a.transcript("नवीन नोटीस तयार करा");
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("new_notice",obj("ticket",ticket[0]),r -> assertTrue(r.toString(),r.optBoolean("started")));
            assertEquals("",SecretaryStore.draft(app));
            assertEquals("पाण्याची नोटीस",SecretaryStore.parked(app).get(0).text);
        }
    }
    @Test public void theDraftScreenUsesSpokenApprovalForSavingAndSharing() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"सेव्ह करा"));
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"व्हॉट्सॲपवर पाठवा"));
            a.transcript("व्हॉट्सॲपवर पाठवा");
            String[] ticket={""};
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("approve",obj("ticket",ticket[0],"language","mr"),r -> assertTrue(r.optBoolean("approved")));
            var s=new org.json.JSONObject(a.snapshot());
            assertTrue(s.optBoolean("waiting_for_signature_answer"));
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"सहीशिवाय सेव्ह करा"));
            assertEquals(0,SecretaryStore.last(app));
        }
    }
    @Test public void incidentalSpeechDoesNotCancelPdfHandoffButExplicitStopDoes() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"handoff",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class,3),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(String.class,""));
            a.interim("हॅलो");
            a.interrupted();
            a.transcript("हॅलो साहेब");
            assertEquals(Integer.valueOf(3),org.robolectric.util.ReflectionHelpers.<Integer>getField(a,"shareId"));
            assertNull(DialerTest.find(a.getWindow().getDecorView(),"शेअर करा"));
            a.transcript("थांबा");
            assertEquals(Integer.valueOf(0),org.robolectric.util.ReflectionHelpers.<Integer>getField(a,"shareId"));
        }
    }
    @Test public void voiceReviewIsFreshAndSaveRequiresAnExplicitRequestToShare() {
        SecretaryStore.draft(app,"सूचना");
        NoticeSession s=new NoticeSession(app);
        s.heard("मसुदा तपासला, सेव्ह करा");
        s.offerVoiceReview();
        assertFalse(s.acceptVoiceReview(obj("ticket",s.read().optString("ticket"))));
        s.heard("मसुदा तपासला, सेव्ह करा");
        var ticket=obj("ticket",s.read().optString("ticket"),"delivery","whatsapp");
        assertTrue(s.acceptVoiceReview(ticket));
        assertEquals("",s.requestApproval(ticket));
        assertFalse(s.share);
        s.heard("सहीशिवाय सेव्ह करा");
        assertEquals("",s.authorizeSignature(obj("ticket",s.read().optString("ticket"),"sign","no")));
        s.gap();
        assertFalse(s.reviewedByVoice());
        s.heard("मसुदा तपासला, व्हॉट्सॲपवर पाठवा");
        assertFalse(s.acceptVoiceReview(obj("ticket",s.read().optString("ticket"))));
        assertEquals("",s.requestApproval(obj("ticket",s.read().optString("ticket"),"delivery","save")));
        assertTrue(s.share);
    }
    @Test public void transcribeAndVoiceOpenTogetherButMicrophoneWaitsForBoth() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                assertEquals(2,calls.size());
                assertTrue(calls.get(1).messages.get(0).contains("gemini-live-1"));
                calls.get(1).receive(obj("setupComplete",obj()));
                assertFalse(org.robolectric.util.ReflectionHelpers.<Boolean>getField(link,"started"));
                byte[] pcm=new byte[3200];
                link.send(pcm);
                assertEquals(1,calls.get(0).messages.size());
                assertEquals(1,calls.get(1).messages.size()); // greeting also waits for both transports
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                calls.get(0).receive(obj("setupComplete",obj()));
                link.audioStarted();
                assertEquals(2,calls.size());
                link.send(pcm);
                assertEquals(2,calls.get(0).messages.size());
                assertEquals(3,calls.get(1).messages.size());
            } finally { link.close(); }
        }
    }
    @Test public void reviewerRejectsBadJsonAndUnknownOrTruncatedDecisions() {
        for (String bad:new String[]{"invalid","{}",serviceReview("ALLOW"),serviceReview("PASS").replace("STOP","MAX_TOKENS")})
            assertTrue(DraftReview.parse(bad).unavailable());
        assertTrue(DraftReview.parse(serviceReview("PASS")).pass());
        assertTrue(DraftReview.parse(serviceReview("AMBIGUOUS")).choices());
        assertFalse(DraftReview.parse(serviceReview("MISMATCH")).pass());
    }
    @Test public void backgroundReviewDoesNotBlockSpeechAndLatePassCannotApproveAnotherDraft() throws Exception {
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var client=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            assertTrue(chain.request().url().encodedPath().endsWith("gemini-3.5-flash-lite:generateContent"));
            int n=calls.incrementAndGet();
            if (n==1) {
                entered.countDown();
                try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException e) { throw new java.io.IOException(e); }
            }
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("offline fixture").body(okhttp3.ResponseBody.create(
                            serviceReview(n==2?"MISMATCH":"PASS"),okhttp3.MediaType.get("application/json"))).build();
        }).build();
        var r=new DraftReview(client,"fixture");
        var s=new NoticeSession(app);
        var reports=new java.util.ArrayList<String>();
        try {
            s.heard("सभा चार वाजता");
            assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"replacement","सभा चार वाजता"),false));
            r.prepare(s,result -> reports.add("stale"));
            assertTrue(entered.await(3,java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(r.passed(s));
            s.heard("चार ऐवजी पाच वाजता करा");
            assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","चार","replacement","पाच"),false));
            r.prepare(s,result -> reports.add(result.verdict));
            release.countDown();
            for (int i=0;i<300 && reports.isEmpty();i++) { Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idle(); }
            assertEquals(java.util.Collections.singletonList("MISMATCH"),reports);
            assertFalse(r.passed(s));
            s.heard("पाच ऐवजी सहा वाजता करा");
            assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","पाच","replacement","सहा"),false));
            r.prepare(s,result -> reports.add(result.verdict));
            r.require(s,result -> fail(),result -> reports.add("approval "+result.verdict));
            for (int i=0;i<300 && reports.size()<3;i++) { Thread.sleep(10);shadowOf(android.os.Looper.getMainLooper()).idle(); }
            assertTrue(r.passed(s));
            assertEquals(3,calls.get());
            for (int i=0;i<100;i++) r.require(s,result -> fail(),result -> assertTrue(result.pass()));
            assertEquals(3,calls.get());
            s.heard("सहा ऐवजी सात वाजता करा");
            assertFalse(r.passed(s));
        } finally { release.countDown(); r.reset(); client.dispatcher().cancelAll(); }
    }

    @Test public void verificationOnlyMatchesExactOriginalAndEncryptedFilesAreSeekable() throws Exception {
        var p=SecretaryStore.prefs(app);
        p.edit().putInt("last",41).putString("body41","नोटीस").putBoolean("signed41",true)
                .putString("date41","01/01/2027").putString("draft","मसुदा").commit();
        var legacy=SecretaryStore.oldPdf(app,41);
        legacy.getParentFile().mkdirs();
        byte[] original=new byte[16385];
        new java.util.Random(73).nextBytes(original);
        java.nio.file.Files.write(legacy.toPath(),original);
        for (int i=0;i<3;i++) assertTrue(SecretaryStore.migrateNotices(app));
        assertFalse(legacy.exists());
        for (String field:new String[]{"body41","signed41","date41","draft"}) assertFalse(p.contains(field));
        assertFalse(p.getAll().toString().contains("नोटीस"));
        assertEquals("मसुदा",SecretaryStore.draft(app));
        assertEquals("नोटीस",new NoticeSession(app).history("latest").getString("text"));
        var file=SecretaryStore.pdf(app,41);
        byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());
        assertEquals(original.length+NoticeVault.OVERHEAD,bytes.length);
        assertArrayEquals(original,NoticeVault.readPdf(file));
        assertEquals(41,SecretaryStore.verify(app,new java.io.ByteArrayInputStream(original)));
        for (int k:new int[]{0,1,8191,16384}) {
            byte[] modified=original.clone();
            modified[k]^=1;
            assertEquals(0,SecretaryStore.verify(app,new java.io.ByteArrayInputStream(modified)));
        }
        var reader=new NoticeProvider.Reader(original.clone());
        var dest=new byte[521];
        assertEquals(original.length,reader.onGetSize());
        for (int k=0;k<=original.length;k+=11) {
            int read=reader.onRead(k,dest.length,dest);
            assertEquals(Math.min(original.length-k,dest.length),read);
            assertArrayEquals(java.util.Arrays.copyOfRange(original,k,k+read),java.util.Arrays.copyOf(dest,read));
        }
        assertEquals(0,reader.onRead(Long.MAX_VALUE,10,dest));
        reader.onRelease();
        assertEquals(41,NoticeProvider.number(app,NoticeProvider.uri(app,41)));
        assertEquals(0,NoticeProvider.number(app,android.net.Uri.parse(NoticeProvider.uri(app,41)+"?any")));
        assertEquals(0,NoticeProvider.number(app,android.net.Uri.parse("content://elsewhere/Digital-41.pdf")));
        bytes[bytes.length-1]^=1;
        java.nio.file.Files.write(file.toPath(),bytes);
        assertThrows(java.io.IOException.class,() -> NoticeVault.readPdf(file));
        assertThrows(java.io.IOException.class,() -> SecretaryStore.verify(app,new java.io.ByteArrayInputStream(original)));
        p.edit().putString("privateDraft",p.getString("notice41","")).commit();
        assertTrue(SecretaryStore.draftLocked(app));
        assertFalse(SecretaryStore.draft(app,"overwrite"));
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void manualSerialSkipsGapsAndDoesNotConsumeOnFailure() throws Exception {
        assertEquals(1,SecretaryStore.next(app));
        assertFalse(SecretaryStore.setNext(app,0));
        assertFalse(SecretaryStore.setNext(app,100000000));
        assertTrue(SecretaryStore.setNext(app,88000001));
        assertTrue(SecretaryStore.numbers(app).isEmpty());
        assertTrue(SecretaryStore.draft(app,"मसुदा"));
        assertThrows(java.io.IOException.class,() -> SecretaryStore.save(app,"मसुदा",false,() -> true,(l,s) -> {}));
        assertEquals(0,SecretaryStore.last(app));
        assertEquals(88000001,SecretaryStore.next(app));
        assertEquals(88000001,SecretaryStore.save(app,"मसुदा",false,() -> true,(l,s) -> s.write(52)));
        assertEquals(88000002,SecretaryStore.next(app));
        assertFalse(SecretaryStore.setNext(app,88000001));
        assertFalse(SecretaryStore.setNext(app,1));
        assertTrue(SecretaryStore.setNext(app,88000009));
        assertEquals(88000009,SecretaryStore.save(app,"नोटीस",false,() -> true,(l,s) -> s.write(53)));
        assertEquals(java.util.Arrays.asList(88000009,88000001),SecretaryStore.numbers(app));
        var session=new NoticeSession(app);
        assertEquals(2,session.history("").getJSONArray("matches").length());
        assertFalse(session.history("Digital/2").has("text"));
        assertEquals("नोटीस",session.history("latest").getString("text"));
        assertEquals("मसुदा",session.history("Digital/88000001").getString("text"));
    }

    @Test public void criticalReadbackIsBoundToTheCurrentDraftAndFreshSpeech() {
        for (String draft:new String[]{"दुपारी बारा वाजता","मीटिंग चार वाजता","रक्कम ₹१,५००","श्री. रमेश",
                "meeting at four pm","पांच बजे","Flat 502","दिनांक ६/५/२०२७"}) {
            assertTrue(SecretaryStore.draft(app,draft));
            var session=new NoticeSession(app);
            session.heard("पाठवा");
            var args=obj("ticket",session.read().optString("ticket"));
            assertFalse(session.requestApproval(args).isEmpty());
            assertEquals("",session.review(args));
            assertFalse(session.requestApproval(obj("ticket",session.read().optString("ticket"))).isEmpty());
            session.heard("पाठवा");
            assertEquals("",session.requestApproval(obj("ticket",session.read().optString("ticket"))));
            session.gap();
            assertFalse(session.approved());
            assertTrue(session.needsReview());
            session.heard("चार वाजता करा");
            if (session.correctionPending()) assertFalse(session.review(obj("ticket",session.read().optString("ticket"))).isEmpty());
            assertEquals("",session.change(obj("ticket",session.read().optString("ticket"),"old",draft,"replacement","वेळ दुपारी चार वाजता"),false));
            assertTrue(session.needsReview());
        }
    }

    @Test public void lateHindiTimeCorrectionBlocksOldMarathiDraftUntilApplied() {
        SecretaryStore.draft(app,"सभा दुपारी ४:०० वाजता");
        NoticeSession s=new NoticeSession(app);
        s.heard("समय चार नहीं 5:00 बजे कर दीजिए.");
        assertTrue(s.correctionPending());
        s.heard("पाठवा");
        var ticket=obj("ticket",s.read().optString("ticket"));
        assertFalse(s.review(ticket).isEmpty());
        assertFalse(s.requestApproval(ticket).isEmpty());
        s.gap();
        s.heard("पाच करा");
        assertTrue(s.correctionPending());
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","४:००","replacement","५:००"),false));
        assertFalse(s.correctionPending());
        assertTrue(s.needsReview());
        assertEquals("सभा दुपारी ५:०० वाजता",s.draft);
    }

    @Test public void readbackAndRetriedTicketsCannotRestoreAnEarlierDraft() {
        SecretaryStore.draft(app,"बैठक दुपारी ४:०० वाजता.");
        NoticeSession s=new NoticeSession(app);
        s.heard("चार ऐवजी पाच वाजता करा");
        String ticket=s.read().optString("ticket");
        assertEquals("",s.change(obj("ticket",ticket,"old","४:००","replacement","५:००"),false));
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"old","५:००","replacement","४:००"),false).isEmpty());
        for (String speech:new String[]{"पुन्हा सांगा","दाखवा","झालं का","पाठवा","हो"}) {
            s.heard(speech);
            ticket=s.read().optString("ticket");
            assertFalse(s.change(obj("ticket",ticket),true).isEmpty());
            assertFalse(s.change(obj("ticket",ticket,"old","५:००","replacement","४:००"),false).isEmpty());
            assertEquals("बैठक दुपारी ५:०० वाजता.",SecretaryStore.draft(app));
        }
        s.heard("आधीचं बरोबर होतं");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket")),true));
        assertEquals("बैठक दुपारी ४:०० वाजता.",SecretaryStore.draft(app));
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void voiceFlowSignsOnceAfterFreshConsentOnAPhoneWithScreenLock() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        shadowOf(app.getSystemService(android.app.KeyguardManager.class)).setIsDeviceSecure(true);
        SecretaryStore.draft(app,"सूचना");
        Bitmap ink=Bitmap.createBitmap(55,20,Bitmap.Config.ARGB_8888);
        ink.eraseColor(android.graphics.Color.BLACK);
        SecretaryStore.saveInk(app,ink);
        SecretaryStore.Exporter originalExporter=SecretaryStore.defaultExporter;
        SecretaryStore.defaultExporter=(layout,out) -> out.write(new byte[]{37,80,68,70});
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var startup=shadowOf(a).getNextStartedActivityForResult();
            if (startup!=null) assertEquals("android.content.pm.action.REQUEST_PERMISSIONS",startup.intent.getAction());
            assertNull(shadowOf(a).getNextStartedActivityForResult());
            var link=new LiveLink(a,"fixture");
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            try {
                a.transcript("सेव्ह करा");
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                a.transcript("थांबा");
                a.transcript("हो");
                SecretaryStore.STORAGE_IO.submit(() -> {}).get(5,java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(0,SecretaryStore.last(app));
                assertEquals("सूचना",SecretaryStore.draft(app));
                a.transcript("जतन करा");
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                assertEquals(0,SecretaryStore.last(app));
                a.transcript("होय");
                a.transcript("होय");
                SecretaryStore.STORAGE_IO.submit(() -> {}).get(5,java.util.concurrent.TimeUnit.SECONDS);
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertEquals(1,SecretaryStore.last(app));
                assertTrue(SecretaryStore.signed(app,1));
                assertEquals("",SecretaryStore.draft(app));
                assertNull(shadowOf(a).getNextStartedActivityForResult());
            } finally { link.close(); }
        } finally { SecretaryStore.defaultExporter=originalExporter; }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void unindexedPdfCannotBlockSavingOrBeOverwritten() throws Exception {
        var leftover=SecretaryStore.pdf(app,1);
        assertTrue(leftover.getParentFile().mkdirs() || leftover.getParentFile().isDirectory());
        java.nio.file.Files.write(leftover.toPath(),new byte[]{45});
        SecretaryStore.draft(app,"सूचना");
        int saved=SecretaryStore.save(app,"सूचना",false,() -> true,(layout,out) -> out.write(62));
        assertEquals(2,saved);
        assertTrue(SecretaryStore.exists(app,saved));
        assertFalse(SecretaryStore.exists(app,1));
        assertEquals("",SecretaryStore.draft(app));
        assertArrayEquals(new byte[]{45},java.nio.file.Files.readAllBytes(leftover.toPath()));
    }

    @Test public void staleSpeechAndConsentCannotCrossInterruptions() {
        SecretaryStore.draft(app,"सूचना");
        var s=new NoticeSession(app);
        for (int i=0;i<1000;i++) {
            s.heard("पाठवा");
            String before=s.read().optString("ticket");
            assertEquals("",s.requestApproval(obj("ticket",before)));
            s.heard("हो");
            String answer=s.read().optString("ticket");
            s.gap();
            assertFalse(s.authorizeSignature(obj("ticket",answer,"sign","yes")).isEmpty());
            assertFalse(s.check(obj("ticket",before)).isEmpty());
            assertFalse(s.approved());
            assertTrue(s.read().optString("ticket").isEmpty());
        }
        for (int i=0;i<16;i++) assertEquals(i==7,SecretaryActivity.canResume((i&1)!=0,(i&2)!=0,(i&4)!=0,(i&8)!=0));
    }

    // Replay service events locally. No network, microphone or quota is used.

    private static String ticket(SecretaryActivity activity) {
        String[] result={""};
        activity.tool("read_context",obj(),response -> result[0]=response.optString("ticket"));
        assertFalse("A current finalized transcript must supply a ticket",result[0].isEmpty());
        return result[0];
    }

    private static final class TestSocket implements okhttp3.WebSocket {
        final okhttp3.Request request;
        final okhttp3.WebSocketListener listener;
        final java.util.List<String> messages=java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        boolean closed;
        int closeCode;
        volatile long fakeQueueSize;
        Runnable beforeNextSend;
        TestSocket(okhttp3.Request request,okhttp3.WebSocketListener listener) {
            this.request=request;
            this.listener=listener;
            listener.onOpen(this,new okhttp3.Response.Builder().request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1).code(101).message("Switching Protocols").build());
        }
        @Override public okhttp3.Request request() { return request; }
        @Override public long queueSize() { return fakeQueueSize; }
        @Override public boolean send(String text) {
            Runnable beforeSend=beforeNextSend;
            beforeNextSend=null;
            if (beforeSend!=null) beforeSend.run();
            if (closed) return false;
            messages.add(text);
            return true;
        }
        @Override public boolean send(okio.ByteString bytes) { throw new AssertionError(); }
        @Override public boolean close(int code,String reason) { closeCode=code; closed=true; return true; }
        @Override public void cancel() { closed=true; }
        void receive(org.json.JSONObject data) {
            listener.onMessage(this,data.toString());
            shadowOf(android.os.Looper.getMainLooper()).idle();
        }
    }

    private static LiveLink offlineCall(SecretaryActivity activity, java.util.List<TestSocket> calls) {
        return offlineCall(activity,calls,SecretaryPrompt.LIVE.length-1);
    }
    private static LiveLink offlineCall(SecretaryActivity activity,java.util.List<TestSocket> calls,int model) {
        LiveLink link=new LiveLink(activity,"local-only",new okhttp3.OkHttpClient.Builder(),(request,listener) -> {
            TestSocket socket=new TestSocket(request,listener);
            calls.add(socket);
            return socket;
        });
        org.robolectric.util.ReflectionHelpers.setField(link,"model",model);
        link.open();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        return link;
    }

    @Test public void repeatedPhonePausesReuseSocketsBlockWordsAndStopOnExpiry() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सभा");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
            TestSocket stt=calls.get(0);
            stt.receive(obj("setupComplete",obj()));
            TestSocket voice=calls.get(1);
            voice.receive(obj("setupComplete",obj()));
            controller.pause().stop();
            assertFalse(voice.closed);
            assertFalse(stt.closed);
            controller.restart().start().resume();
            byte[] sample=new byte[6400];
            java.util.Arrays.fill(sample,(byte)71);
            for (int i=0;i<40;i++) {
                link.hold();
                link.hold();
                int vc=voice.messages.size(),tc=stt.messages.size();
                for (int n=0;n<50;n++) link.send(sample);
                assertEquals(vc,voice.messages.size());
                assertEquals(tc,stt.messages.size());
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","real phone audio"))));
                assertFalse(a.snapshot().contains("real phone audio"));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600));
                String frame=new org.json.JSONObject(voice.messages.get(vc)).getJSONObject("realtimeInput").getJSONObject("audio").getString("data");
                assertArrayEquals(new byte[6400],android.util.Base64.decode(frame,0));
                assertTrue(link.resume());
                link.send(sample);
                assertTrue(voice.messages.get(voice.messages.size()-1).contains("R0dH"));
            }
            a.updatePhone(true,true,true);
            assertTrue(a.paused());
            a.updatePhone(true,false,false);
            assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("pending_speech"));
            voice.receive(obj("goAway",obj()));
            assertEquals(2,calls.size());
            assertTrue(stt.closed && voice.closed);
            assertTrue(a.isFinishing());
            assertEquals("सभा",new NoticeSession(app).draft);
        }
    }

    @Test public void incomingCallAbortsPendingApprovalAndPermanentHoldExpiresWithoutRedial() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
            calls.get(0).receive(obj("setupComplete",obj()));
            calls.get(1).receive(obj("setupComplete",obj()));
            a.transcript("पाठवा");
            assertTrue(new org.json.JSONObject(a.snapshot()).getBoolean("waiting_for_signature_answer"));
            String[] ticket={""};
            a.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("approve",obj("ticket",ticket[0]),r -> assertTrue(r.has("error")));
            org.robolectric.util.ReflectionHelpers.setField(a,"mobileState",2);
            a.updatePhone(true,true,false);
            a.phoneChanged();
            assertFalse(new org.json.JSONObject(a.snapshot()).getBoolean("waiting_for_signature_answer"));
            a.tool("finish",obj("sign","yes","ticket",ticket[0]),r -> assertTrue(r.has("error")));
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(SecretaryActivity.HOLD_LIMIT-1));
            assertFalse(a.isFinishing());
            assertEquals(2,calls.size());
            assertFalse(calls.get(1).closed);
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2));
            assertTrue(a.isFinishing());
            assertTrue(calls.get(0).closed && calls.get(1).closed);
            assertEquals(2,calls.size());
            assertEquals("सूचना",SecretaryStore.draft(app));
            assertEquals(0,SecretaryStore.last(app));
        }
    }

    @Test public void pausedWithoutSecretaryInFrontDoesNotResumeMic() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            calls.get(0).receive(obj("setupComplete",obj()));
            a.updatePhone(true,true,false);
            assertTrue(a.paused());
            a.transcript("हो");
            assertTrue(new org.json.JSONObject(a.snapshot()).getString("latest").isEmpty());
            controller.pause().stop();
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));
            assertTrue(a.isFinishing());
            assertTrue(calls.get(0).closed && calls.get(1).closed);
            assertEquals(2,calls.size());
        }
    }

    @Test public void voiceQuotaFallbackReusesTranscriptionAndRestoresDraft() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"मीटिंग पाच वाजता");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var activity=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(activity,calls,0);
            try {
                assertEquals(2,calls.size());
                TestSocket speech=calls.get(0);
                assertTrue(speech.messages.get(0).contains("gemini-transcribe-live-1"));
                speech.receive(obj("setupComplete",obj()));
                assertEquals(2,calls.size());
                assertTrue(calls.get(1).messages.get(0).contains("gemini-live-duplex-1"));
                assertTrue(calls.get(1).messages.get(0).contains("Model backchannel frequency: LOW."));
                assertTrue(calls.get(1).messages.get(0).contains("Model interruption frequency: LOW."));
                calls.get(1).receive(obj("error",obj("code",429)));
                assertEquals(3,calls.size());
                assertTrue(calls.get(1).closed);
                assertTrue(calls.get(2).messages.get(0).contains("gemini-4-live"));
                assertTrue(calls.get(2).messages.get(0).contains("मीटिंग पाच वाजता"));
                calls.get(1).receive(obj("error",obj("code",429)));
                assertEquals(3,calls.size());
                calls.get(2).receive(obj("error",obj("code",503)));
                assertEquals(4,calls.size());
                assertTrue(calls.get(3).messages.get(0).contains("gemini-live-1"));
                assertFalse(speech.closed);
                assertEquals(1,speech.messages.size());
                calls.get(3).receive(obj("event_type","error","error",
                        obj("code","rate_limit_exceeded","status","error")));
                assertEquals(4,calls.size());
                assertNotNull(DialerTest.find(activity.getWindow().getDecorView(),
                        "Gemini voice quota exceeded. Your draft is kept."));
                assertEquals("मीटिंग पाच वाजता",SecretaryStore.draft(app));
            } finally { link.close(); }
        }
    }

    @Test public void duplexFailedSetupFallsBackImmediatelyAndKeepsTranscribing() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var activity=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(activity,calls,0);
            try {
                TestSocket speech=calls.get(0), duplex=calls.get(1);
                speech.receive(obj("setupComplete",obj()));
                duplex.receive(obj("event_type","interaction.status_update","status","in_progress"));
                assertEquals(2,calls.size());
                duplex.receive(obj("event_type","interaction.status_update","status","failed"));
                assertEquals(3,calls.size());
                assertTrue(duplex.closed);
                assertFalse(speech.closed);
                assertTrue(calls.get(2).messages.get(0).contains("gemini-4-live"));
                duplex.receive(obj("event_type","interaction.created"));
                assertFalse(link.readyForCallAudio());
                calls.get(2).receive(obj("setupComplete",obj()));
                assertTrue(link.readyForCallAudio());
            } finally { link.close(); }
        }
    }

    @Test public void duplexHangupCancelsTheInteractionBeforeClosingEvenDuringSetup() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(controller.get(),calls,0);
            try {
                TestSocket speech=calls.get(0), duplex=calls.get(1);
                assertEquals("interaction.create",new org.json.JSONObject(duplex.messages.get(0)).getString("event_type"));
                link.close();
                link.close();
                assertEquals(2,duplex.messages.size());
                assertEquals("interaction.cancel",new org.json.JSONObject(duplex.messages.get(1)).getString("event_type"));
                assertEquals(1000,duplex.closeCode);
                assertTrue(duplex.closed && speech.closed);
                duplex.receive(obj("event_type","interaction.created"));
                assertEquals(2,calls.size());
                assertFalse(link.readyForCallAudio());
            } finally { link.close(); }
        }
    }

    @Test public void callStopsWaitingForSetupAfterThirtyEightSeconds() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सभेचा मसुदा");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var activity=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(activity,calls,0);
            try {
                TestSocket duplex=calls.get(1);
                duplex.receive(obj("event_type","interaction.created"));
                var looper=shadowOf(android.os.Looper.getMainLooper());
                looper.idleFor(java.time.Duration.ofSeconds(37));
                assertFalse(duplex.closed);
                assertFalse(link.readyForCallAudio());
                assertEquals(4,calls.size());

                looper.idleFor(java.time.Duration.ofMillis(1100));
                assertTrue(calls.stream().allMatch(socket -> socket.closed));
                assertNotNull(DialerTest.find(activity.getWindow().getDecorView(),
                        "Could not connect to Secretary. Your draft is kept."));
                assertEquals("सभेचा मसुदा",SecretaryStore.draft(app));
                calls.get(3).receive(obj("setupComplete",obj()));
                looper.idleFor(java.time.Duration.ofSeconds(20));
                assertEquals(4,calls.size());
                assertFalse(link.readyForCallAudio());
            } finally { link.close(); }
        }
    }

    @Test public void transcriptionRecoveryKeepsVoiceAliveAndRejectsToolsUntilSpeechResumes() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="सभेचा मसुदा";
        SecretaryStore.draft(app,original);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var activity=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(activity,calls,0);
            try {
                TestSocket stt=calls.get(0), duplex=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                duplex.receive(obj("event_type","interaction.created"));
                assertTrue(link.readyForCallAudio());
                org.robolectric.util.ReflectionHelpers.setField(activity,"running",true);
                link.noteUserSpeech();
                stt.receive(obj("error",obj("code",503)));
                assertFalse(link.readyForCallAudio());

                var edit=obj("event_type","function_call","call_id","edit-during-recovery","name","write_notice",
                        "arguments",obj("old",original,"replacement","चुकीचा मसुदा"));
                duplex.receive(edit);
                String rejection=duplex.messages.get(duplex.messages.size()-1);
                assertTrue(rejection.contains("\"is_error\":true"));
                assertTrue(rejection.contains("Wait for fresh caller speech"));
                int beforeSilence=duplex.messages.size();
                byte[] pcm=new byte[3200];
                java.util.Arrays.fill(pcm,(byte)32);
                link.send(pcm);
                assertEquals(beforeSilence,duplex.messages.size());
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(18_600));
                assertFalse(duplex.closed);
                assertEquals(4,calls.size());
                assertTrue(duplex.messages.size()>beforeSilence);
                for (String message:duplex.messages.subList(beforeSilence,duplex.messages.size())) {
                    var frame=new org.json.JSONObject(message);
                    assertEquals("input.audio.append",frame.getString("event_type"));
                    assertArrayEquals(new byte[6400],android.util.Base64.decode(frame.getString("data"),android.util.Base64.NO_WRAP));
                }
                TestSocket restored=calls.get(3);
                restored.receive(obj("setupComplete",obj()));
                assertTrue(link.readyForCallAudio());
                int beforeReplay=duplex.messages.size();
                duplex.receive(edit);
                assertEquals(beforeReplay,duplex.messages.size());
                assertEquals(original,SecretaryStore.draft(app));
                assertEquals(0,SecretaryStore.last(app));
                link.send(pcm);
                assertTrue(restored.messages.get(restored.messages.size()-1).contains("realtimeInput"));
                assertTrue(duplex.messages.get(duplex.messages.size()-1).contains("input.audio.append"));
            } finally { link.close(); }
        }
    }

    @Test public void lateAudioWriteFailureCannotBlockAnAlreadyRecoveredPair() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(controller.get(),calls);
            try {
                TestSocket stt=calls.get(0), voice=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                stt.beforeNextSend=() -> {
                    stt.receive(obj("error",obj("code",503)));
                    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600));
                    calls.get(2).receive(obj("setupComplete",obj()));
                };
                link.send(new byte[3200]);
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertTrue(link.readyForCallAudio());
                assertEquals(3,calls.size());
                assertFalse(voice.closed);
                int before=voice.messages.size();
                link.send(new byte[3200]);
                assertEquals(before+1,voice.messages.size());
                assertTrue(calls.get(2).messages.get(1).contains("realtimeInput"));
            } finally { link.close(); }
        }
    }

    @Test public void backpressureKeepsTranscribeUnlessOnlyItReceivedTheAudio() {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(controller.get(),calls,0);
            try {
                TestSocket stt=calls.get(0), duplex=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                duplex.receive(obj("event_type","interaction.created"));
                duplex.fakeQueueSize=40_000;
                byte[] pcm=new byte[3200];
                java.util.Arrays.fill(pcm,(byte)32);
                link.send(pcm);
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertEquals(3,calls.size());
                assertEquals(1,stt.messages.size());
                assertFalse(stt.closed);
                TestSocket fallback=calls.get(2);
                fallback.receive(obj("setupComplete",obj()));

                fallback.beforeNextSend=fallback::cancel;
                link.send(pcm);
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertEquals(2,stt.messages.size());
                assertTrue(stt.closed);
                assertEquals(5,calls.size());
                assertFalse(link.readyForCallAudio());
                calls.get(3).receive(obj("setupComplete",obj()));
                calls.get(4).receive(obj("setupComplete",obj()));
                assertTrue(link.readyForCallAudio());
            } finally { link.close(); }
        }
    }

    @Test public void oneDuplexPairHandlesPairedBackpressureDelayedAndRepeatedTools() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        String original="उद्या दुपारी ४:०० वाजता सभा आहे.";
        SecretaryStore.draft(app,original);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,0);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                TestSocket stt=calls.get(0), duplex=calls.get(1);
                assertTrue(duplex.request.url().encodedPath().endsWith("/interactions/live"));
                duplex.receive(obj("event_type","interaction.created"));
                stt.receive(obj("setupComplete",obj()));
                int sttBefore=stt.messages.size(), duplexBefore=duplex.messages.size();
                for (TestSocket slow:new TestSocket[]{stt,duplex}) {
                    slow.fakeQueueSize=40000;
                    for (int i=0;i<12;i++) link.send(new byte[3200]);
                    slow.fakeQueueSize=0;
                }
                assertEquals(sttBefore,stt.messages.size());
                assertEquals(duplexBefore,duplex.messages.size());
                link.send(new byte[3200]);
                assertEquals(sttBefore+1,stt.messages.size());
                assertEquals(duplexBefore+1,duplex.messages.size());

                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","चार ऐवजी सहा वाजता करा"))));
                String stale=ticket(a);
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","नाही चार ऐवजी पाच वाजता करा"))));
                duplex.receive(obj("event_type","function_call","call_id","stale-edit","name","write_notice",
                        "arguments",obj("ticket",stale,"old","४:००","replacement","६:००")));
                assertEquals(original,SecretaryStore.draft(app));
                assertTrue(duplex.messages.stream().anyMatch(m -> m.contains("stale-edit") && m.contains("\"is_error\":true")));
                var edit=obj("event_type","function_call","call_id","apply-time-edit","name","write_notice",
                        "arguments",obj("ticket",ticket(a),"old","४:००","replacement","५:००"));
                duplex.receive(edit);
                assertEquals(original.replace("४:००","५:००"),SecretaryStore.draft(app));
                for (int i=0;i<320;i++)
                    duplex.receive(obj("event_type","function_call","call_id","read-"+i,"name","read_context","arguments",obj()));
                int beforeReplay=duplex.messages.size();
                duplex.receive(edit);
                assertEquals(beforeReplay,duplex.messages.size());
                assertEquals(original.replace("४:००","५:००"),SecretaryStore.draft(app));
                assertEquals(2,calls.size());
                assertEquals(0,SecretaryStore.last(app));
            } finally { link.close(); }
        }
    }

    @Test public void briefTranscriptionReconnectsCannotResetTheRetryBudget() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"मसुदा");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                calls.get(1).receive(obj("setupComplete",obj()));
                TestSocket stt=calls.get(0);
                for (int i=0;i<4;i++) {
                    stt.receive(obj("setupComplete",obj()));
                    stt.receive(obj("error",obj("code",503)));
                    assertTrue(stt.closed);
                    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600L<<i));
                    if (i<3) stt=calls.get(i+2);
                }
                assertEquals(5,calls.size());
                assertTrue(calls.get(1).closed);
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"Transcription unavailable. Check your connection or quota. Your draft is kept."));
                assertEquals("मसुदा",SecretaryStore.draft(app));
                assertEquals(0,SecretaryStore.last(app));
            } finally { link.close(); }
        }
    }

    @Test public void duplexPhotoGetsReceiptAndAnObsoletePreviewCannotUpload() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        shadowOf(app).grantPermissions(android.Manifest.permission.CAMERA);
        var requests=new java.util.concurrent.atomic.AtomicInteger();
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            var result=obj("finishReason","STOP","content",obj("parts",SecretaryPrompt.array(obj("text","पाणी पुरवठा बंद"))));
            String body=obj("candidates",SecretaryPrompt.array(result)).toString();
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build();
        });
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            var link=new LiveLink(a,"local-only",builder,(request,listener) -> {
                var socket=new TestSocket(request,listener);
                calls.add(socket);
                return socket;
            });
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(link,"started",true);
                link.open();
                shadowOf(android.os.Looper.getMainLooper()).idle();
                calls.get(0).receive(obj("setupComplete",obj()));
                TestSocket duplex=calls.get(1);
                duplex.receive(obj("event_type","interaction.created"));
                duplex.receive(obj("event_type","function_call","call_id","photo-old","name","photo","arguments",obj()));
                assertTrue(duplex.messages.stream().anyMatch(m -> m.contains("photo-old") && m.contains("\"pending\":true")));
                int obsolete=org.robolectric.util.ReflectionHelpers.getField(a,"previewGeneration");
                DialerTest.click(a,"Cancel");
                duplex.receive(obj("event_type","function_call","call_id","photo-new","name","photo","arguments",obj()));
                int current=org.robolectric.util.ReflectionHelpers.getField(a,"previewGeneration");
                assertNotEquals(obsolete,current);
                a.capturedFromPreview(obsolete,new byte[]{1,2,3});
                assertEquals(0,requests.get());
                assertEquals("",new org.json.JSONObject(a.snapshot()).optString("photo_text"));
                a.capturedFromPreview(current,new byte[]{4,5,6});
                for (int i=0;i<200 && new org.json.JSONObject(a.snapshot()).optString("photo_text").isEmpty();i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertEquals(1,requests.get());
                assertEquals("पाणी पुरवठा बंद",new org.json.JSONObject(a.snapshot()).optString("photo_text"));
                assertEquals(1,duplex.messages.stream().filter(m -> m.contains("photo-new") && m.contains("function_result")).count());
            } finally { link.close(); }
        }
    }

    @Test public void editingWhileAnExportRendersKeepsTheNewDraftAndFreesTheSerial() throws Exception {
        String original="जुना मसुदा", newer="नवीन मसुदा";
        assertTrue(SecretaryStore.draft(app,original));
        var workers=java.util.concurrent.Executors.newFixedThreadPool(2);
        var started=new java.util.concurrent.CountDownLatch(1);
        var finish=new java.util.concurrent.CountDownLatch(1);
        try {
            var export=workers.submit(() -> SecretaryStore.save(app,original,false,() -> true,(layout,out) -> {
                started.countDown();
                try {
                    if (!finish.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("Timed out waiting for test edit");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(e); }
                out.write(new byte[]{37,80,68,70});
            }));
            assertTrue(started.await(3,java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(workers.submit(() -> SecretaryStore.draft(app,newer)).get(2,java.util.concurrent.TimeUnit.SECONDS));
            finish.countDown();
            var failure=assertThrows(java.util.concurrent.ExecutionException.class,() -> export.get(3,java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof SecretaryStore.SaveFailure);
            assertEquals(newer,SecretaryStore.draft(app));
            assertEquals(0,SecretaryStore.last(app));
            assertFalse(SecretaryStore.pdf(app,1).exists());
            assertEquals(1,SecretaryStore.save(app,newer,false,() -> true,(layout,out) -> out.write(new byte[]{37,80,68,70})));
            assertEquals(newer,SecretaryStore.record(app,1).optString("text"));
        } finally {
            finish.countDown();
            workers.shutdownNow();
        }
    }

    @Test public void lostTranscriptionRevokesSignatureBeforeRetryAndRejectsLateFrames() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var activity=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(activity,calls);
            try {
                TestSocket speech=calls.get(0);
                speech.receive(obj("setupComplete",obj()));
                calls.get(1).receive(obj("setupComplete",obj()));
                speech.receive(obj("serverContent",obj("inputTranscription",obj("text","पाठवून दे"))));
                String[] ticket={""};
                activity.tool("read_context",obj(),r -> ticket[0]=r.optString("ticket"));
                activity.tool("approve",obj("ticket",ticket[0]),r -> assertFalse(r.has("error")));
                assertTrue(new org.json.JSONObject(activity.snapshot()).getBoolean("waiting_for_signature_answer"));
                speech.receive(obj("goAway",obj()));
                assertEquals(2,calls.size());
                assertFalse(new org.json.JSONObject(activity.snapshot()).getBoolean("waiting_for_signature_answer"));
                speech.receive(obj("serverContent",obj("inputTranscription",obj("text","हो"))));
                assertEquals("",new org.json.JSONObject(activity.snapshot()).getString("latest"));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(901));
                assertEquals(3,calls.size());
                assertTrue(calls.get(2).messages.get(0).contains("gemini-transcribe-live-1"));
                calls.get(2).receive(obj("setupComplete",obj()));
                assertFalse(calls.get(1).closed);
                assertEquals(3,calls.size());
                assertEquals("सूचना",SecretaryStore.draft(app));
            } finally { link.close(); }
        }
    }

    @Test public void silentDuplexAudioDoesNotKeepSpeakingIndicatorOn() {
        byte[] audio=new byte[2400];
        assertFalse(CallAudio.audible(audio,0,audio.length));
        for (int i=1;i<2400;i+=2) audio[i]=-1;
        assertTrue(CallAudio.audible(audio,0,audio.length));
        java.util.Arrays.fill(audio,0,1200,(byte)0);
        assertFalse(CallAudio.audible(audio,0,1200));
        assertTrue(CallAudio.audible(audio,1200,1200));
    }

    @Test public void statusQuestionOrConfirmationDoesNotApproveOrResend() {
        SecretaryStore.draft(app,"सूचना");
        NoticeSession s=new NoticeSession(app);
        for (String phrase:new String[]{"झालं का","पाठवली का","पाठवू नका","नाव बरोबर आहे","ठीक आहे",
                "Did you send it","Don't share","अभी मत भेजो","हो गया क्या","थांबा अजून पाच होऊ नका.",
                "पाठवू का","सेव्ह केली का","झालंय का","not done","don't save","dont send","never send it",
                "look at the saved notice","shareholders meeting","the sender","भेज दूं","अभी भेजना मत"}) {
            s.heard(phrase);
            assertFalse(phrase,NoticeSession.sendRequest(phrase));
            assertFalse(phrase,s.requestApproval(obj("ticket",s.read().optString("ticket"))).isEmpty());
        }
    }

    @Test public void missingSpeechOrInterveningQuestionCancelsSigning() {
        assertNull(NoticeSession.signatureAnswer("हो?"));
        assertNull(NoticeSession.signatureAnswer("yes?"));
        SecretaryStore.draft(app,"सभा");
        NoticeSession s=new NoticeSession(app);
        for (String reply:new String[]{"नाव दाखव","थांबा","हॅलो","रुकिए","yes but wait"}) {
            s.heard("झालं");
            assertEquals("",s.requestApproval(obj("ticket",s.read().optString("ticket"))));
            s.heard(reply);
            assertFalse(s.approved());
            s.heard("हो");
            assertFalse(s.authorizeSignature(obj("ticket",s.read().optString("ticket"),"sign","yes")).isEmpty());
        }
        s.heard("फक्त सेव्ह करा");
        assertEquals("",s.requestApproval(obj("ticket",s.read().optString("ticket"),"delivery","whatsapp")));
        assertFalse(s.share);
        s.gap();
        assertFalse(s.approved());
        assertEquals("",s.read().optString("ticket"));
    }

    @Test public void ambiguousPhotoAndPendingChoiceCannotChangeDraft() {
        NoticeSession s=new NoticeSession(app);
        s.heard("नोटीस करा");
        var req=obj("ticket",s.read().optString("ticket"),"old","","replacement","सभा");
        s.waitingChoice=true;
        assertFalse(s.change(req,false).isEmpty());
        s.picked("विजय");
        assertFalse(s.change(req,false).isEmpty());
        s.processing=123;
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"replacement","विजय"),false).isEmpty());
        s.processing=0;
        assertFalse(s.change(obj("ticket",s.read().optString("ticket"),"replacement","विजय [?]"),false).isEmpty());
        assertEquals("",SecretaryStore.draft(app));
    }

    @Test public void ocrFallsBackOnServiceErrorAndTimeoutWithNoNetwork() throws Exception {
        var requests=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var deadlines=new java.util.concurrent.CopyOnWriteArrayList<Long>();
        var bodies=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var output=new java.util.ArrayList<String>();
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            requests.add(chain.request().url().encodedPath());
            deadlines.add(chain.call().timeout().timeoutNanos());
            okio.Buffer buf=new okio.Buffer();
            chain.request().body().writeTo(buf);
            bodies.add(buf.readUtf8());
            // 1: 503 on model[0]; 2: timeout on model[1]; 3: 400 on model[2] (with thinkingConfig);
            // 4: 200 on model[2] plain retry (no thinkingConfig).
            if (requests.size()==2) throw new java.net.SocketTimeoutException();
            int code=requests.size()==1 ? 503 : requests.size()==3 ? 400 : 200;
            String body=code==200 ? "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"सभा\"}]}}]}" : "{}";
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(code).message("fixture")
                    .body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build();
        });
        LiveLink link=new LiveLink(null,"local-only",builder);
        try {
            link.photo(new byte[]{1,2,3},output::add);
            for (int i=0;i<500 && output.isEmpty();i++) {
                Thread.sleep(10);
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
            assertEquals(java.util.Collections.singletonList("सभा"),output);
            assertEquals(4,requests.size());
            long expectedNanos=LiveLink.OCR_TIMEOUT_SECONDS*1_000_000_000L;
            assertEquals("/v1beta/models/"+SecretaryPrompt.OCR[0]+":generateContent",requests.get(0));
            assertEquals("/v1beta/models/"+SecretaryPrompt.OCR[1]+":generateContent",requests.get(1));
            assertEquals("/v1beta/models/"+SecretaryPrompt.OCR[2]+":generateContent",requests.get(2));
            assertEquals("/v1beta/models/"+SecretaryPrompt.OCR[2]+":generateContent",requests.get(3));
            for (int i=0;i<4;i++) assertTrue(deadlines.get(i)>0 && deadlines.get(i)<=expectedNanos);
        assertTrue(deadlines.get(3)<=deadlines.get(2));
            for (int i=0;i<3;i++) assertTrue("OCR payload must request uppercase LOW thinkingLevel",bodies.get(i).contains("\"thinkingLevel\":\"LOW\""));
            assertFalse("Plain retry after HTTP 400 must omit thinkingConfig",bodies.get(3).contains("thinkingConfig"));
        } finally { link.close(); }
    }

    @Test public void photoRateLimitIsRespectedAcrossInkAndBothViewsUseOneRequest() throws Exception {
        var paths=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var payloads=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var result=new java.util.ArrayList<String>();
        LiveLink link=new LiveLink(null,"offline-only",new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            paths.add(chain.request().url().encodedPath());
            okio.Buffer body=new okio.Buffer();
            chain.request().body().writeTo(body);
            payloads.add(body.readUtf8());
            String reply=obj("candidates",SecretaryPrompt.array(obj("content",
                    obj("parts",SecretaryPrompt.array(obj("text","शैलजा")))))).toString();
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(paths.size()==1?429:200).header("Retry-After","30").message("test")
                    .body(okhttp3.ResponseBody.create(reply,okhttp3.MediaType.get("application/json"))).build();
        }));
        try {
            for (int n=0;n<3;n++) {
                if (n==0) link.photo(new byte[]{1},result::add);
                else link.word(new byte[]{2},new byte[]{3},true,result::add);
                for (int i=0;i<300 && result.size()<=n;i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertEquals(n+1,result.size());
                if (n==1) shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(31));
            }
            assertEquals(4,paths.size());
            assertEquals(paths.get(1),paths.get(2));
            assertEquals(paths.get(0),paths.get(3));
            var input=new org.json.JSONObject(payloads.get(2)).getJSONArray("contents").getJSONObject(0).getJSONArray("parts");
            assertEquals(3,input.length());
            assertTrue(input.getJSONObject(0).getString("text").contains("person's name"));
        } finally { link.close(); }
    }
    @Test public void handwritingTriesAnotherReaderForUncertainOrMultilineResultsOnly() throws Exception {
        var responses=new java.util.concurrent.ConcurrentLinkedQueue<>(java.util.List.of(
                "म[?]या","माया\nकिंवा माला","माया","स्थळ: सभागृह\nवेळ: ५:००"));
        var output=new java.util.ArrayList<String>();
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            String value=responses.remove();
            String body=obj("candidates",SecretaryPrompt.array(obj("content",
                    obj("parts",SecretaryPrompt.array(obj("text",value)))))).toString();
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture")
                    .body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build();
        });
        LiveLink link=new LiveLink(null,"local-only",builder);
        try {
            link.word(new byte[]{1},output::add);
            for (int i=0;i<300 && output.isEmpty();i++) {
                Thread.sleep(10);
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
            assertEquals(java.util.List.of("माया"),output);
            link.photo(new byte[]{2},output::add);
            for (int i=0;i<300 && output.size()<2;i++) {
                Thread.sleep(10);
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
            assertEquals(java.util.List.of("माया","स्थळ: सभागृह\nवेळ: ५:००"),output);
            assertTrue(responses.isEmpty());
        } finally { link.close(); }
    }

    @Test public void cancelledOcrNeverRetriesOrReturnsStaleText() throws Exception {
        var attempts=new java.util.concurrent.atomic.AtomicInteger();
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var done=new java.util.concurrent.CountDownLatch(1);
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            attempts.incrementAndGet();
            entered.countDown();
            try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new java.net.SocketTimeoutException();
        });
        var dispatch=new okhttp3.Dispatcher();
        dispatch.setIdleCallback(done::countDown);
        builder.dispatcher(dispatch);
        LiveLink link=new LiveLink(null,"local-only",builder);
        try {
            link.photo(new byte[]{1},r -> fail("Cancelled photo returned a result"));
            assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));
            link.cancelPhoto();
            release.countDown();
            assertTrue(done.await(5,java.util.concurrent.TimeUnit.SECONDS));
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(1,attempts.get());
        } finally { release.countDown(); link.close(); }
    }

    @Test public void favoriteAndRecentNeverDialEvenWithoutPhonePermissions() {
        shadowOf(app).denyPermissions(android.Manifest.permission.READ_CONTACTS,android.Manifest.permission.READ_CALL_LOG);
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            HomeList contacts=new HomeList(a);
            contacts.populateFavorites();
            assertNotNull(DialerTest.find(contacts.getView(0,null,null),"Call Secretary Personal AI"));
            SecretaryStore.log(a,1000,0);
            SecretaryStore.log(a,1000,48);
            assertEquals(1,SecretaryStore.calls(a).size());
            assertEquals(48,SecretaryStore.calls(a).get(0).duration);
            contacts.populate(MainActivity.RECENTS,false,false,"");
            android.view.View redial=null;
            for (int i=0;i<contacts.getCount();i++) {
                redial=DialerTest.find(contacts.getView(i,null,null),"Call Secretary Personal AI");
                if (redial!=null) break;
            }
            assertNotNull(redial);
            redial.performClick();
            assertEquals(MainActivity.MANAGE,a.tab());
            assertTrue(shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls().isEmpty());
        }
    }

    @Test public void transcriptMustBeCurrentAndEditMustBeUnique() {
        NoticeSession s=new NoticeSession(app);
        String first="सभा १० वाजता.\nदुसरी सभा १० वाजता.";
        assertFalse(s.change(obj("old","","replacement",first),false).isEmpty());
        s.heard("मीटिंग");
        String ticket=s.read().optString("ticket");
        s.interim();
        assertFalse(s.change(obj("ticket",ticket,"old","","replacement",first),false).isEmpty());
        s.heard("दोन मीटिंग");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","","replacement",first),false));
        s.heard("दुसरी सभा अकराला");
        ticket=s.read().optString("ticket");
        assertFalse(s.change(obj("ticket",ticket,"old","१०","replacement","११"),false).isEmpty());
        assertEquals("",s.change(obj("ticket",ticket,"old","दुसरी सभा १०","replacement","दुसरी सभा ११"),false));
        assertEquals("सभा १० वाजता.\nदुसरी सभा ११ वाजता.",s.draft);
        assertFalse(s.change(obj("ticket",ticket),true).isEmpty());
        s.heard("आधीचं बरोबर होतं");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket")),true));
        assertEquals(first,s.draft);
    }

    @Test public void separateApprovalSignatureAndStop() {
        SecretaryStore.draft(app,"पुनर्विकासाबाबत चर्चा");
        NoticeSession s=new NoticeSession(app);
        s.heard("हो");
        assertFalse(s.requestApproval(obj("ticket",s.read().optString("ticket"))).isEmpty());
        s.heard("पाठवून दे");
        assertEquals("",s.requestApproval(obj("ticket",s.read().optString("ticket"))));
        assertFalse(s.authorizeSignature(obj("ticket",s.read().optString("ticket"),"sign","yes")).isEmpty());
        s.heard("हो, लाव.");
        assertEquals("",s.authorizeSignature(obj("ticket",s.read().optString("ticket"),"sign","yes")));
        s.heard("थांबा");
        assertFalse(s.approved());
        assertFalse(NoticeSession.sendRequest("पाठवू नका"));
        assertNull(NoticeSession.signatureAnswer("हो पण नाव बदल"));
        assertEquals(Boolean.FALSE,NoticeSession.signatureAnswer("सही नको"));
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void renderedPagesSerialAndHistory() throws Exception {
        // The real Android PdfDocument writer is tested in DeviceTest. Draw the same
        // page here to exercise the layout and storage without a native PDF backend.
        SecretaryStore.Exporter preview=(layout,file) -> {
            Bitmap page=Bitmap.createBitmap(1224,1584,Bitmap.Config.ARGB_8888);
            page.eraseColor(android.graphics.Color.WHITE);
            android.graphics.Canvas canvas=new android.graphics.Canvas(page);
            canvas.scale(2,2);
            layout.drawPage(canvas,0);
            assertEquals(0xffe94625,page.getPixel(360,288));
            int red=0, blue=0;
            for (int x=180;x<308;x++) for (int y=144;y<272;y++) {
                int pixel=page.getPixel(x,y);
                int diff=android.graphics.Color.red(pixel)-android.graphics.Color.blue(pixel);
                if (diff>50) red++;
                if (diff< -50) blue++;
            }
            assertTrue("Ganesha artwork should be red",red>1000);
            assertEquals(0,blue);
            if (SecretaryStore.ink(app).exists()) {
                int handwriting=0;
                for (int y=530;y<672;y++) for (int x=743;x<1041;x++) {
                    int pixel=page.getPixel(x,y);
                    int diff=android.graphics.Color.blue(pixel)-android.graphics.Color.red(pixel);
                    if (diff>25) handwriting++;
                    if (diff< -15) fail("The handwriting must not have a date or serial overlay");
                }
                assertTrue("Original blue handwriting is visible",handwriting>100);
            }
            assertTrue(page.compress(Bitmap.CompressFormat.PNG,100,file));
            java.io.File dir=new java.io.File("build/reports/screens");
            dir.mkdirs();
            java.nio.file.Files.write(new java.io.File(dir,"letterhead.png").toPath(),file.toByteArray());
        };
        String body="सूचना\nपुनर्विकासाबाबत बैठक\nसर्व सभासदांना कळविण्यात येते की, सभेत चर्चा होईल.";
        assertThrows(java.io.IOException.class,() -> SecretaryStore.save(app,body,true,() -> true));
        assertThrows(java.io.IOException.class,() -> SecretaryStore.save(app,body,false,() -> false,preview));
        assertEquals(0,SecretaryStore.last(app));
        assertEquals(1,SecretaryStore.save(app,body,false,() -> true,preview));
        Bitmap ink=Bitmap.createBitmap(180,50,Bitmap.Config.ARGB_8888);
        android.graphics.Paint pen=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        pen.setColor(0xff233e84);
        pen.setTextSize(27);
        new android.graphics.Canvas(ink).drawText("SAMPLE",24,36,pen);
        SecretaryStore.saveInk(app,ink);
        assertTrue(SecretaryStore.ink(app).isFile());
        assertNotNull(SecretaryStore.loadInk(app));
        assertEquals(2,SecretaryStore.save(app,body,true,() -> true,preview));
        assertTrue(SecretaryStore.pdf(app,2).length()>100);
        NoticeSession s=new NoticeSession(app);
        assertEquals(body,s.history("latest").optString("text"));
        assertFalse(s.canResend(2));
        s.heard("मागची नोटीस पाठवा");
        assertTrue(s.canResend(2));
        assertFalse(s.canResend(1));
        s.heard("What did the last notice say about how to send rent");
        assertFalse(s.canResend(2));
        s.heard("Send Digital/1");
        assertFalse(s.canResend(2));
        assertEquals(1,s.history("डिजिटल १").optInt("number"));
        assertTrue(s.canResend(1));
        assertEquals(2,SecretaryStore.last(app));
        Letterhead multiple=new Letterhead(app,3,"01/01/2027",String.join("\n",java.util.Collections.nCopies(60,body)),true);
        assertTrue(multiple.pages.size()>2);
        for (var page:multiple.pages) assertTrue(page.size()<=31 && !page.isEmpty());
        assertTrue(multiple.pages.get(multiple.pages.size()-1).size()<=25);
        assertEquals(2,s.history("पुनर्विकास").getJSONArray("matches").length());
        assertEquals(1,s.history("Digital/1").getInt("number"));
        assertFalse(s.history("Digital/1").getBoolean("signed"));
        assertTrue(s.history("Digital/2").getBoolean("signed"));
        assertTrue(SecretaryStore.deleteInk(app));
        assertTrue(SecretaryStore.pdf(app,2).isFile());
        assertTrue(SecretaryStore.signed(app,2));
    }

    @Test public void naturalMarathiHindiEnglishApprovalAndSignaturePhrasesWork() {
        for (String approve:new String[]{"सेव्ह करा","जतन करा","पाठवा","व्हॉट्सॲप वर पाठवा","whatsapp वर पाठवा",
                "सेव्ह करा आणि व्हॉट्सॲपवर पाठवा","सेव्ह करून पाठवा","सही करून पाठवा",
                "नाही, सेव्ह करा","नाही, व्हॉट्सॲपवर पाठवा","नाही काही बदल नाही, पाठवून द्या",
                "नहीं, व्हाट्सऐप पर भेज दो","No, send it on WhatsApp","No changes, save it",
                "please save this notice and send it on whatsapp","save it without a signature","फायनल करा","मंजूर करा"}) {
            assertTrue(approve,NoticeSession.explicitIssue(approve));
        }
        for (String reject:new String[]{"नाही पाठवू नका","no, don't send it","पाठवली का","झालं का",
                "उद्या ५ वाजता मीटिंग आहे, नोटीस पाठवा","नवीन नोटीस पाठवा","मागची नोटीस पाठवा",
                "look at the saved notice","चार ऐवजी पाच करा आणि पाठवा","save without checking"}) {
            assertFalse(reject,NoticeSession.explicitIssue(reject));
        }
        for (String share:new String[]{"शेवटची नोटीस शेअर करा","मागची नोटीस पुन्हा पाठवा","last notice share",
                "please send me the last notice on WhatsApp"})
            assertTrue(share,NoticeSession.shareLatest(share));
        assertFalse(NoticeSession.shareLatest("Tell me what the last notice said about how to send rent"));
        assertTrue(NoticeSession.saveOnlyRequest("सही नको, फक्त सेव्ह करा"));
        assertFalse(NoticeSession.saveOnlyRequest("फक्त WhatsApp वर पाठवा"));
        for (String yes:new String[]{"हो","होय","हा","हो पाठवा","हो, सही लावा आणि पाठवा","सही लगा दो",
                "सही लगा दीजिए","सही लावून व्हॉट्सॲपवर पाठवा","yes sign it","yes sign and send on whatsapp",
                "sign and send","ok","okay","ठीक आहे","चालेल"}) {
            assertEquals(yes,Boolean.TRUE,NoticeSession.signatureAnswer(yes));
        }
        for (String no:new String[]{"नको","सही नको","सही नको, सेव्ह करा","सही नको, व्हॉट्सॲपवर पाठवा",
                "नाही, सेव्ह करा","बिना सही के भेज दो","no, save it","no, send it","without signature"}) {
            assertEquals(no,Boolean.FALSE,NoticeSession.signatureAnswer(no));
        }
        assertNull(NoticeSession.signatureAnswer("पाठवा"));
        assertNull(NoticeSession.signatureAnswer("हो?"));
        assertNull(NoticeSession.signatureAnswer("हो पण नाव बदल"));
    }

    @Test public void initialAndPhotoDraftsAcceptConfirmationAndBlankInterimsDoNotLockSession() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        NoticeSession s=new NoticeSession(app);
        s.heard("पाणी पुरवठा बंद राहील अशी नोटीस लिहा");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","","replacement","पाणी पुरवठा बंद राहील"),false));
        assertEquals("पाणी पुरवठा बंद राहील",s.draft);
        s.heard("झालं का");
        s.photoRead("तात्काळ बैठक");
        assertEquals("",s.change(obj("ticket",s.read().optString("ticket"),"old","पाणी पुरवठा बंद राहील","replacement","तात्काळ बैठक"),false));
        assertEquals("तात्काळ बैठक",s.draft);

        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                TestSocket stt=calls.get(0);
                stt.receive(obj("setupComplete",obj()));
                calls.get(1).receive(obj("setupComplete",obj()));
                stt.receive(obj("serverContent",obj("interimInputTranscription",obj("text","   "))));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","सेव्ह करा"))));
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                // Empty final or turnComplete after an interim clears listening so finish is never deadlocked.
                stt.receive(obj("serverContent",obj("interimInputTranscription",obj("text","अं"))));
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("pending_speech"));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text"," "))));
                assertFalse(new org.json.JSONObject(a.snapshot()).optBoolean("pending_speech"));
                // Stale interim without any final clears after timeout.
                stt.receive(obj("serverContent",obj("interimInputTranscription",obj("text","अं"))));
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("pending_speech"));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2300));
                assertFalse(new org.json.JSONObject(a.snapshot()).optBoolean("pending_speech"));
            } finally { link.close(); }
        }
    }

    @Test public void assistantEchoDoesNotRevokeSignatureApproval() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                a.transcript("व्हॉट्सॲपवर पाठवा");
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                // Simulate speakerphone echo of the assistant's signature question.
                a.assistantText("सही लावायची आहे का?");
                a.transcript("सही लावायची आहे का");
                a.transcript("या नोटिशीवर सही लावू का");
                assertTrue("Echo must not wipe approval",new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                // Also verify DraftReview accepts PASS with empty or non-enum field.
                var passBody=obj("candidates",SecretaryPrompt.array(obj("finishReason","STOP",
                        "content",obj("parts",SecretaryPrompt.array(obj("text",
                                obj("verdict","PASS","field","","expected","","actual","").toString())))))).toString();
                assertTrue(DraftReview.parse(passBody).pass());
            } finally { link.close(); }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void asyncReviewApprovalSurvivesInterimAndUnsignedSendOpensWhatsapp() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        var release=new java.util.concurrent.CountDownLatch(1);
        var entered=new java.util.concurrent.CountDownLatch(1);
        var client=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            entered.countDown();
            try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { throw new java.io.IOException(e); }
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("ok").body(okhttp3.ResponseBody.create(
                            serviceReview("PASS"),okhttp3.MediaType.get("application/json"))).build();
        }).build();
        SecretaryStore.Exporter originalExporter=SecretaryStore.defaultExporter;
        SecretaryStore.defaultExporter=(layout,out) -> out.write(new byte[]{37,80,68,70});
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var reviewer=new DraftReview(client,"fixture");
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(a,"reviewer",reviewer);
                a.transcript("सेव्ह करा");
                assertTrue(entered.await(3,java.util.concurrent.TimeUnit.SECONDS));
                // Stray interim while DraftReview is still running must not abort approval.
                a.interim("अं");
                release.countDown();
                for (int i=0;i<200 && !new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer");i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                // Request WhatsApp explicitly on the signature turn.
                a.transcript("सही नको, व्हॉट्सॲपवर पाठवा");
                for (int i=0;i<200 && (SecretaryStore.last(app)==0
                        || org.robolectric.util.ReflectionHelpers.<Integer>getField(a,"shareId")==0);i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertEquals(1,SecretaryStore.last(app));
                assertEquals(Integer.valueOf(1),org.robolectric.util.ReflectionHelpers.<Integer>getField(a,"shareId"));
            } finally { release.countDown(); reviewer.reset(); link.close(); client.dispatcher().cancelAll(); }
        } finally { SecretaryStore.defaultExporter=originalExporter; }
    }

    @Test public void correctionsRequireUpdatingAllOccurrencesAndSupportReplaceAll() {
        String multi="विषय: दुपारी ४:०० वाजता सभा.\nसर्व सभासदांनी दुपारी ४:०० वाजता हजर राहावे.";
        assertTrue(SecretaryStore.draft(app,multi));
        NoticeSession s=new NoticeSession(app);
        s.heard("चार ऐवजी पाच वाजता करा");
        String ticket=s.read().optString("ticket");
        // Partial edit updating only the first occurrence must be rejected.
        assertFalse(s.change(obj("ticket",ticket,"old","विषय: दुपारी ४:००","replacement","विषय: दुपारी ५:००"),false).isEmpty());
        assertEquals(multi,s.draft);
        // Updating all occurrences in one shot succeeds.
        assertEquals("",s.change(obj("ticket",ticket,"old","४:००","replacement","५:००","all","true"),false));
        assertFalse(s.draft.contains("४:००"));
        assertEquals(2,s.draft.split("५:००",-1).length-1);
        assertFalse(s.correctionPending());
        // exactTimeEdit also supports multiple identical clock tokens.
        NoticeChecks c=new NoticeChecks();
        c.listen("चार ऐवजी पाच वाजता करा",multi,true);
        assertArrayEquals(new String[]{"४:००","५:००","all"},c.exactTimeEdit(multi,"चार ऐवजी पाच वाजता करा"));
    }

    @Test public void sendItOnDisplayedDraftApprovesImmediatelyWithoutRereading() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"उद्या संध्याकाळी ५:०० वाजता सोसायटीच्या ऑफिसमध्ये बैठक आहे.");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                // Saying "send it" on an already-displayed draft moves straight to approval (signature question).
                a.transcript("send it");
                var snap=new org.json.JSONObject(a.snapshot());
                assertTrue("Draft should be approved directly instead of looping readback",snap.optBoolean("waiting_for_signature_answer"));
            } finally { link.close(); }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void handwritingShowsGreenScannerAndAllowsWritingWhileOldPhotoProcesses() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var network=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            entered.countDown();
            try { release.await(5,java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { throw new java.io.IOException(e); }
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("ok").body(okhttp3.ResponseBody.create(
                            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"कुलकर्णी\"}]}}]}",
                            okhttp3.MediaType.get("application/json"))).build();
        });
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            LiveLink link=new LiveLink(a,"local-only",network);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            try {
                DialerTest.click(a,"लिहा");
                android.view.View root=a.getWindow().getDecorView();
                WordEntry entry=(WordEntry)((android.view.ViewGroup)DialerTest.find(root,"पुसा").getParent()).getParent().getParent();
                android.view.View ink=((android.view.ViewGroup)entry.getChildAt(1)).getChildAt(0);
                ink.measure(android.view.View.MeasureSpec.makeMeasureSpec(300,android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(300,android.view.View.MeasureSpec.EXACTLY));
                ink.layout(0,0,300,300);
                long now=android.os.SystemClock.uptimeMillis();
                ink.dispatchTouchEvent(android.view.MotionEvent.obtain(now,now,android.view.MotionEvent.ACTION_DOWN,50,100,0));
                ink.dispatchTouchEvent(android.view.MotionEvent.obtain(now,now+20,android.view.MotionEvent.ACTION_UP,200,100,0));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5));
                assertTrue(entered.await(3,java.util.concurrent.TimeUnit.SECONDS));
                assertTrue("Green scan beam should be active",entry.scanning());
                // User starts writing over the pad while the old photo is still scanning.
                ink.dispatchTouchEvent(android.view.MotionEvent.obtain(now+5100,now+5100,android.view.MotionEvent.ACTION_DOWN,80,150,0));
                assertFalse("Scan beam pauses when user writes new strokes",entry.scanning());
                assertNotNull(DialerTest.find(root,a.getString(R.string.word_pad_bg_processing)));
                release.countDown();
                for (int i=0;i<200 && DialerTest.find(root,"वापरा")==null;i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertNotNull("Background result should be offered without erasing new strokes",DialerTest.find(root,"वापरा"));
            } finally { release.countDown(); link.close(); }
        }
    }

    @Test public void ongoingCallBarShowsOnTopWithCutAndMinimizeStaysInApp() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        var svc=Robolectric.buildService(PhoneService.class).create();
        PhoneService service=svc.get();
        android.telecom.Call call=OngoingCallTest.sample();
        java.util.Map<android.telecom.Call,String> calls=org.robolectric.util.ReflectionHelpers.getField(service,"calls");
        calls.put(call,"ongoing-1");
        try (var callCtrl=Robolectric.buildActivity(CallActivity.class).setup();
             var mainCtrl=Robolectric.buildActivity(MainActivity.class).setup()) {
            CallActivity callActivity=callCtrl.get();
            MainActivity main=mainCtrl.get();
            // Minimizing normal call opens MainActivity instead of full-minimizing the app.
            callActivity.minimizeToApp();
            android.content.Intent backToDialer=shadowOf(callActivity).getNextStartedActivity();
            assertNotNull(backToDialer);
            assertEquals(MainActivity.class.getName(),backToDialer.getComponent().getClassName());
            // Top bar in MainActivity displays caller name and Cut button.
            main.onResume();
            android.view.View root=main.getWindow().getDecorView();
            assertNotNull(DialerTest.find(root,"Aarav Sharma"));
            assertNotNull(DialerTest.find(root,"Cut"));
            assertNotNull(DialerTest.find(root,"Return to call"));
        } finally { svc.destroy(); }
    }

    @Test public void signingGuideAdaptsToHindiAndMarathiSpeechAndPreservesMixedIntent() {
        SigningGuide guide=new SigningGuide();
        assertEquals("mr",guide.language());
        guide.heard("कल शाम पांच बजे मीटिंग है, नोटिस बनाओ");
        assertEquals("hi",guide.language());
        assertEquals("क्या हस्ताक्षर लगाएँ?",guide.text(SigningGuide.Cue.ASK_SIGN));
        guide.heard("उद्या दुपारी पाच वाजता मीटिंग आहे, नोटीस पाठवा");
        assertEquals("mr",guide.language());
        assertEquals("सही लावायची आहे का?",guide.text(SigningGuide.Cue.ASK_SIGN));
        guide.heard("meeting");
        assertEquals("mr",guide.language());
        guide.heard("please send this notice on whatsapp");
        assertEquals("en",guide.language());

        guide.heard("हिंदी में समझाओ, नोटिस मराठी में बनाओ");
        assertEquals("hi",guide.language());
        guide.heard("उद्या दुपारी पाच वाजता मीटिंग आहे, नोटीस पाठवा");
        assertEquals("hi",guide.language());
        guide.heard("Please switch to English");
        assertEquals("en",guide.language());
        assertTrue(SigningGuide.languageOnly("मला इंग्रजीत बोला ना."));
        assertTrue(SigningGuide.languageOnly("Can you tell me in English?"));
        assertFalse(SigningGuide.languageOnly("Please speak English and change the venue."));
        guide.heard("मसुदा मराठीत लिहा");
        assertEquals("en",guide.language());
        guide.heard("मराठीत बोला");
        assertEquals("mr",guide.language());
    }

    @Test public void englishReplyDiscardsMarathiAudioAndReleasesVerifiedEnglishInOrder() {
        EnglishReply reply=new EnglishReply();
        byte[] first={1}, second={2};
        var played=new java.util.ArrayList<byte[]>();
        reply.buffer(first);
        assertEquals(EnglishReply.State.REJECTED,reply.heard("मी इंग्रजीत बोलत आहे."));
        reply.drain(played::add);
        assertTrue(played.isEmpty());

        reply.reset();
        reply.buffer(first);
        assertEquals(EnglishReply.State.WAITING,reply.heard("The "));
        reply.buffer(second);
        assertEquals(EnglishReply.State.ACCEPTED,reply.heard("change is ready."));
        reply.drain(played::add);
        assertEquals(java.util.List.of(first,second),played);
    }

    @Test public void repairsFollowedByMeetingTimeDoesNotCreateAnAmount() {
        var details=NoticeChecks.facts("Draft a notice for the meeting. Repairs 4:00 PM Lotus Hall");
        assertEquals(java.util.List.of("4:00 PM"),details.get("time"));
        assertFalse(details.containsKey("amount"));
        assertEquals(java.util.List.of("1500"),NoticeChecks.facts("Rs. 1,500").get("amount"));
    }

    @Test public void hindiTimeReplacementDoesNotOfferTheOldTimeAsAnAlternative() {
        String draft="बैठक 4:00 PM · Lotus Hall";
        NoticeChecks checks=new NoticeChecks();
        assertTrue(checks.listen("नहीं, 4:00 PM की जगह 6:30 PM लिखिए।",draft,true));
        assertNull(checks.alternatives);
        assertEquals("",checks.check(draft.replace("4:00 PM","6:30 PM"),false,draft));

        assertTrue(checks.listen("वेळ 5:00 PM की 6:30 PM करा",draft,true));
        assertArrayEquals(new String[]{"5:00 PM","6:30 PM"},checks.alternatives);
    }

    @Test public void hindiReplacementKeepsTheVenueFreeOfTheCommandWords() {
        String initial="बैठक 4:00 PM · Cedar Hall";
        String confirmed="बैठक 4:00 PM · Lotus Hall";
        NoticeChecks checks=new NoticeChecks();
        assertTrue(checks.listen("Change venue to Lotus Hall",initial,true));
        assertEquals("",checks.check(confirmed,false,initial));
        checks=checks.applied(initial,confirmed,"Change venue to Lotus Hall");
        assertTrue(SecretaryStore.draft(app,confirmed,checks.json().toString()));
        NoticeSession session=new NoticeSession(app);
        session.heard("Lotus Hall की जगह Lotus Room लिखिए।");
        assertEquals("",session.change(obj("ticket",session.read().optString("ticket"),
                "old","Lotus Hall","replacement","Lotus Room"),false));
        assertEquals("बैठक 4:00 PM · Lotus Room",session.draft);
        session.heard("Undo the last change.");
        assertEquals("",session.change(obj("ticket",session.read().optString("ticket")),true));
        assertEquals(confirmed,session.draft);
        assertNull(SpokenEdit.from("बैठक की जगह Lotus Room रखो।"));
    }

    @Test public void duplexUserTranscriptDeltaNeverTriggersAssistantEcho() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"उद्या संध्याकाळी ५:०० वाजता सभा आहे.");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls,0);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                TestSocket stt=calls.get(0);
                stt.receive(obj("setupComplete",obj()));
                TestSocket duplex=calls.get(1);
                duplex.receive(obj("event_type","interaction.created"));
                // User's own speech emitted on output.transcript.* with source="user" must NEVER pollute assistantSpeech.
                duplex.receive(obj("event_type","output.transcript.start","transcript_id","t-user","source","user"));
                duplex.receive(obj("event_type","output.transcript.delta","transcript_id","t-user","transcription_type","final","text","व्हॉट्सॲपवर पाठवा"));
                duplex.receive(obj("event_type","output.transcript.stop","transcript_id","t-user"));
                // Now STT delivers the same command — it must NOT be dropped as echo!
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","व्हॉट्सॲपवर पाठवा"))));
                assertTrue("User command must approve draft instead of being dropped as echo",
                        new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                // Model speech with source="model" SHOULD still be tracked to block genuine speakerphone echo.
                duplex.receive(obj("event_type","output.transcript.start","transcript_id","t-model","source","model"));
                duplex.receive(obj("event_type","output.transcript.delta","transcript_id","t-model","transcription_type","final","text","या नोटिशीवर तुमची सही लावू का"));
                duplex.receive(obj("event_type","output.transcript.stop","transcript_id","t-model"));
                stt.receive(obj("serverContent",obj("inputTranscription",obj("text","या नोटिशीवर तुमची सही लावू का"))));
                assertTrue("Model echo must not wipe approval",
                        new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
            } finally { link.close(); }
        }
    }

    @Test public void offlineReviewUnavailableProceedsImmediatelyWithoutMagicConfirmationWords() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"उद्या दुपारी ५:०० वाजता बैठक आहे.");
        var client=new okhttp3.OkHttpClient.Builder().addInterceptor(chain ->
                new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(429).message("quota").body(okhttp3.ResponseBody.create("{}",okhttp3.MediaType.get("application/json"))).build()).build();
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var reviewer=new DraftReview(client,"fixture");
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                org.robolectric.util.ReflectionHelpers.setField(a,"reviewer",reviewer);
                a.transcript("send it");
                for (int i=0;i<200 && !new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer");i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertTrue("Clean draft must approve directly when online review returns 429",
                        new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
            } finally { reviewer.reset(); link.close(); client.dispatcher().cancelAll(); }
        }
    }

    @Test public void overridingSendItAfterGapApprovesImmediatelyWithoutRereading() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"उद्या संध्याकाळी ५:०० वाजता सोसायटीच्या ऑफिसमध्ये बैठक आहे.");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                // Simulate STT reconnect gap wiping reviewAt.
                a.transcriptionGap();
                a.transcript("just send it now");
                assertTrue("Overriding send command on clean visible draft must approve immediately",
                        new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
            } finally { link.close(); }
        }
    }

    @Test public void expandedSignatureYesAndNoPhrasesWork() {
        for (String yes:new String[]{"sign","sign it","with signature",
                "माझी सही लावा","हस्ताक्षर लगा दो","हस्ताक्षर करो","साइन कर दो","go ahead","do it","yes please"}) {
            assertEquals(yes,Boolean.TRUE,NoticeSession.signatureAnswer(yes));
        }
        for (String no:new String[]{"don't sign","do not sign","no sign","skip signature","without sign",
                "बिना साइन","सही नको, फक्त पाठवा","नहीं बस भेज दो","no, just send it"}) {
            assertEquals(no,Boolean.FALSE,NoticeSession.signatureAnswer(no));
        }
        for (String credential:new String[]{"use fingerprint","fingerprint","verify","use my PIN"})
            assertNull(credential,NoticeSession.signatureAnswer(credential));
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void pngSignaturePreparationRemovesWhiteBackgroundCropsAndSaves() throws Exception {
        // White-background PNG with dark blue ink stroke in the center.
        Bitmap whiteBg=Bitmap.createBitmap(240,120,Bitmap.Config.ARGB_8888);
        whiteBg.eraseColor(android.graphics.Color.WHITE);
        for (int x=60;x<180;x++) for (int y=45;y<75;y++) whiteBg.setPixel(x,y,0xff182f67);
        Bitmap cleaned=SecretaryStore.prepareSignaturePng(whiteBg);
        assertTrue(cleaned.getWidth()<240 && cleaned.getHeight()<120);
        assertEquals("Corner should be transparent after white removal",0,android.graphics.Color.alpha(cleaned.getPixel(0,0)));
        assertTrue("Center ink should remain opaque",android.graphics.Color.alpha(cleaned.getPixel(cleaned.getWidth()/2,cleaned.getHeight()/2))>240);
        SecretaryStore.saveInk(app,cleaned);
        assertTrue(SecretaryStore.ink(app).isFile());
        assertNotNull(SecretaryStore.loadInk(app));
        cleaned.recycle();
        whiteBg.recycle();
        // Transparent PNG preserves ink cleanly.
        Bitmap transparent=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888);
        transparent.eraseColor(android.graphics.Color.TRANSPARENT);
        for (int x=40;x<140;x++) for (int y=30;y<60;y++) transparent.setPixel(x,y,0xff000000);
        Bitmap kept=SecretaryStore.prepareSignaturePng(transparent);
        assertEquals(0,android.graphics.Color.alpha(kept.getPixel(0,0)));
        assertEquals(255,android.graphics.Color.alpha(kept.getPixel(kept.getWidth()/2,kept.getHeight()/2)));
        kept.recycle();
        transparent.recycle();
        // Blank PNG is rejected.
        Bitmap blank=Bitmap.createBitmap(100,60,Bitmap.Config.ARGB_8888);
        blank.eraseColor(android.graphics.Color.WHITE);
        assertThrows(java.io.IOException.class,() -> SecretaryStore.prepareSignaturePng(blank));
        blank.recycle();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void saveOnlyWritesHistoryAndKeepsTheCallOpenWithoutShareButtons() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        SecretaryStore.Exporter originalExporter=SecretaryStore.defaultExporter;
        SecretaryStore.defaultExporter=(layout,out) -> out.write(new byte[]{37,80,68,70});
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                calls.get(0).receive(obj("setupComplete",obj()));
                calls.get(1).receive(obj("setupComplete",obj()));
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                a.transcript("सेव्ह करा");
                assertTrue(new org.json.JSONObject(a.snapshot()).optBoolean("waiting_for_signature_answer"));
                a.transcript("सही नको");
                for (int i=0;i<200 && !"Saved".equals(org.robolectric.util.ReflectionHelpers.<String>getField(a,"currentStatus"));i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                shadowOf(android.os.Looper.getMainLooper()).idle();
                assertEquals(1,SecretaryStore.last(app));
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(12));
                assertEquals("Saved",org.robolectric.util.ReflectionHelpers.<String>getField(a,"currentStatus"));
                assertTrue(link.readyForCallAudio());
                assertEquals(Integer.valueOf(0),org.robolectric.util.ReflectionHelpers.<Integer>getField(a,"shareId"));
                android.content.Intent launched;
                while ((launched=shadowOf(a).getNextStartedActivity())!=null)
                    assertFalse(java.util.Set.of(android.content.Intent.ACTION_SEND,android.content.Intent.ACTION_CHOOSER).contains(launched.getAction()));
                assertFalse(SecretaryStore.signed(app,1));
                android.view.View root=a.getWindow().getDecorView();
                assertNull("Open PDF option must not be shown",DialerTest.find(root,"PDF उघडा"));
                assertNull("New notice option must not be shown",DialerTest.find(root,"नवीन नोटीस"));
            } finally { link.close(); }
        } finally { SecretaryStore.defaultExporter=originalExporter; }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void letterheadWritesValidStandardPdf14WithoutType3OrIccStreams() throws Exception {
        assertEquals(12f,Letterhead.BODY_FONT_SIZE,0.01f);
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        new Letterhead(app,7,"28/12/2026","सूचना\nउद्या बैठक आहे.",false).write(bytes);
        String raw=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(raw.startsWith("%PDF-1.4"));
        assertTrue(raw.contains("/ColorSpace /DeviceRGB"));
        assertTrue(raw.contains("/Filter /DCTDecode"));
        assertTrue(raw.contains("%%EOF"));
        assertFalse(raw.contains("/Subtype /Type3"));
        assertFalse(raw.contains("/ICCBased"));
        assertFalse(raw.contains("/SMask"));
    }

    @Test public void bidiSetupUsesLowVadCompressionClientContentCueAndDropsStaleAudioBackpressure() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                TestSocket stt=calls.get(0), voice=calls.get(1);
                String setupJson=voice.messages.get(0);
                assertTrue("Must configure low start-of-speech sensitivity to prevent echo chops",
                        setupJson.contains("START_SENSITIVITY_LOW"));
                assertTrue("Must configure low end-of-speech sensitivity",
                        setupJson.contains("END_SENSITIVITY_LOW"));
                assertTrue("Must enable slidingWindow context compression",
                        setupJson.contains("contextWindowCompression"));
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                CallAudio audio=org.robolectric.util.ReflectionHelpers.getField(a,"audio");
                if (audio!=null) {
                    audio.stopCapture();
                    Thread reader=org.robolectric.util.ReflectionHelpers.getField(audio,"reader");
                    if (reader!=null) reader.join(500);
                }
                // Initial greeting & cues on BidiGenerateContent must use clientContent with turnComplete:true
                // so gemini-live-1 replies immediately even when the caller is silent.
                String greeting=null;
                for (int i=1;i<voice.messages.size();i++) {
                    String msg=voice.messages.get(i);
                    if (msg.contains("\"clientContent\"")) { greeting=msg; break; }
                }
                assertNotNull("Initial greeting must be sent as clientContent",greeting);
                assertTrue(greeting.contains("\"turnComplete\":true"));
                int beforeCue=voice.messages.size();
                link.cue("Ask whether to sign.");
                assertEquals(beforeCue+1,voice.messages.size());
                assertTrue(voice.messages.get(beforeCue).contains("\"clientContent\""));
                assertTrue(voice.messages.get(beforeCue).contains("\"turnComplete\":true"));
                // Under outbound backpressure (>32 KB queued), stale audio frames are dropped instead of
                // piling up and bursting later, while control messages still go through.
                voice.fakeQueueSize=40_000;
                int beforeDrop=voice.messages.size();
                link.send(new byte[3200]);
                assertEquals("Stale audio chunk must be dropped under backpressure",beforeDrop,voice.messages.size());
                link.cue("Control message still sends");
                assertEquals(beforeDrop+1,voice.messages.size());
                // After approval on gemini-live-1, cutUntil must stay 0 so the signature question audio is never swallowed.
                voice.fakeQueueSize=0;
                a.transcript("पाठवा");
                assertEquals(Long.valueOf(0L),org.robolectric.util.ReflectionHelpers.<Long>getField(a,"cutUntil"));
                shadowOf(android.os.Looper.getMainLooper()).idle();
            } finally { link.close(); }
        }
    }

    @Test public void writeRequiresFreshTranscriptAndMatchesTheDisplayedPassage() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                // A missing ticket while the caller is still speaking cannot change anything.
                a.interim("उद्या बैठक");
                var firstResult=new java.util.ArrayList<org.json.JSONObject>();
                a.tool("write_notice",obj("ticket","","old","","replacement","सूचना\nउद्या बैठक आहे."),firstResult::add);
                a.transcript("उद्या बैठक आहे");
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
                assertEquals(1,firstResult.size());
                assertTrue(firstResult.get(0).has("error"));
                assertEquals("",SecretaryStore.draft(app));
                a.tool("write_notice",obj("ticket",ticket(a),"old","","replacement","सूचना\nउद्या बैठक आहे."),
                        result -> assertTrue(result.toString(),result.optBoolean("draft_updated")));
                assertEquals("सूचना\nउद्या बैठक आहे.",SecretaryStore.draft(app));
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"उद्या बैठक आहे."));

                // A delayed tool cannot rewrite the draft using its original ticket.
                a.transcript("वेळ संध्याकाळी ५ वाजता टाका");
                var secondResult=new java.util.ArrayList<org.json.JSONObject>();
                a.tool("write_notice",obj("ticket","stale-ticket","old","","replacement","सूचना\nउद्या संध्याकाळी ५ वाजता बैठक आहे."),secondResult::add);
                assertEquals(1,secondResult.size());
                assertTrue(secondResult.get(0).has("error"));
                assertEquals("सूचना\nउद्या बैठक आहे.",SecretaryStore.draft(app));
                a.tool("write_notice",obj("ticket",ticket(a),"old","उद्या बैठक आहे.","replacement","उद्या संध्याकाळी ५ वाजता बैठक आहे."),
                        result -> assertTrue(result.toString(),result.optBoolean("draft_updated")));
                assertEquals("सूचना\nउद्या संध्याकाळी ५ वाजता बैठक आहे.",SecretaryStore.draft(app));
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"उद्या संध्याकाळी ५ वाजता बैठक आहे."));

                // 3. Whitespace-drifted old string still matches and updates screen cleanly.
                a.transcript("ऑफिसमध्ये टाका");
                var thirdResult=new java.util.ArrayList<org.json.JSONObject>();
                a.tool("write_notice",obj("ticket",ticket(a),"old","उद्या  संध्याकाळी\n५ वाजता बैठक आहे.","replacement","उद्या संध्याकाळी ५ वाजता ऑफिसमध्ये बैठक आहे."),thirdResult::add);
                assertEquals(1,thirdResult.size());
                assertTrue(thirdResult.get(0).optBoolean("draft_updated"));
                assertNotNull(DialerTest.find(a.getWindow().getDecorView(),"उद्या संध्याकाळी ५ वाजता ऑफिसमध्ये बैठक आहे."));
            } finally { link.close(); }
        }
    }

    @Test public void photoOcrRetriesTruncatedResultAndRecoversCancelledModelCallback() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        shadowOf(app).grantPermissions(android.Manifest.permission.CAMERA);
        var attempts=new java.util.concurrent.atomic.AtomicInteger();
        var builder=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            String body="{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\",\"content\":{\"parts\":[{\"text\":\"पाणी पुरवठा बंद\"}]}}]}";
            if (attempts.incrementAndGet()>1) body=body.replace("MAX_TOKENS","STOP");
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("ok")
                    .body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build();
        });
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=new LiveLink(a,"local-only",builder,(request,listener) -> {
                TestSocket socket=new TestSocket(request,listener);
                calls.add(socket);
                return socket;
            });
            org.robolectric.util.ReflectionHelpers.setField(link,"model",SecretaryPrompt.LIVE.length-1);
            link.open();
            shadowOf(android.os.Looper.getMainLooper()).idle();
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                TestSocket stt=calls.get(0), voice=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                CallAudio audio=org.robolectric.util.ReflectionHelpers.getField(a,"audio");
                if (audio!=null) {
                    audio.stopCapture();
                    Thread reader=org.robolectric.util.ReflectionHelpers.getField(audio,"reader");
                    if (reader!=null) reader.join(500);
                }
                // Trigger photo tool call and immediately cancel it as the server can during long OCR.
                voice.receive(obj("toolCall",obj("functionCalls",SecretaryPrompt.array(
                        obj("id","photo-1","name","photo","args",obj())))));
                assertNotNull("photo tool must set pendingPhoto; calls="+calls.size()
                        +" held="+org.robolectric.util.ReflectionHelpers.getField(a,"held")
                        +" visible="+org.robolectric.util.ReflectionHelpers.getField(a,"visible")
                        +" msgCount="+voice.messages.size()
                        +" lastMsg="+(voice.messages.isEmpty()?"":voice.messages.get(voice.messages.size()-1)),
                        org.robolectric.util.ReflectionHelpers.getField(a,"pendingPhoto"));
                voice.receive(obj("toolCallCancellation",obj("ids",SecretaryPrompt.array("photo-1"))));
                assertNotNull("toolCallCancellation must keep pendingPhoto alive",
                        org.robolectric.util.ReflectionHelpers.getField(a,"pendingPhoto"));
                int beforeCapture=voice.messages.size();
                org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"captured",
                        org.robolectric.util.ReflectionHelpers.ClassParameter.from(byte[].class,new byte[]{1,2,3}));
                for (int i=0;i<200 && voice.messages.size()==beforeCapture;i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idle();
                }
                assertTrue("Cancelled photo tool completion must send a recovery cue; ended="
                        +org.robolectric.util.ReflectionHelpers.<Boolean>getField(a,"ended")
                        +" pendingPhoto="+org.robolectric.util.ReflectionHelpers.getField(a,"pendingPhoto")
                        +" processing="+new org.json.JSONObject(a.snapshot()).optString("photo_state")
                        +" photoText="+new org.json.JSONObject(a.snapshot()).optString("photo_text")
                        +" msgs="+voice.messages.size()+" before="+beforeCapture,
                        voice.messages.size()>beforeCapture);
                String lastMsg=voice.messages.get(voice.messages.size()-1);
                assertTrue(lastMsg.contains("\"clientContent\""));
                assertTrue(lastMsg.contains("PHOTO READ COMPLETE"));
                assertEquals(2,attempts.get());
                assertEquals("पाणी पुरवठा बंद",new org.json.JSONObject(a.snapshot()).optString("photo_text"));
            } finally { link.close(); }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void directHandwritingImmediatelyCuesModelToInspectDraftForFixOrAddition() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        SecretaryStore.draft(app,"सूचना\nश्री. कुलकरनी यांना कळविण्यात येते.");
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            var a=controller.get();
            var calls=new java.util.ArrayList<TestSocket>();
            LiveLink link=offlineCall(a,calls);
            try {
                org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
                TestSocket stt=calls.get(0), voice=calls.get(1);
                stt.receive(obj("setupComplete",obj()));
                voice.receive(obj("setupComplete",obj()));
                CallAudio audio=org.robolectric.util.ReflectionHelpers.getField(a,"audio");
                if (audio!=null) {
                    audio.stopCapture();
                    Thread reader=org.robolectric.util.ReflectionHelpers.getField(audio,"reader");
                    if (reader!=null) reader.join(500);
                }
                DialerTest.click(a,"लिहा");
                android.view.View root=a.getWindow().getDecorView();
                WordEntry entry=(WordEntry)((android.view.ViewGroup)DialerTest.find(root,"पुसा").getParent()).getParent().getParent();
                entry.recognized("कुलकर्णी");
                int beforeConfirm=voice.messages.size();
                DialerTest.click(a,"बरोबर आहे");
                assertEquals("Direct handwriting confirmation must cue voice immediately",beforeConfirm+1,voice.messages.size());
                String cueMsg=voice.messages.get(beforeConfirm).replace("\\/","/");
                assertTrue(cueMsg,cueMsg.contains("\"clientContent\""));
                assertTrue(cueMsg,cueMsg.contains("HANDWRITTEN INPUT CONFIRMED"));
                assertTrue(cueMsg,cueMsg.contains("fixes/replaces"));
                assertTrue(cueMsg,cueMsg.contains("new addition"));
                assertFalse("Prompt cue must not interpolate raw ink text",cueMsg.contains("कुलकर्णी"));
                assertEquals("कुलकर्णी",new org.json.JSONObject(a.snapshot()).optString("selected_detail"));
                // Verify write_notice can immediately apply the fix after confirmation.
                var results=new java.util.ArrayList<org.json.JSONObject>();
                a.tool("write_notice",obj("ticket",ticket(a),"old","कुलकरनी","replacement","कुलकर्णी"),results::add);
                assertEquals(1,results.size());
                assertTrue(results.get(0).optBoolean("draft_updated"));
                assertTrue(SecretaryStore.draft(app).contains("कुलकर्णी"));
            } finally { link.close(); }
        }
    }

    @Test @Config(shadows=LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void marathiSignerNameAndNoDefaultDigitalReferenceUnlessExplicitlyRequested() throws Exception {
        assertEquals("जी. ए. गोलांदाज",SecretaryStore.SIGNER);
        // 1. Default letterhead (no explicit reference) must draw zero orange reference pixels on the left.
        Letterhead noRef=new Letterhead(app,1,"28/12/2026","सूचना\nउद्या बैठक आहे.",false);
        Bitmap blankRefBmp=Bitmap.createBitmap(612,792,Bitmap.Config.ARGB_8888);
        blankRefBmp.eraseColor(android.graphics.Color.WHITE);
        noRef.drawPage(new android.graphics.Canvas(blankRefBmp),0);
        int orangeDefault=0;
        for (int x=90;x<260;x++) for (int y=150;y<168;y++) {
            int p=blankRefBmp.getPixel(x,y);
            if (android.graphics.Color.red(p)-android.graphics.Color.blue(p)>50) orangeDefault++;
        }
        blankRefBmp.recycle();
        assertEquals("Default letterhead must omit Digital/1 reference text",0,orangeDefault);

        // 2. Explicit reference draws orange reference text on the left header.
        Letterhead withRef=new Letterhead(app,1,"28/12/2026","सूचना\nउद्या बैठक आहे.",false,"२५/२०२६");
        Bitmap refBmp=Bitmap.createBitmap(612,792,Bitmap.Config.ARGB_8888);
        refBmp.eraseColor(android.graphics.Color.WHITE);
        withRef.drawPage(new android.graphics.Canvas(refBmp),0);
        int orangeExplicit=0;
        for (int x=90;x<260;x++) for (int y=150;y<168;y++) {
            int p=refBmp.getPixel(x,y);
            if (android.graphics.Color.red(p)-android.graphics.Color.blue(p)>50) orangeExplicit++;
        }
        refBmp.recycle();
        assertTrue("Explicit reference number must render in left header",orangeExplicit>25);

        // 3. NoticeSession.setReference rejects unrequested / auto-invented Digital/N values and persists explicit ones.
        SecretaryStore.draft(app,"सूचना");
        NoticeSession s=new NoticeSession(app);
        s.heard("उद्या बैठक आहे");
        assertFalse(s.setReference(obj("ticket",s.read().optString("ticket"),"value","२५/२०२६")).isEmpty());
        s.heard("संदर्भ क्रमांक टाका");
        assertFalse(s.setReference(obj("ticket",s.read().optString("ticket"),"value","Digital/1")).isEmpty());
        s.heard("संदर्भ क्रमांक २५/२०२६ टाका");
        assertEquals("",s.setReference(obj("ticket",s.read().optString("ticket"),"value","संदर्भ क्रमांक: २५/२०२६")));
        assertEquals("२५/२०२६",s.snapshot().optString("reference_number"));
        assertEquals("२५/२०२६",SecretaryStore.draftReference(app));

        int saved=SecretaryStore.save(app,s.draft,false,s.reference,() -> true,(layout,out) -> out.write(new byte[]{37,80,68,70}));
        s.saved();
        assertEquals("२५/२०२६",SecretaryStore.record(app,saved).optString("reference"));
        assertEquals("",s.reference);
        assertEquals("",SecretaryStore.draftReference(app));
    }
}
