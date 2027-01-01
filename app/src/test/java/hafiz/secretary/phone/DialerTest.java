package hafiz.secretary.phone;

import static android.Manifest.permission.CALL_PHONE;
import static android.Manifest.permission.READ_CALL_LOG;
import static android.Manifest.permission.READ_CONTACTS;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.telecom.TelecomManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowTelecomManager;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(shadows=SecretaryTest.LocalKey.class, sdk = 35, qualifiers = "w390dp-h850dp-xhdpi")
public class DialerTest {
    private final Application app = RuntimeEnvironment.getApplication();

    static View find(View v, String label) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (label.equals(v.getContentDescription()) || v instanceof TextView
                && label.equals(((TextView) v).getText().toString())) return v;
        if (v instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = find(parent.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }

    static void click(android.app.Activity a, String label) {
        View view = find(a.getWindow().getDecorView(), label);
        assertNotNull(label, view);
        while (!view.isClickable()) view = (View) view.getParent();
        assertTrue(view.performClick());
    }

    @Test public void doubleTapShouldSubmitOneRequest() {
        shadowOf(app).grantPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550101"))).setup()) {
            MainActivity a = controller.get();
            ShadowTelecomManager telecom = shadowOf(a.getSystemService(TelecomManager.class));
            click(a, "Call");
            click(a, "Call");
            assertEquals("Telecom requests", 1, telecom.getAllOutgoingCalls().size());
        }
    }

