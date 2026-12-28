package hafiz.secretary.phone;

import static android.Manifest.permission.WRITE_CONTACTS;
import static hafiz.secretary.phone.DialerTest.click;
import static hafiz.secretary.phone.DialerTest.find;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Looper;
import android.provider.ContactsContract;
import android.widget.EditText;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ContactSaveTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private final Account selected = new Account("b@example.invalid", Directory.GOOGLE);
    private final Provider provider = new Provider();

    @Before public void setup() {
        shadowOf(app).grantPermissions(WRITE_CONTACTS);
        shadowOf(AccountManager.get(app)).addAccount(new Account("a@example.invalid", Directory.GOOGLE));
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider);
    }

    private void fill(CreateActivity a) {
        ((EditText) find(a.getWindow().getDecorView(), "")).setText("Sample");
        var root = a.getWindow().getDecorView();
        click(a, find(root, "Choose a Google account") != null
                ? "Choose a Google account" : "Google  ·  a@example.invalid");
        var request = shadowOf(a).getNextStartedActivityForResult();
        a.onActivityResult(request.requestCode, Activity.RESULT_OK, new Intent()
                .putExtra(AccountManager.KEY_ACCOUNT_TYPE, selected.type)
                .putExtra(AccountManager.KEY_ACCOUNT_NAME, selected.name));
    }

    private void drain() throws Exception {
        Directory.IO.submit(() -> {}).get(10, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void largestGoogleAddressBookWinsWhenThereIsNoLastSave() throws Exception {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS);
        provider.people = new Object[][] {
                {"a@example.invalid", 1L}, {"a@example.invalid", 1L}, {"a@example.invalid", 1L},
                {selected.name, 2L}, {selected.name, 3L}
        };
        try (var controller = Robolectric.buildActivity(CreateActivity.class,
                new Intent(app, CreateActivity.class).putExtra("number", "5550102")).setup()) {
            var a = controller.get();
            drain();
            assertNotNull(find(a.getWindow().getDecorView(), "Google  ·  " + selected.name));
            assertEquals(0, provider.attempts);
            ((EditText) find(a.getWindow().getDecorView(), "")).setText("Sample");
            click(a, "Save to Google");
            drain();
            assertEquals(1, provider.attempts);
            assertEquals(selected.name, provider.target);
        }
    }

    @Test public void aTieWithoutAnAvailableLastAccountRequiresAChoice() {
        shadowOf(AccountManager.get(app)).addAccount(selected);
        assertNull(GoogleAccounts.defaultAccount(app, null));
        assertNull(GoogleAccounts.defaultAccount(app, "absent@example.invalid"));
        assertEquals(selected.name, GoogleAccounts.defaultAccount(app, selected.name));
    }

    @Test public void lastSaveToSmallerAccountWinsEvenWhenOnlyVisibleInContacts() {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS);
        provider.people = new Object[][] {
                {"a@example.invalid", 1L}, {"a@example.invalid", 2L},
                {selected.name, 3L}, {selected.name, 4L}, {"c@example.invalid", 5L}
        };
        assertEquals("c@example.invalid", GoogleAccounts.defaultAccount(app, "c@example.invalid"));
        assertEquals(selected.name, GoogleAccounts.defaultAccount(app, selected.name));
    }

    @Test public void editorPrefillsLastSaveAndFallsBackAfterAccountRemoval() throws Exception {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS);
        app.getSharedPreferences("contacts", 0).edit().putString("lastGoogle", selected.name).apply();
        provider.people = new Object[][] {
                {"a@example.invalid", 1L}, {"a@example.invalid", 2L}, {selected.name, 3L}
        };
        try (var controller = Robolectric.buildActivity(CreateActivity.class).setup()) {
            drain();
            assertNotNull(find(controller.get().getWindow().getDecorView(), "Google  ·  " + selected.name));
        }
        provider.people = new Object[][] {{"a@example.invalid", 1L}, {"a@example.invalid", 2L}};
        try (var controller = Robolectric.buildActivity(CreateActivity.class).setup()) {
            drain();
            assertNotNull(find(controller.get().getWindow().getDecorView(), "Google  ·  a@example.invalid"));
            assertEquals(0, provider.attempts);
        }
    }

    @Test public void lateAccountSuggestionDoesNotOverrideManualChoice() throws Exception {
        var gate = new CountDownLatch(1);
        Directory.IO.submit(() -> gate.await(10, TimeUnit.SECONDS));
        try (var controller = Robolectric.buildActivity(CreateActivity.class,
                new Intent(app, CreateActivity.class).putExtra("number", "5550102")).setup()) {
            fill(controller.get());
            gate.countDown();
            drain();
            assertNotNull(find(controller.get().getWindow().getDecorView(), "Google  ·  " + selected.name));
        } finally { gate.countDown(); }
    }

    @Test public void removedAccountCannotFallBackAndProviderFailureAllowsRetry() throws Exception {
        Intent intent = new Intent(app, CreateActivity.class).putExtra("number", "5550102");
        try (var controller = Robolectric.buildActivity(CreateActivity.class, intent).setup()) {
            var a = controller.get();
            fill(a);
            click(a, "Save to Google");
            drain();
            assertEquals(0, provider.attempts);
            assertFalse(a.isFinishing());

            shadowOf(AccountManager.get(app)).addAccount(selected);
            provider.fail = true;
            click(a, "Save to Google");
            drain();
            assertEquals(1, provider.attempts);
            assertFalse(a.isFinishing());

            provider.fail = false;
            click(a, "Save to Google");
            drain();
            assertTrue(a.isFinishing());
            assertEquals(2, provider.attempts);
            assertEquals(selected.name, provider.target);
        }
    }

    @Test public void doubleSaveAndRotationWriteOneBatchToAccountB() throws Exception {
        shadowOf(AccountManager.get(app)).addAccount(selected);
        Intent intent = new Intent(app, CreateActivity.class).putExtra("number", "5550102");
        CountDownLatch gate = new CountDownLatch(1);
        try (var controller = Robolectric.buildActivity(CreateActivity.class, intent).setup()) {
            var a = controller.get();
            fill(a);
            Directory.IO.submit(() -> gate.await(10, TimeUnit.SECONDS));
            click(a, "Save to Google");
            click(a, "Save to Google");
            a = controller.recreate().get();
            gate.countDown();
            drain();
            assertTrue(a.isFinishing());
            assertEquals(1, provider.attempts);
            assertEquals(selected.name, provider.target);
        } finally {
            gate.countDown();
        }
    }

    @Test public void invalidExtensionIsNotSilentlyConvertedIntoDigits() throws Exception {
        Intent intent = new Intent(app, CreateActivity.class).putExtra("number", "5550102 ext 3");
        try (var controller = Robolectric.buildActivity(CreateActivity.class, intent).setup()) {
            var a = controller.get();
            fill(a);
            click(a, "Save to Google");
            var phone = (EditText) find(a.getWindow().getDecorView(), "5550102 ext 3");
            assertNotNull(phone.getError());
            drain();
            assertEquals(0, provider.attempts);
        }
    }

    private static final class Provider extends ContentProvider {
        int attempts;
        String target;
        boolean fail;
        Object[][] people = {};
        @Override public ContentProviderResult[] applyBatch(ArrayList<ContentProviderOperation> ops) {
            attempts++;
            if (fail) throw new SecurityException("Provider denied write");
            target = ops.get(0).resolveValueBackReferences(null, 0)
                    .getAsString(ContactsContract.RawContacts.ACCOUNT_NAME);
            ContentProviderResult[] results = new ContentProviderResult[ops.size()];
            for (int i = 0; i < results.length; i++) {
                results[i] = new ContentProviderResult(Uri.withAppendedPath(ops.get(i).getUri(), "1"));
            }
            return results;
        }
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new AssertionError(); }
        @Override public int delete(Uri uri, String where, String[] args) { throw new AssertionError(); }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new AssertionError(); }
        @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
            assertEquals(ContactsContract.RawContacts.CONTENT_URI, uri);
            assertEquals(Directory.GOOGLE, args[0]);
            assertTrue(where.contains(ContactsContract.RawContacts.DELETED + "=0"));
            MatrixCursor cursor = new MatrixCursor(columns);
            for (Object[] row : people) {
                if (args.length == 1) cursor.addRow(row);
                else if (args[1].equals(row[0])) cursor.addRow(new Object[]{row[1]});
            }
            return cursor;
        }
    }
}
