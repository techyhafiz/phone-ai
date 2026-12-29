package hafiz.secretary.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import android.telecom.TelecomManager;
import android.text.TextUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Telecom owns each call. The service, receivers and activities run on the main thread.
public final class PhoneService extends InCallService {
    private static final int ONGOING_ID = 41, INCOMING_ID = 43;
    static final String INCOMING = "incoming", ONGOING = "ongoing";
    private final Map<Call, String> calls = new LinkedHashMap<>();
    private static PhoneService instance;
    private static volatile boolean telecomBusy;
    static boolean telecomBusy() { return telecomBusy; }
    static Runnable homeChanged, screenChanged;
    CallAudioState audio;
    Call waiting;
    String remaining;

    static PhoneService get() { return instance; }

    static Intent screen(Context context) {
        return new Intent(context, CallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    static boolean ringing(Call call) {
        return call.getState() == Call.STATE_RINGING || Build.VERSION.SDK_INT >= 30
                && call.getState() == Call.STATE_SIMULATED_RINGING;
    }

    static int priority(int state) {
        return switch (state) {
            case Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> 5;
            case Call.STATE_DIALING, Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_CONNECTING,
                    Call.STATE_NEW, Call.STATE_PULLING_CALL -> 4;
            case Call.STATE_ACTIVE -> 3;
            case Call.STATE_HOLDING -> 2;
            case Call.STATE_DISCONNECTING -> 1;
            default -> 0;
        };
    }

    static Call current() {
        if (instance == null) return null;
        Call top = null;
        int max = 0;
        for (Call c : instance.calls.keySet()) {
            int score = priority(c.getState());
            if (c.getParent() == null && score > max) { top = c; max = score; }
        }
        return top;
    }

    Call find(String id) {
        for (Map.Entry<Call, String> pair : calls.entrySet())
            if (pair.getValue().equals(id)) return pair.getKey();
        return null;
    }

    Call held(Call active) {
        for (Call c : calls.keySet())
            if (c != active && c.getParent() == null && c.getState() == Call.STATE_HOLDING) return c;
        return null;
    }

    static String number(Call call) {
        Call.Details details = call.getDetails();
        Uri handle = details.getHandle();
        if (details.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED || handle == null) return "";
        return handle.getSchemeSpecificPart();
    }

    static String name(Call call) {
        if (!call.getChildren().isEmpty()) return "Conference call";
        String number = number(call);
        if (number.isEmpty()) return "Private number";
        Call.Details d = call.getDetails();
        if (Build.VERSION.SDK_INT >= 30 && !TextUtils.isEmpty(d.getContactDisplayName()))
            return d.getContactDisplayName();
        if (d.getCallerDisplayNamePresentation() == TelecomManager.PRESENTATION_ALLOWED
                && !TextUtils.isEmpty(d.getCallerDisplayName())) return d.getCallerDisplayName();
        return number;
    }

    static String status(Call call) {
        return switch (call.getState()) {
            case Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> "Incoming call";
            case Call.STATE_NEW, Call.STATE_CONNECTING -> "Connecting…";
            case Call.STATE_PULLING_CALL -> "Transferring call…";
            case Call.STATE_AUDIO_PROCESSING -> "Screening call";
            case Call.STATE_DIALING -> "Calling…";
            case Call.STATE_ACTIVE -> "Connected";
            case Call.STATE_HOLDING -> "On hold";
            case Call.STATE_SELECT_PHONE_ACCOUNT -> "Choose SIM";
            case Call.STATE_DISCONNECTING -> "Ending call";
            case Call.STATE_DISCONNECTED -> "Call ended";
            default -> "Phone call";
        };
    }

    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { update(); }
        @Override public void onDetailsChanged(Call call, Call.Details details) { update(); }
        @Override public void onParentChanged(Call call, Call parent) { update(); }
        @Override public void onChildrenChanged(Call call, List<Call> children) { update(); }
        @Override public void onConferenceableCallsChanged(Call call, List<Call> others) { redraw(); }
        @Override public void onPostDialWait(Call call, String digits) {
            waiting = call;
            remaining = digits;
            onBringToForeground(false);
            redraw();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel incoming = new NotificationChannel(INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH);
        // The platform owns ringtone, vibration, volume and Do Not Disturb.
        incoming.setSound(null, null);
        nm.createNotificationChannel(incoming);
        nm.createNotificationChannel(new NotificationChannel(ONGOING, "Ongoing calls", NotificationManager.IMPORTANCE_LOW));
    }

    static boolean incomingChannelMuted(NotificationManager manager) {
        NotificationChannel channel = manager.getNotificationChannel(INCOMING);
        return channel != null && channel.getImportance() < NotificationManager.IMPORTANCE_HIGH;
    }

    @Override public void onCallAdded(Call call) {
        calls.put(call, UUID.randomUUID().toString());
        call.registerCallback(callback);
        audio = getCallAudioState();
        update();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (call == current() && (!ringing(call) || !manager.areNotificationsEnabled()
                || incomingChannelMuted(manager)))
            onBringToForeground(false);
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(callback);
        calls.remove(call);
        if (waiting == call) waiting = null;
        update();
    }

    @Override public void onCallAudioStateChanged(CallAudioState state) { audio = state; redraw(); }
    @Override public void onCanAddCallChanged(boolean available) { redraw(); }

    @Override public void onBringToForeground(boolean showDialpad) {
        if (current() != null) startActivity(screen(this).putExtra("keypad", showDialpad));
    }

    @Override public void onDestroy() {
        for (Call call : calls.keySet()) call.unregisterCallback(callback);
        calls.clear();
        if (instance == this) { instance = null; update(); }
        super.onDestroy();
    }

    private void redraw() {
        if (screenChanged != null) screenChanged.run();
        if (homeChanged != null) homeChanged.run();
    }

    private PendingIntent action(Call call, String action) {
        Intent intent = new Intent(this, CallAction.class).setAction(action)
                .setData(Uri.fromParts("call", calls.get(call), null));
        return PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private void update() {
        Call call=current();
        telecomBusy=call!=null;
        SecretaryCallService.phoneChanged();
        redraw();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (call == null) {
            nm.cancel(ONGOING_ID);
            nm.cancel(INCOMING_ID);
            return;
        }
        boolean incoming = ringing(call);
        // A waiting call must alert even when an ongoing notification is already present.
        nm.cancel(incoming ? ONGOING_ID : INCOMING_ID);
        String label = name(call);
        PendingIntent open = PendingIntent.getActivity(this, 0, screen(this),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent answer = action(call, "answer"), stop = action(call, incoming ? "decline" : "end");
        Notification.Builder b = new Notification.Builder(this, incoming ? INCOMING : ONGOING)
                .setContentTitle(label).setContentText(status(call))
                .setSmallIcon(R.drawable.ic_call).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setContentIntent(open);
        // Telecom binds this service. It is not a foreground service, so Android
        // requires a full-screen intent for CallStyle. Only ringing calls need one.
        boolean fullScreen = incoming && (Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent());
        if (fullScreen) b.setFullScreenIntent(open, true);
        if (Build.VERSION.SDK_INT >= 31 && fullScreen) {
            Person who = new Person.Builder().setName(label).setImportant(true).build();
            b.setStyle(Notification.CallStyle.forIncomingCall(who, stop, answer));
        } else {
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_call_end),
                    incoming ? "Decline" : "End call", stop).build());
            if (incoming) b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_call),
                    "Answer", answer).build());
        }
        if (call.getState() == Call.STATE_ACTIVE && call.getDetails().getConnectTimeMillis() > 0)
            b.setWhen(call.getDetails().getConnectTimeMillis()).setUsesChronometer(true);
        try { nm.notify(incoming ? INCOMING_ID : ONGOING_ID, b.build()); }
        catch (SecurityException denied) { if (incoming) onBringToForeground(false); }
    }
}
