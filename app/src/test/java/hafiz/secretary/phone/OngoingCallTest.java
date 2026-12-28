package hafiz.secretary.phone;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.setField;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import android.telecom.TelecomManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.ScrollView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w390dp-h842dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OngoingCallTest {
    static final String NUMBER = "+91 98XXX 43210";

    @Test public void light() throws Exception { exercise("ongoing"); }

    @Test @Config(qualifiers = "w360dp-h740dp-night-xhdpi")
    public void dark() throws Exception { exercise("ongoing-dark"); }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    public void compact() throws Exception { exercise("ongoing-compact"); }

    @Test @Config(qualifiers = "w740dp-h360dp-land-xhdpi")
    public void landscape() throws Exception { exercise("ongoing-landscape"); }

    // Set up Telecom data without placing a real call or using hidden APIs in the app.
    static Call sample() {
        Call call = ReflectionHelpers.callConstructor(Call.class);
        Call.Details details = ReflectionHelpers.callConstructor(Call.Details.class);
        setField(details, "mHandle", Uri.fromParts("tel", NUMBER, null));
        setField(details, "mHandlePresentation", TelecomManager.PRESENTATION_ALLOWED);
        setField(details, "mContactDisplayName", "Aarav Sharma");
        setField(details, "mState", Call.STATE_ACTIVE);
        setField(details, "mConnectTimeMillis", System.currentTimeMillis() - 83000L);
        setField(details, "mCallCapabilities", Call.Details.CAPABILITY_HOLD | Call.Details.CAPABILITY_MUTE);
        setField(details, "mCallProperties", Call.Details.PROPERTY_HIGH_DEF_AUDIO);
        setField(call, "mState", Call.STATE_ACTIVE);
        setField(call, "mDetails", details);
        setField(call, "mCallbackRecords", new CopyOnWriteArrayList<>());
        setField(call, "mChildrenCached", true);
        setField(call, "mChildrenIds", new ArrayList<String>());
        setField(call, "mChildren", new ArrayList<Call>());
        setField(call, "mUnmodifiableChildren", Collections.emptyList());
        setField(call, "mUnmodifiableConferenceableCalls", Collections.emptyList());
        return call;
    }

    static void contact(CallActivity activity) {
        shadowOf(activity.getApplication()).grantPermissions(android.Manifest.permission.READ_CONTACTS);
        setField(activity, "lookupNumber", NUMBER);
        setField(activity, "lookupId", 1L);
        setField(activity, "lookupLabel", "Mobile");
        setField(activity, "line", new CallLine(null, 1, "SIM 1 · Jio"));
    }

    private void exercise(String kind) throws Exception {
        var svc = Robolectric.buildService(PhoneService.class).create();
        PhoneService service = svc.get();
        shadowOf((InCallService) service).setCanAddCall(true);
        Call call = sample();
        Map<Call, String> calls = ReflectionHelpers.getField(service, "calls");
        calls.put(call, "sample");
        try (var controller = Robolectric.buildActivity(CallActivity.class).setup()) {
            CallActivity activity = controller.get();
            View screen = activity.findViewById(android.R.id.content);
            contact(activity);
            PhoneService.screenChanged.run();
            shadowOf(Looper.getMainLooper()).idle();
            render(activity, kind);
            for (String label : new String[]{"Aarav Sharma", "Mobile · " + NUMBER, "SIM 1 · Jio", "HD",
                    "Mute", "Keypad", "Speaker", "Add call", "Hold", "End call"})
                assertNotNull(label, DialerTest.find(screen, label));
            assertNull(DialerTest.find(screen, "Record"));
            ScrollView scroll = ReflectionHelpers.getField(activity, "scroll");
            assertFalse("Hang-up control must fit on screen", scroll.canScrollVertically(1));
            Chronometer timer = timer(screen);
            assertNotNull(timer);
            String beginning = timer.getText().toString();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2100));
            assertNotEquals(beginning, timer.getText().toString());
            DialerTest.click(activity, "Mute");
            assertTrue(service.getCallAudioState().isMuted());
            DialerTest.click(activity, "Speaker");
            assertEquals(CallAudioState.ROUTE_SPEAKER, service.getCallAudioState().getRoute());
            DialerTest.click(activity, "Add call");
            android.content.Intent dial = shadowOf(activity).getNextStartedActivity();
            assertEquals(android.content.Intent.ACTION_DIAL, dial.getAction());
            assertEquals(MainActivity.class.getName(), dial.getComponent().getClassName());
            DialerTest.click(activity, "Keypad");
            assertNotNull(DialerTest.find(screen, "Hide keypad"));
            DialerTest.click(activity, "Hide keypad");
            assertNotNull(DialerTest.find(screen, "Speaker"));

            service.audio = new CallAudioState(true, CallAudioState.ROUTE_SPEAKER,
                    CallAudioState.ROUTE_SPEAKER | CallAudioState.ROUTE_EARPIECE);
            setField(call.getDetails(), "mCallProperties", 0);
            setField(call, "mState", Call.STATE_HOLDING);
            setField(call.getDetails(), "mState", Call.STATE_HOLDING);
            PhoneService.screenChanged.run();
            assertNotNull(DialerTest.find(screen, "Resume"));
            assertNotNull(DialerTest.find(screen, "Unmute"));
            assertNull(DialerTest.find(screen, "HD"));
            assertNull(timer(screen));

            Call other = sample();
            calls.put(other, "second");
            setField(other, "mUnmodifiableConferenceableCalls", Collections.singletonList(call));
            PhoneService.screenChanged.run();
            assertNotNull(DialerTest.find(screen, "Swap"));
            assertNotNull(DialerTest.find(screen, "Merge"));
            assertNull(DialerTest.find(screen, "Add call"));
            assertNull(DialerTest.find(screen, "Hold"));
        } finally {
            svc.destroy();
        }
    }

    private Chronometer timer(View v) {
        if (v instanceof Chronometer c) return c;
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) {
            Chronometer found = timer(g.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    static void render(CallActivity a, String name) throws Exception {
        View screen = a.findViewById(android.R.id.content);
        int width = a.dp(a.getResources().getConfiguration().screenWidthDp);
        int height = a.dp(a.getResources().getConfiguration().screenHeightDp);
        screen.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        screen.layout(0, 0, width, height);
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        screen.draw(new Canvas(image));
        File out = new File("build/reports/screens");
        out.mkdirs();
        try (var stream = new FileOutputStream(new File(out, name + ".png"))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }
}
