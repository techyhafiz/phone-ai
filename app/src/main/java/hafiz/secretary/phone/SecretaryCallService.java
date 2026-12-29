package hafiz.secretary.phone;

import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.ref.WeakReference;

/** One visible foreground session. Never redial or enable the mic on process restart. */
public final class SecretaryCallService extends Service {
    private static final String CHANNEL="secretary-call", END="end";
    private static volatile WeakReference<SecretaryActivity> owner=new WeakReference<>(null);
    private static SecretaryCallService active;
    static boolean ongoing() { return owner.get()!=null; }
    static boolean paused() {
        SecretaryActivity a=owner.get();
        return a!=null && a.paused();
    }
    static long startedElapsed() {
        SecretaryActivity a=owner.get();
        return a==null ? 0 : a.elapsedAt();
    }
    static void hangup() {
        SecretaryActivity a=owner.get();
        if (a!=null) a.hangup();
    }
    static Intent screen(Context c) {
        return new Intent(c,SecretaryActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }
    static void start(SecretaryActivity a) {
        if (ongoing() && owner.get()!=a) throw new IllegalStateException("Call in progress");
        owner=new WeakReference<>(a);
        try {
            a.startForegroundService(new Intent(a,SecretaryCallService.class));
            if (PhoneService.homeChanged!=null) PhoneService.homeChanged.run();
        }
        catch (RuntimeException e) { owner.clear(); throw e; }
    }
    static void end(SecretaryActivity a) {
        if (owner.get()!=a) return;
        owner.clear();
        a.stopService(new Intent(a,SecretaryCallService.class));
        if (PhoneService.homeChanged!=null) PhoneService.homeChanged.run();
    }
    static void phoneChanged() {
        SecretaryActivity a=owner.get();
        if (a!=null) a.phoneChanged();
    }
    static void refresh() {
        if (active!=null && ongoing()) active.publish();
        if (PhoneService.homeChanged!=null) PhoneService.homeChanged.run();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        SecretaryActivity a=owner.get();
        if (a==null) { stopSelf(); return START_NOT_STICKY; }
        if (intent!=null && END.equals(intent.getAction())) { a.hangup(); return START_NOT_STICKY; }
        active=this;
        try { publish(); }
        catch (RuntimeException denied) { a.failure("Could not start the call notification"); stopSelf(); }
        return START_NOT_STICKY;
    }
    private void publish() {
        NotificationManager manager=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Secretary calls",NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null,null);
        manager.createNotificationChannel(channel);
        int flags=PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open=PendingIntent.getActivity(this,60,screen(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),flags);
        PendingIntent end=PendingIntent.getService(this,60,new Intent(this,SecretaryCallService.class).setAction(END),flags);
        boolean paused=owner.get()!=null && owner.get().paused();
        String label=SecretaryStore.ASSISTANT.name+(paused?" · Paused":"");
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_live_call)
                .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentTitle(label).setContentIntent(open)
                .setContentText(paused ? "Microphone off · Call paused" : "Tap to return to call");
        if (Build.VERSION.SDK_INT>=31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            b.setStyle(Notification.CallStyle.forOngoingCall(new Person.Builder().setName(label).build(),end));
        } else b.addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,
                R.drawable.ic_live_call_end),"End call",end).build());
        startForeground(60,b.build());
    }
    @Override public void onDestroy() {
        if (active==this) active=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
