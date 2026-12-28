package hafiz.secretary.phone;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.*;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.graphics.Bitmap;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import java.io.ByteArrayOutputStream;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.os.Build;
import android.os.SystemClock;
import android.provider.ContactsContract;
import android.provider.ContactsContract.RawContacts;
import android.service.notification.StatusBarNotification;
import android.telecom.Call;
import android.telecom.TelecomManager;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

// Run exclusively on the disposable AOSP emulator via tools/emulator-smoke.sh.
@RunWith(AndroidJUnit4.class)
public class EmulatorTest {
    private final Context context = getInstrumentation().getTargetContext();

    @Before public void emulatorOnly() {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("emulatorChecks")));
        assertTrue(Build.HARDWARE.equals("ranchu") || Build.HARDWARE.equals("goldfish"));
        assertEquals(context.getPackageName(), context.getSystemService(TelecomManager.class).getDefaultDialerPackage());
    }

    @Test public void contactBatchRoundTripsThroughAndroidProvider() throws Exception {
        ContentResolver resolver = context.getContentResolver();
        String account = "dialer-test@example.invalid";
        var batch = Directory.googleContact(account, "Test Contact", "+14155550123");
        Bitmap avatar = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        avatar.eraseColor(0xff2166cc);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(avatar.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Photo.CONTENT_ITEM_TYPE)
                .withValue(Photo.PHOTO, bytes.toByteArray()).build());
        batch.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, "+1 415 555 0123").build());
        ContentProviderResult[] result = resolver.applyBatch(ContactsContract.AUTHORITY, batch);
        assertNotNull(result[0].uri);
        try (Cursor c = resolver.query(result[0].uri,
                new String[]{RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE}, null, null, null)) {
            assertTrue(c.moveToFirst());
            assertEquals(account, c.getString(0));
            assertEquals("com.google", c.getString(1));
            Directory data = new Directory(context);
            data.load(context, false);
            var matches = data.contacts.stream().filter(e -> e.name.equals("Test Contact")
                    && e.number.equals("+14155550123")).collect(java.util.stream.Collectors.toList());
            assertEquals(1, matches.size());
            assertNotNull(matches.get(0).photo);
            assertNotNull(ContactPhotos.read(resolver, matches.get(0).photo));
            var lookup = ContactsContract.PhoneLookup.CONTENT_FILTER_URI.buildUpon()
                    .appendPath("+14155550123").build();
            try (Cursor match = resolver.query(lookup, new String[]{ContactsContract.PhoneLookup._ID},
                    null, null, null)) {
                assertTrue(match.moveToFirst());
                assertEquals(matches.get(0).id, match.getLong(0));
            }
            assertEquals(account, GoogleAccounts.defaultAccount(context, null));
        } finally {
            resolver.delete(result[0].uri, null, null);
        }
    }

    private Call await(int state) {
        AtomicReference<Call> observed = new AtomicReference<>();
        long deadline = SystemClock.elapsedRealtime() + 30000;
        while (SystemClock.elapsedRealtime() < deadline) {
            getInstrumentation().runOnMainSync(() -> observed.set(PhoneService.current()));
            if (state == Call.STATE_DISCONNECTED && observed.get() == null) return null;
            if (observed.get() != null && observed.get().getState() == state) return observed.get();
            SystemClock.sleep(200);
        }
        throw new AssertionError("Expected call state " + state + ", received "
                + (observed.get() == null ? "no call" : observed.get().getState()));
    }

    private void disconnect() {
        getInstrumentation().runOnMainSync(() -> {
            Call call = PhoneService.current();
            if (call != null) call.disconnect();
        });
        await(Call.STATE_DISCONNECTED);
    }

    @Test public void outgoingCallUsesEmulatedModemAndInCallService() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> {
                a.dial("5550102");
                DeviceTest.tapCall(a);
                DeviceTest.tapCall(a);
            });
            assertTrue(PhoneService.number(await(Call.STATE_ACTIVE)).endsWith("5550102"));
        } finally {
            disconnect();
        }
    }

    private PendingIntent notificationAction(String label) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < deadline) {
            for (StatusBarNotification status : manager.getActiveNotifications()) {
                Notification n = status.getNotification();
                if (!Notification.CATEGORY_CALL.equals(n.category)) continue;
                if (Build.VERSION.SDK_INT >= 31) {
                    PendingIntent action = n.extras.getParcelable("Answer".equals(label)
                            ? Notification.EXTRA_ANSWER_INTENT : Notification.EXTRA_HANG_UP_INTENT);
                    if (action != null) return action;
                }
                if (n.actions == null) continue;
                for (Notification.Action a : n.actions) {
                    if (label.contentEquals(a.title)) return a.actionIntent;
                }
            }
            SystemClock.sleep(200);
        }
        throw new AssertionError("Missing notification action " + label);
    }

    @Test public void incomingCallCanBeAnsweredAndEndedFromNotifications() throws Exception {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            String token = InstrumentationRegistry.getArguments().getString("incomingToken");
            assertNotNull(token);
            android.util.Log.i("PhoneCheck", "ready-" + token);
            Call incoming = await(Call.STATE_RINGING);
            assertTrue(PhoneService.number(incoming).endsWith("5550127"));
            notificationAction("Answer").send();
            await(Call.STATE_ACTIVE);
            notificationAction("End call").send();
            await(Call.STATE_DISCONNECTED);
        } finally {
            disconnect();
        }
    }
}
