package hafiz.secretary.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telecom.TelecomManager;

public final class MissedCalls extends BroadcastReceiver {
    static final int ID = 42;
    @Override public void onReceive(Context app, Intent intent) {
        if (!TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION.equals(intent.getAction())) return;
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        int count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 1);
        if (count <= 0) { manager.cancel(ID); return; }
        manager.createNotificationChannel(new NotificationChannel("missed", "Missed calls",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(app, ID,
                new Intent(app, MainActivity.class).putExtra("missed", true),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification message = new Notification.Builder(app, "missed").setSmallIcon(R.drawable.ic_call_missed)
                .setContentTitle(count == 1 ? "Missed call" : count + " missed calls")
                .setAutoCancel(true).setContentIntent(open).build();
        try { manager.notify(ID, message); } catch (SecurityException denied) { /* Recents still shows missed calls. */ }
    }
}