    @Test public void supersededPermissionRequestShouldNotCallPreviousNumber() {
        shadowOf(app).denyPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550101"))).setup()) {
            MainActivity a = controller.get();
            click(a, "Call");
            var request = shadowOf(a).getLastRequestedPermission();
            a.onNewIntent(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550102")));
            assertNotNull(find(a.getWindow().getDecorView(),"5550102"));
            shadowOf(app).grantPermissions(CALL_PHONE);
            a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, new int[]{0});
            var calls = shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls();
            if (!calls.isEmpty()) fail("Superseded call request");
            click(a, "Call");
            assertEquals("5550102", shadowOf(a.getSystemService(TelecomManager.class))
                    .getOnlyOutgoingCall().address.getSchemeSpecificPart());
        }
    }

    @Test public void invalidPasteShouldNotLeaveOldTargetArmed() {
        shadowOf(app).grantPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550101"))).setup()) {
            MainActivity a = controller.get();
            a.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("test","555-0102 ext 5"));
            assertTrue(find(a.getWindow().getDecorView(), "5550101").performLongClick());
            click(a, "Call");
            var attempts = shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls();
            assertTrue(attempts.isEmpty());
            a.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(
                    android.content.ClipData.newPlainText("test", "555-0102"));
            assertTrue(find(a.getWindow().getDecorView(), "Check number").performLongClick());
            click(a, "Call");
            assertEquals("5550102", shadowOf(a.getSystemService(TelecomManager.class))
                    .getOnlyOutgoingCall().address.getSchemeSpecificPart());
        }
    }

    @Test public void invalidLinkShouldNotDialPreviousNumber() {
        shadowOf(app).grantPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550101"))).setup()) {
            MainActivity a = controller.get();
            a.onNewIntent(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550102#9")));
            click(a, "Call");
            assertTrue(shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls().isEmpty());
        }
    }

    @Test public void unchangedGrantCallsOnceAndAllowsLaterRetry() {
        shadowOf(app).denyPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            a.dial("5550101");
            click(a, "Call");
            var request = shadowOf(a).getLastRequestedPermission();
            shadowOf(app).grantPermissions(CALL_PHONE);
            a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, new int[]{0});
            a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, new int[]{0});
            var telecom = shadowOf(a.getSystemService(TelecomManager.class));
            assertEquals("5550101", telecom.getOnlyOutgoingCall().address.getSchemeSpecificPart());
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
            click(a, "Call");
            assertEquals(2, telecom.getAllOutgoingCalls().size());
        }
    }

    @Test public void editedOrRestoredNumberNeedsFreshTap() {
        for (boolean rotate : new boolean[]{false, true}) {
            shadowOf(app).denyPermissions(CALL_PHONE);
            try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
                MainActivity a = controller.get();
                a.dial("5550101");
                click(a, "Call");
                var request = shadowOf(a).getLastRequestedPermission();
                if (rotate) a = controller.recreate().get();
                else click(a, "Delete digit");
                shadowOf(app).grantPermissions(CALL_PHONE);
                a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, new int[]{0});
                assertTrue(shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls().isEmpty());
            }
        }
    }

    @Test public void failedTelecomRequestDoesNotBlockRetry() {
        shadowOf(app).grantPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            var telecom = shadowOf(a.getSystemService(TelecomManager.class));
            telecom.setCallPhonePermission(false);
            a.place("5550101");
            assertTrue(telecom.getAllOutgoingCalls().isEmpty());
            telecom.setCallPhonePermission(true);
            a.place("5550101");
            assertEquals("5550101", telecom.getOnlyOutgoingCall().address.getSchemeSpecificPart());
        }
    }

    @Test public void selectedAccountIsPassedAndRemovedAccountCannotRedirectCall() {
        shadowOf(app).grantPermissions(CALL_PHONE, android.Manifest.permission.READ_PHONE_STATE);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            var telecom = a.getSystemService(TelecomManager.class);
            var handle = new android.telecom.PhoneAccountHandle(
                    new android.content.ComponentName(a, PhoneService.class), "test");
            telecom.registerPhoneAccount(android.telecom.PhoneAccount.builder(handle, "Line B")
                    .setCapabilities(android.telecom.PhoneAccount.CAPABILITY_CALL_PROVIDER).build());
            shadowOf(telecom).enablePhoneAccount(handle, true);
            a.chooseSim();
            var list = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getListView();
            list.performItemClick(null, 1, 1);
            a.place("5550101");
            assertEquals(handle, shadowOf(telecom).getOnlyOutgoingCall().phoneAccount);
            telecom.unregisterPhoneAccount(handle);
            a.place("5550102");
            assertEquals(1, shadowOf(telecom).getAllOutgoingCalls().size());
        }
    }

    @Test public void linkDoesNotCallUntilPressedAndPreservesEncodedHash() {
        shadowOf(app).grantPermissions(CALL_PHONE);
        Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:*123%23"));
        try (var controller = Robolectric.buildActivity(MainActivity.class, dial).setup()) {
            MainActivity a = controller.get();
            ShadowTelecomManager telecom = shadowOf(a.getSystemService(TelecomManager.class));
            assertTrue(telecom.getAllOutgoingCalls().isEmpty());
            click(a, "Call");
            assertEquals("*123#", telecom.getOnlyOutgoingCall().address.getSchemeSpecificPart());
        }
    }

    @Test public void callPermissionDenialNeverPlacesACall() {
        shadowOf(app).denyPermissions(CALL_PHONE);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            click(a, "Keypad");
            click(a, "7 PQRS");
            click(a, "5 JKL");
            click(a, "Delete digit");
            click(a, "Call");
            var request = shadowOf(a).getLastRequestedPermission();
            assertArrayEquals(new String[]{CALL_PHONE}, request.requestedPermissions);
            a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, new int[]{-1});
            assertTrue(shadowOf(a.getSystemService(TelecomManager.class)).getAllOutgoingCalls().isEmpty());
        }
    }

    @Test public void favoriteUsesPreferredNumberOrPromptsBeforeDialing() {
        shadowOf(app).grantPermissions(CALL_PHONE, READ_CONTACTS);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            var telecom = shadowOf(a.getSystemService(TelecomManager.class));
            a.data.contacts.add(new Directory.Entry(1, "Test", "5550101", "Home", true));
            a.data.contacts.add(new Directory.Entry(1, "Test", "5550102", "Work", true));
            HomeList list = new HomeList(a);
            list.populateFavorites();
            View tile = find(list.getView(0, null, null), "Call Test, 2 numbers");
            tile.performClick();
            assertTrue(telecom.getAllOutgoingCalls().isEmpty());
            var dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            shadowOf(dialog).clickOnItem(0);
            assertEquals("5550101", telecom.getOnlyOutgoingCall().address.getSchemeSpecificPart());

            list.populateFavorites();
            assertNotNull(find(list.getView(0, null, null), "Call Test, Home"));
            a.getSharedPreferences("favorite_numbers", 0).edit().clear().apply();
            a.data.lastDialed.put(1L, "5550101");
            list.populateFavorites();
            assertNotNull(find(list.getView(0, null, null), "Call Test, Home"));
            a.data.contacts.set(1, new Directory.Entry(1, "Test", "5550102", "Work", true, true));
            list.populateFavorites();
            tile = find(list.getView(0, null, null), "Call Test, Work");
            tile.performClick();
            tile.performClick();
            assertEquals(2, telecom.getAllOutgoingCalls().size());
            assertEquals("5550102", telecom.getLastOutgoingCall().address.getSchemeSpecificPart());
        }
    }

    @Test public void stacksRespectDatesPrivacyAndFilters() {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            shadowOf(a.getSystemService(TelecomManager.class)).setDefaultDialerPackage(a.getPackageName());
            a.data = new Directory(a);
            long time = java.time.LocalDate.now().atTime(12, 0).atZone(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli();
            var e = new Directory.Entry(11, "Case", "5550102", "Mobile", false);
            var other = new Directory.Entry(12, "Case", "5550101", "Work", false);
            var withheld = new Directory.Entry(0, "Private number", "", "", false);
            int i = 0;
            for (var entry : new Directory.Entry[]{e, e, other, e, withheld, withheld, e, e}) {
                a.data.recents.add(new Directory.Recent(entry, time - (i == 7 ? 86400000 : 0),
                        0, i == 1 ? Calls.MISSED_TYPE : Calls.OUTGOING_TYPE, ++i));
            }
            HomeList list = new HomeList(a);
            list.populate(MainActivity.RECENTS, false, false, "");
            int first = a.alertSettings() == null ? 1 : 2;
            assertNotNull(find(list.getView(first, null, null), "Case (2)"));
            assertEquals(first + 8, list.getCount());
            a.filter = 1;
            list.populate(MainActivity.RECENTS, false, false, "");
            assertNotNull(find(list.getView(first, null, null), "Case"));
            assertEquals(first + 1, list.getCount());
        }
    }

    @Test public void roleLossClearsHistoryBeforeReloadAndPreventsRedial() {
        shadowOf(app).grantPermissions(CALL_PHONE, READ_CALL_LOG, READ_CONTACTS);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            var telecom = shadowOf(a.getSystemService(TelecomManager.class));
            telecom.setDefaultDialerPackage(a.getPackageName());
            Directory.Entry e = new Directory.Entry(1, "Test", "5550101", "Home", true);
            a.data.recents.add(new Directory.Recent(e, 0, 0, Calls.OUTGOING_TYPE, 1));
            a.dial("");
            click(a, "Call");
            assertNotNull(find(a.getWindow().getDecorView(), "5550101"));
            assertTrue(telecom.getAllOutgoingCalls().isEmpty());
            a.dial("");
            controller.pause();
            telecom.setDefaultDialerPackage("other.dialer");
            controller.resume();
            assertTrue(a.data.recents.isEmpty());
            click(a, "Call");
            click(a, "Call");
            assertTrue(telecom.getAllOutgoingCalls().isEmpty());
        }
    }

    @Test public void disabledCallAlertsLinkToAndroidSettings() {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            var manager = a.getSystemService(android.app.NotificationManager.class);
            shadowOf(manager).setNotificationsEnabled(false);
            assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, a.alertSettings().getAction());
            shadowOf(manager).setNotificationsEnabled(true);
            manager.createNotificationChannel(new android.app.NotificationChannel(PhoneService.INCOMING,
                    "Incoming", android.app.NotificationManager.IMPORTANCE_LOW));
            assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, a.alertSettings().getAction());
        }
    }

    @Test public void googleBatchAssignsTheChosenAccountAndBackReferences() {
        List<ContentProviderOperation> batch = Directory.googleContact("person@example.invalid", " A. Example ", "+1 415 555 0123");
        assertEquals(3, batch.size());
        assertEquals(ContactsContract.RawContacts.CONTENT_URI, batch.get(0).getUri());
        ContentValues raw = batch.get(0).resolveValueBackReferences(null, 0);
        assertEquals("com.google", raw.getAsString(ContactsContract.RawContacts.ACCOUNT_TYPE));
        assertEquals("person@example.invalid", raw.getAsString(ContactsContract.RawContacts.ACCOUNT_NAME));
        ContentProviderResult[] inserted = {new ContentProviderResult(Uri.parse("content://com.android.contacts/raw_contacts/32"))};
        ContentValues name = batch.get(1).resolveValueBackReferences(inserted, 1);
        ContentValues phone = batch.get(2).resolveValueBackReferences(inserted, 1);
        assertEquals(32L, (long) name.getAsLong(ContactsContract.Data.RAW_CONTACT_ID));
        assertEquals(32L, (long) phone.getAsLong(ContactsContract.Data.RAW_CONTACT_ID));
        assertEquals("A. Example", name.getAsString(StructuredName.DISPLAY_NAME));
        assertEquals("+14155550123", phone.getAsString(Phone.NUMBER));
        assertThrows(IllegalArgumentException.class, () -> Directory.googleContact(null, "Test", "123"));
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void rendersContactsFavoritesHistoryFiltersAndMatches() throws Exception {
        shadowOf(app).grantPermissions(READ_CONTACTS, READ_CALL_LOG);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            shadowOf(a.getSystemService(TelecomManager.class)).setDefaultDialerPackage(a.getPackageName());
            Directory.IO.submit(() -> {}).get();
            shadowOf(Looper.getMainLooper()).idle();
            Directory directory = new Directory(a);
            String[] names = {"Aarav Sharma", "Ananya Iyer", "Dr. Kapoor", "Maa", "Priya Nair", "Rohan Verma", "Siddharth Rao"};
            for (int i = 0; i < names.length; i++) {
                Directory.Entry e = new Directory.Entry(i + 1, names[i], "+1415555010" + i, "Mobile", i < 6);
                directory.contacts.add(e);
                directory.frequency.put(e.id, 2);
                directory.lastDialed.put(e.id, e.number);
                if (i < 4) directory.recents.add(new Directory.Recent(e,
                        System.currentTimeMillis() - i * 86400000L, 60, i + 1, i));
            }
            a.data = directory;
            a.go(MainActivity.CONTACTS);
            render(a, "contacts", "Create new contact", "Aarav Sharma");
            var latest = directory.recents.get(0);
            directory.recents.add(1, new Directory.Recent(latest.entry, latest.time, 10, Calls.OUTGOING_TYPE, 45));
            a.go(MainActivity.RECENTS);
            render(a, "recents", "Today", "Aarav Sharma (2)", "Favorites", "Keypad");
            click(a, "Aarav Sharma (2)");
            var history = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertEquals(2, shadowOf(history).getItems().length);
            shadowOf(history).clickOnItem(1);
            var detail = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertNotSame(history, detail);
            detail.dismiss();
            history.dismiss();
            click(a, "Favorites");
            render(a, "favorites", "Maa", "Secretary", "Personal AI", "Frequently dialed", "Close favorites");
            a.onBackPressed();
            assertNull(find(a.getWindow().getDecorView(), "Close favorites"));
            click(a, "Missed");
            render(a, "missed", "Dr. Kapoor");
            assertNull(find(a.getWindow().getDecorView(), "Aarav Sharma"));
            a.dial("+14155550100");
            render(a, "keypad", "Aarav Sharma", "Call", "0 +");
        }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-night-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void compactDarkKeypadHasVisibleActions() throws Exception {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            a.dial("+14155550123");
            render(a, "compact", "Call", "Delete digit", "Create new contact");
            assertEquals(0xff11131a, a.surface);
            View call = find(a.getWindow().getDecorView(), "Call");
            int[] screen = new int[2];
            call.getLocationInWindow(screen);
            assertTrue(screen[1] > 0 && screen[1] + call.getHeight() <= a.dp(568));
        }
    }

    @Test public void contactEditorRequiresAnExplicitGoogleAccount() {
        Intent create = new Intent(app, CreateActivity.class).putExtra("number", "+14155550123");
        try (var controller = Robolectric.buildActivity(CreateActivity.class, create).setup()) {
            CreateActivity a = controller.get();
            View root = a.getWindow().getDecorView();
            assertNotNull(find(root, "+14155550123"));
            find(root, "Choose a Google account").performClick();
            var request = shadowOf(a).getNextStartedActivityForResult();
            assertArrayEquals(new String[]{"com.google"}, request.intent.getStringArrayExtra("allowableAccountTypes"));
            a.onActivityResult(request.requestCode, android.app.Activity.RESULT_CANCELED, null);
            assertNotNull(find(root, "Choose a Google account"));
            Intent account = new Intent().putExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME, "user@example.invalid")
                    .putExtra(android.accounts.AccountManager.KEY_ACCOUNT_TYPE, "com.google");
            a.onActivityResult(request.requestCode, android.app.Activity.RESULT_OK, account);
            assertNotNull(find(root, "Google  ·  user@example.invalid"));
        }
    }

    private static void awaitManage(MainActivity activity) throws Exception {
        ManageView manage=org.robolectric.util.ReflectionHelpers.getField(activity,"manage");
        java.util.concurrent.Future<?> task=org.robolectric.util.ReflectionHelpers.getField(manage,"historyLoad");
        task.get(5,java.util.concurrent.TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test @Config(shadows=SecretaryTest.LocalKey.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void manageTabDisplaysHistoryAndSignature() throws Exception {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            click(a,"Manage");
            render(a,"manage","Draw signature","Upload PNG","Saved notices","More options for Secretary");
            Bitmap signature=Bitmap.createBitmap(80,24,Bitmap.Config.ARGB_8888);
            signature.eraseColor(android.graphics.Color.BLACK);
            SecretaryStore.saveInk(a,signature);
            a.refresh(false);
            awaitManage(a);
            render(a,"manage-saved","Saved notices","Call Secretary","More options for Secretary");
            assertNull(find(a.getWindow().getDecorView(),"Draw signature"));
            assertNull(find(a.getWindow().getDecorView(),"Upload PNG"));
            assertNull(find(a.getWindow().getDecorView(),"Signature"));
            click(a,"More options for Secretary");
            var popup=org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
            assertEquals("Change signature",popup.getMenu().getItem(0).getTitle());
            assertEquals("Gemini API key",popup.getMenu().getItem(1).getTitle());
            assertEquals("Verify PDF",popup.getMenu().findItem(ManageView.VERIFY).getTitle());
            assertEquals("More settings",popup.getMenu().getItem(3).getTitle());
            assertEquals("Delete signature",popup.getMenu().findItem(ManageView.DELETE_SIGNATURE).getTitle());
            popup.dismiss();
            SecretaryStore.draft(a,"Draft");
            a.refresh(false);
            awaitManage(a);
            render(a,"manage-draft","Continue draft");
            assertNull(find(a.getWindow().getDecorView(),"Call Secretary"));
            SecretaryStore.prefs(a).edit().putInt("last",2).putString("date1","12/02/2027")
                    .putString("date2","13/02/2027").putBoolean("signed1",false).putBoolean("signed2",true)
                    .putString("body1","पहिली सूचना").putString("body2","दुसरी सूचना").apply();
            a.refresh(false);
            awaitManage(a);
            render(a,"manage-badges","Signed","Unsigned");
            for (int which:new int[]{android.app.AlertDialog.BUTTON_NEGATIVE,android.app.AlertDialog.BUTTON_POSITIVE}) {
                click(a,"More options for Secretary");
                var menu=org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
                assertTrue(menu.getMenu().performIdentifierAction(ManageView.DELETE_SIGNATURE,0));
                menu.dismiss();
                org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(which).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                assertEquals(which==android.app.AlertDialog.BUTTON_NEGATIVE,SecretaryStore.ink(a).isFile());
            }
            assertNotNull(find(a.getWindow().getDecorView(),"Draw signature"));
            assertTrue(SecretaryStore.signed(a,2));
            assertFalse(SecretaryStore.signed(a,1));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void secretaryShowsChoicesAndReturnsOnlyTappedWord() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            render(a,"secretary","Secretary","Personal AI","End call","Mute","लिहा","Speaker");
            assertNull(find(a.getWindow().getDecorView(),"Add call"));
            assertNull(find(a.getWindow().getDecorView(),"Hold"));
            java.util.ArrayList<String> result=new java.util.ArrayList<>();
            a.tool("choose",SecretaryPrompt.obj("first","विजय","second","संजय"),
                response -> result.add(response.optString("selected_detail")));
            render(a,"choices","विजय","संजय","दोन्ही नाहीत");
            checkSecretaryLayout(a);
            click(a,"विजय");
            assertEquals(java.util.Collections.singletonList("विजय"),result);
            assertNull(find(a.getWindow().getDecorView(),"संजय"));
        }
    }

    private static void checkSecretaryLayout(SecretaryActivity a) {
        ViewGroup content=a.findViewById(android.R.id.content);
        ViewGroup root=(ViewGroup)content.getChildAt(0);
        int usable=root.getHeight()-root.getPaddingTop()-root.getPaddingBottom();
        assertEquals(usable*.75,root.getChildAt(0).getHeight(),1);
        View end=find(root,"End call");
        View option=find(root,"दोन्ही नाहीत");
        assertTrue(end.getHeight()>=a.dp(48));
        assertTrue(option.getHeight()>=a.dp(16));
        android.graphics.Rect hit=new android.graphics.Rect();
        assertTrue(end.getGlobalVisibleRect(hit));
        assertTrue(hit.height()>=a.dp(48));
        assertTrue(option.getGlobalVisibleRect(hit));
        assertEquals(option.getHeight(),hit.height());
        for (String caption:new String[]{"Mute","लिहा","Speaker"}) {
            View item=find(root,caption);
            assertNotNull(caption,item);
            View circle=((android.view.ViewGroup)item.getParent()).getChildAt(0);
            assertTrue(circle.getGlobalVisibleRect(hit));
            assertTrue(hit.height()>=a.dp(48));
        }
        for (String label:new String[]{"विजय","संजय","₹1,500","₹15,000"}) {
            View choice=find(root,label);
            if (choice!=null) {
                assertTrue(label,choice.getGlobalVisibleRect(hit));
                assertEquals(label,choice.getHeight(),hit.height());
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void cameraPreviewAndChoicesCanTakeOverUnfinishedWriting() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.CAMERA);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            View root=a.getWindow().getDecorView();
            var incomplete=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("write_word",SecretaryPrompt.obj(),incomplete::add);
            var camera=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("photo",SecretaryPrompt.obj(),camera::add);
            assertEquals(1,incomplete.size());
            assertTrue(incomplete.get(0).getBoolean("cancelled"));
            assertNull(find(root,"खोडा"));
            // A permission request can be denied immediately while another permission dialog is open.
            if (camera.isEmpty())
                a.onRequestPermissionsResult(22,new String[]{android.Manifest.permission.CAMERA},new int[]{-1});
            assertEquals(1,camera.size());
            assertTrue(camera.toString(),camera.get(0).optString("error").contains("Camera permission declined"));
            shadowOf(app).grantPermissions(android.Manifest.permission.CAMERA);
            click(a,"लिहा");
            a.tool("photo",SecretaryPrompt.obj(),camera::add);
            assertEquals(1,camera.size());
            assertNull(find(root,"पेन"));
            View shutter=find(root,"फोटो काढा");
            View close=find(root,"Cancel");
            assertNotNull(shutter);
            assertNotNull(close);
            assertFalse("Camera capture should be an icon, not text",shutter instanceof TextView);
            assertFalse("Camera close should be an icon, not text",close instanceof TextView);
            assertEquals("Awaiting capture",new org.json.JSONObject(a.snapshot()).getString("photo_state"));
            click(a,"Cancel");
            assertTrue(camera.get(1).has("error"));
            click(a,"लिहा");
            a.tool("show",SecretaryPrompt.obj("text","शुक्रवार"),r -> assertTrue(r.optBoolean("displayed")));
            assertNotNull(find(root,"शुक्रवार"));
            assertNull(find(root,"पेन"));
            click(a,"लिहा");
            a.tool("choose",SecretaryPrompt.obj("first","जाधव","second","यादव"),r -> {});
            assertNotNull(find(root,"जाधव"));
            assertNotNull(find(root,"यादव"));
            assertNull(find(root,"पेन"));
            assertFalse(a.isFinishing());
        }
    }

    private void stroke(View ink,float x,float y,float x2,float y2) {
        long now=android.os.SystemClock.uptimeMillis();
        var first=android.view.MotionEvent.obtain(now,now,android.view.MotionEvent.ACTION_DOWN,x,y,0);
        var last=android.view.MotionEvent.obtain(now,now+20,android.view.MotionEvent.ACTION_UP,x2,y2,0);
        assertTrue(ink.dispatchTouchEvent(first));
        assertTrue(ink.dispatchTouchEvent(last));
        first.recycle();
        last.recycle();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void erasingUndoClearAndSwitchingScreenCancelPendingReading() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            click(a,"लिहा");
            render(a,"pen-ready","पेन","खोडा","मागे","पुसा","रद्द करा");
            View root=a.getWindow().getDecorView();
            ViewGroup editor=(ViewGroup)find(root,"बोटाने नाव किंवा शब्द लिहा").getParent();
            View ink=((ViewGroup)editor.getChildAt(1)).getChildAt(0);
            Bitmap image=Bitmap.createBitmap(ink.getWidth(),ink.getHeight(),Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(image);
            stroke(ink,60,100,240,100);
            click(a,"खोडा");
            stroke(ink,150,60,150,140);
            image.eraseColor(-1);
            ink.draw(canvas);
            assertTrue(android.graphics.Color.red(image.getPixel(150,100))>230);
            assertTrue(android.graphics.Color.red(image.getPixel(80,100))<120);
            click(a,"मागे");
            ink.draw(canvas);
            assertTrue(android.graphics.Color.red(image.getPixel(150,100))<120);
            click(a,"पुसा");
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
            image.eraseColor(-1);
            ink.draw(canvas);
            assertEquals(-1,image.getPixel(150,100));
            click(a,"मागे");
            ink.draw(canvas);
            assertTrue(android.graphics.Color.red(image.getPixel(150,100))<120);
            assertNotNull(find(root,"५ सेकंदांत आपोआप वाचेन…"));
            a.tool("show",SecretaryPrompt.obj("text","सभा"),r -> {});
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
            assertNotNull(find(root,"सभा"));
            assertEquals("Idle",new org.json.JSONObject(a.snapshot()).getString("photo_state"));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void fingerStrokesReadAutomaticallyOnlyAfterFinalPause() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.CAMERA);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            var sent=new java.util.concurrent.atomic.AtomicReference<String>();
            var network=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
                okio.Buffer buffer=new okio.Buffer();
                chain.request().body().writeTo(buffer);
                sent.set(buffer.readUtf8());
                return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(okhttp3.ResponseBody.create(
                            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"अ\"}]}}]}",
                            okhttp3.MediaType.get("application/json"))).build();
            });
            LiveLink link=new LiveLink(a,"local-only",network);
            org.robolectric.util.ReflectionHelpers.setField(a,"live",link);
            click(a,"लिहा");
            render(a,"pad-ready","पुसा","रद्द करा");
            View surface=find(a.getWindow().getDecorView(),"बोटाने नाव किंवा शब्द लिहा");
            ViewGroup editor=(ViewGroup)surface.getParent();
            View ink=((ViewGroup)editor.getChildAt(1)).getChildAt(0);
            long down=android.os.SystemClock.uptimeMillis();
            for (int i=0;i<=2;i++) {
                int type=i==0?android.view.MotionEvent.ACTION_DOWN:i==1?android.view.MotionEvent.ACTION_MOVE:android.view.MotionEvent.ACTION_UP;
                android.view.MotionEvent event=android.view.MotionEvent.obtain(down,down+20*i,type,100+50*i,110,0);
                assertTrue(ink.dispatchTouchEvent(event));
                event.recycle();
            }
            assertNull(sent.get());
            var main=shadowOf(Looper.getMainLooper());
            main.idleFor(java.time.Duration.ofMillis(2300));
            assertNull(sent.get());
            // A last vowel mark must postpone recognition, including time spent holding a finger down.
            var mark=android.view.MotionEvent.obtain(down,down+2400,android.view.MotionEvent.ACTION_DOWN,150,80,0);
            ink.dispatchTouchEvent(mark);
            mark.recycle();
            main.idleFor(java.time.Duration.ofSeconds(6));
            assertNull(sent.get());
            mark=android.view.MotionEvent.obtain(down,down+6400,android.view.MotionEvent.ACTION_UP,150,100,0);
            ink.dispatchTouchEvent(mark);
            mark.recycle();
            main.idleFor(java.time.Duration.ofMillis(4999));
            assertNull(sent.get());
            main.idleFor(java.time.Duration.ofMillis(1));
            for (int i=0;i<500 && find(a.getWindow().getDecorView(),"बरोबर आहे")==null;i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            assertNotNull(sent.get());
            var parts=new org.json.JSONObject(sent.get()).getJSONArray("contents").getJSONObject(0).getJSONArray("parts");
            assertEquals(SecretaryPrompt.WORD,parts.getJSONObject(0).getString("text"));
            byte[] encoded=android.util.Base64.decode(parts.getJSONObject(1).getJSONObject("inlineData").getString("data"),0);
            Bitmap jpeg=android.graphics.BitmapFactory.decodeByteArray(encoded,0,encoded.length);
            assertNotNull(jpeg);
            assertTrue(jpeg.getWidth()<ink.getWidth());
            int center=jpeg.getWidth()/2;
            // Both the detached vowel and the bottom stroke survive the tight crop.
            assertTrue(android.graphics.Color.red(jpeg.getPixel(center,jpeg.getHeight()/2-13))<120);
            assertTrue(android.graphics.Color.red(jpeg.getPixel(center+20,jpeg.getHeight()/2+15))<120);
            assertTrue(android.graphics.Color.red(jpeg.getPixel(10,10))>230);
            assertEquals("",new org.json.JSONObject(a.snapshot()).getString("selected_detail"));
            click(a,"बरोबर आहे");
            assertEquals("अ",new org.json.JSONObject(a.snapshot()).getString("selected_detail"));
            assertFalse(SecretaryStore.ink(a).exists());
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void marathiHandwritingNeedsConfirmationAndCannotAuthorize() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.CAMERA);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.transcript("नाव सांगतो");
            var result=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("write_word",SecretaryPrompt.obj(),result::add);
            render(a,"handwriting","बोटाने नाव किंवा शब्द लिहा","पेन","खोडा","मागे","पुसा","रद्द करा","End call");
            assertNull(find(a.getWindow().getDecorView(),"वाचा"));
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
            assertNotNull(find(a.getWindow().getDecorView(),"बोटाने नाव किंवा शब्द लिहा"));
            ViewGroup root=a.findViewById(android.R.id.content);
            WordEntry pad=(WordEntry)((ViewGroup)find(root,"पुसा").getParent()).getParent().getParent();
            pad.recognized("वि[?]य");
            click(a,"बरोबर आहे");
            assertTrue(result.isEmpty());
            click(a,"पुन्हा लिहा");
            pad.recognized("विजय");
            render(a,"confirm-word","विजय","पुन्हा लिहा","बरोबर आहे","रद्द करा");
            assertTrue(result.isEmpty());
            click(a,"बरोबर आहे");
            assertEquals(1,result.size());
            assertEquals("विजय",result.get(0).optString("selected_detail"));
            var state=new org.json.JSONObject(a.snapshot());
            assertEquals("विजय",state.getString("selected_detail"));
            assertEquals("नाव सांगतो",state.getString("latest"));
            assertFalse(state.getBoolean("waiting_for_signature_answer"));
            assertEquals("",SecretaryStore.draft(a));
            assertFalse(SecretaryStore.ink(a).exists());
        }
    }

    @Test @Config(qualifiers="w320dp-h568dp-night-xhdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void callerCanOpenAndCancelPadDuringChoiceWithoutCamera() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.CAMERA);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            render(a,"secretary-compact-dark","Mute","लिहा","Speaker","End call");
            click(a,"लिहा");
            render(a,"handwriting-compact","पुसा","रद्द करा","End call");
            click(a,"रद्द करा");
            var result=new java.util.ArrayList<org.json.JSONObject>();
            a.tool("choose",SecretaryPrompt.obj("first","विजय","second","संजय"),result::add);
            click(a,"लिहा");
            assertNotNull(find(a.getWindow().getDecorView(),"पुसा"));
            a.onBackPressed();
            assertEquals(1,result.size());
            assertTrue(result.get(0).has("error"));
            assertFalse(a.isFinishing());
            assertFalse(new org.json.JSONObject(a.snapshot()).getBoolean("waiting_for_detail"));
        }
    }

    @Test @Config(qualifiers="w780dp-h360dp-land-night-xhdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void landscapeDarkChoicesFit() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.tool("choose",SecretaryPrompt.obj("first","₹1,500","second","₹15,000"),ignored -> {});
            render(a,"choices-landscape","₹1,500","₹15,000","दोन्ही नाहीत","End call");
            checkSecretaryLayout(a);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void deniedMicrophoneHasRecoveryAndNoStaleControls() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.onRequestPermissionsResult(21,new String[]{android.Manifest.permission.RECORD_AUDIO},new int[]{-1});
            render(a,"mic-permission","Close","App settings","Call ended");
            assertNull(find(a.getWindow().getDecorView(),"Mute"));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void lateHandwritingResultNeverSwapsTheWordUnderTheCallersFinger() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            click(a,"लिहा");
            WordEntry editor=org.robolectric.util.ReflectionHelpers.getField(a,"wordEntry");
            editor.recognized(0,"रश्मी");
            editor.offerAlternative(-1,"अमृता");
            assertNull(find(a.getWindow().getDecorView(),"अमृता"));
            editor.offerAlternative(0,"रश्मि");
            var first=(TextView)org.robolectric.util.ReflectionHelpers.getField(editor,"exact");
            assertEquals("रश्मी",first.getText().toString());
            click(a,"रश्मि");
            assertEquals("रश्मि",first.getText().toString());
            editor.offerAlternative(0,"अनिता");
            assertEquals("रश्मि",first.getText().toString());
            assertEquals("",new org.json.JSONObject(a.snapshot()).optString("selected_detail"));
            click(a,"बरोबर आहे");
            assertEquals("रश्मि",new org.json.JSONObject(a.snapshot()).getString("selected_detail"));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void readingEditHighlightsOnlyRequestedTimeAndExpires() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            String text="सूचना\nपुनर्विकासाबाबत चर्चा\nसर्व सभासदांनी सोसायटीच्या ऑफिसमध्ये यावे.\nबैठक दुपारी चार वाजता आहे.";
            a.transcript("बैठक दुपारी चार वाजता आहे.");
            String[] ticket={""};
            a.tool("read_context",SecretaryPrompt.obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("write_notice",SecretaryPrompt.obj("old","","replacement",text,"ticket",ticket[0]),r -> assertFalse(r.toString(),r.has("error")));
            a.transcript("चार ऐवजी पाच वाजता करा.");
            a.tool("read_context",SecretaryPrompt.obj(),r -> ticket[0]=r.optString("ticket"));
            a.tool("write_notice",SecretaryPrompt.obj("old","चार","replacement","पाच","ticket",ticket[0]),r -> assertFalse(r.toString(),r.has("error")));
            String target="बैठक दुपारी पाच वाजता आहे.";
            render(a,"reading","04",target);
            TextView line=(TextView)find(a.getWindow().getDecorView(),target);
            var marked=(android.text.Spanned)line.getText();
            var marks=marked.getSpans(0,marked.length(),android.text.style.BackgroundColorSpan.class);
            assertEquals(1,marks.length);
            assertEquals("पाच",target.substring(marked.getSpanStart(marks[0]),marked.getSpanEnd(marks[0])));
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(7100));
            assertEquals(target,line.getText().toString());
            assertFalse(line.getText() instanceof android.text.Spanned);
            assertEquals(text.replace("चार","पाच"),SecretaryStore.draft(a));
        }
    }

    @Test @Config(qualifiers="w320dp-h568dp-xhdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void compactSecretaryKeepsChoicesAndCallControlsVisible() throws Exception {
        shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO);
        try (var controller=Robolectric.buildActivity(SecretaryActivity.class).setup()) {
            SecretaryActivity a=controller.get();
            a.tool("choose",SecretaryPrompt.obj("first","विजय","second","संजय"),ignored -> {});
            render(a,"choices-compact","विजय","संजय","दोन्ही नाहीत","End call");
            checkSecretaryLayout(a);
        }
    }

    private static void render(Page a, String name, String... expected) throws Exception {
        View screen = a.findViewById(android.R.id.content);
        int w = a.dp(a.getResources().getConfiguration().screenWidthDp);
        int h = a.dp(a.getResources().getConfiguration().screenHeightDp);
        screen.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        screen.layout(0, 0, w, h);
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        screen.draw(new Canvas(image));
        File out = new File("build/reports/screens");
        out.mkdirs();
        try (FileOutputStream file = new FileOutputStream(new File(out, name + ".png"))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, file);
        }
        for (String label : expected) {
            View v = find(screen, label);
            assertNotNull(label, v);
            assertTrue(label, v.getWidth() > 0 && v.getHeight() > 0);
        }
    }
}
