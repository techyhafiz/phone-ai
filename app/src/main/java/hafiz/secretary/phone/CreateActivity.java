package hafiz.secretary.phone;

import android.Manifest;
import android.content.Context;
import android.accounts.AccountManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.CompletableFuture;

public final class CreateActivity extends Page {
    private static final int ACCOUNT = 1, WRITE = 2;
    private EditText name, phone;
    private TextView account;
    private String selected;
    private boolean accountChosen;
    private LinearLayout save, editor;
    private OngoingCallBar callBar;
    private android.view.View cancel;
    private CompletableFuture<Boolean> writing;

    @Override @SuppressWarnings("unchecked")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = column();
        pad(form, 16, 16);
        callBar = new OngoingCallBar(this);
        form.addView(callBar, margin(FILL, WRAP, 0, 4));
        scroll.addView(form);
        content(scroll);
        LinearLayout header = row();
        cancel = icon(R.drawable.ic_close, soft, "Cancel", this::finish);
        header.addView(cancel, size(48, 48));
        header.addView(text("Create new contact", 22, ink, false));
        form.addView(header, size(FILL, 64));
        account = text("", 16, primary, true);
        pad(account, 18, 16);
        tap(account, card, 22, this::choose);
        form.addView(account, margin(FILL, WRAP, 0, 12));
        name = field(form, "Name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        phone = field(form, "Phone number", InputType.TYPE_CLASS_PHONE);
        name.setText(state == null ? "" : state.getString("name"));
        phone.setText(state == null ? getIntent().getStringExtra("number") : state.getString("phone"));
        if (state != null) selected = state.getString("account");
        save = button(R.drawable.ic_person_add, "Save to Google", BLUE, WHITE, this::saveGoogle);
        form.addView(save, margin(FILL, 54, 0, 16));
        editor = button(0, "Open device contact editor", panel, primary, this::deviceEditor);
        form.addView(editor, size(FILL, 52));
        TextView hint = text("Google contacts sync through your phone’s account settings. "
                + "Use the device editor for other accounts or more fields.", 14, soft, false);
        hint.setGravity(Gravity.CENTER);
        pad(hint, 8, 20);
        form.addView(hint);
        writing = (CompletableFuture<Boolean>) getLastNonConfigurationInstance();
        refresh();
        if (writing != null) observe();
        else if (selected == null) {
            Context app = getApplicationContext();
            Directory.IO.execute(() -> {
                String last = app.getSharedPreferences("contacts", MODE_PRIVATE).getString("lastGoogle", null);
                String suggested = GoogleAccounts.defaultAccount(app, last);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || accountChosen || writing != null) return;
                    selected = suggested;
                    refresh();
                });
            });
        }
    }

    private EditText field(LinearLayout form, String title, int type) {
        EditText edit = new EditText(this);
        // A phone key listener can silently strip extension text on paste.
        // Request the phone keyboard but validate the entire original string.
        if (type == InputType.TYPE_CLASS_PHONE) edit.setRawInputType(type);
        else edit.setInputType(type);
        edit.setSingleLine();
        edit.setHint(title);
        edit.setTextColor(ink);
        edit.setHintTextColor(soft);
        edit.setTextSize(18);
        edit.setBackground(shape(high, 20));
        pad(edit, 18, 14);
        form.addView(edit, margin(FILL, WRAP, 0, 6));
        return edit;
    }

    @Override public Object onRetainNonConfigurationInstance() { return writing; }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("name", name.getText().toString());
        b.putString("phone", phone.getText().toString());
        b.putString("account", selected);
    }

    private void refresh() {
        account.setText(selected == null ? "Choose a Google account" : "Google  ·  " + selected);
        for (android.view.View v : new android.view.View[]{save, name, phone, account, cancel, editor}) {
            v.setEnabled(writing == null);
        }
        save.setAlpha(writing == null ? 1f : .5f);
    }

    private void choose() {
        try {
            startActivityForResult(AccountManager.newChooseAccountIntent(null, null,
                    new String[]{Directory.GOOGLE}, null, null, null, null), ACCOUNT);
        } catch (ActivityNotFoundException | SecurityException unavailable) { noAccount(); }
    }

    private void noAccount() {
        new AlertDialog.Builder(this).setTitle("Google account unavailable")
                .setMessage("Add a Google account in Android settings or use the device contact editor.")
                .setPositiveButton("Device editor", (d, w) -> deviceEditor())
                .setNegativeButton("Cancel", null).show();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != ACCOUNT || result != RESULT_OK) return;
        if (data == null || !Directory.GOOGLE.equals(data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE))
                || data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) == null
                || data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME).trim().isEmpty()) {
            selected = null;
            refresh();
            noAccount();
            return;
        }
        accountChosen = true;
        selected = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        refresh();
    }

    private void deviceEditor() {
        if (writing != null) return;
        Intent edit = new Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                .putExtra(ContactsContract.Intents.Insert.NAME, name.getText().toString())
                .putExtra(ContactsContract.Intents.Insert.PHONE, phone.getText().toString());
        if (launch(edit)) finish();
    }

    private void saveGoogle() {
        if (writing != null) return;
        String label = name.getText().toString().trim();
        String number = Numbers.clean(phone.getText().toString());
        if (label.isEmpty()) { name.setError("Enter a name"); name.requestFocus(); return; }
        if (!Numbers.callable(number)) { phone.setError("Enter a phone number"); phone.requestFocus(); return; }
        if (selected == null) { choose(); return; }
        if (!granted(Manifest.permission.WRITE_CONTACTS)) {
            requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, WRITE);
            return;
        }
        String target = selected;
        ContentResolver resolver = getApplicationContext().getContentResolver();
        Context app = getApplicationContext();
        writing = CompletableFuture.supplyAsync(() -> {
            try {
                if (!GoogleAccounts.available(app, target)) return false;
                ContentProviderResult[] rows = resolver.applyBatch(ContactsContract.AUTHORITY,
                        Directory.googleContact(target, label, number));
                boolean saved = rows != null && rows.length == 3 && rows[0].uri != null
                        && rows[1].uri != null && rows[2].uri != null;
                if (saved) app.getSharedPreferences("contacts", MODE_PRIVATE).edit()
                        .putString("lastGoogle", target).apply();
                return saved;
            } catch (Exception failure) { return false; }
        }, Directory.IO);
        refresh();
        observe();
    }

    private void observe() {
        writing.thenAccept(success -> runOnUiThread(() -> {
            if (isDestroyed() || isFinishing() || isChangingConfigurations()) return;
            if (success) {
                toast("Saved to " + selected + " on this device");
                finish();
            } else {
                writing = null;
                refresh();
                toast("Couldn’t save. Check the account or try the device editor.");
            }
        }));
    }

    @Override protected void onResume() {
        super.onResume();
        PhoneService.homeChanged = callBar::refresh;
        callBar.refresh();
    }

    @Override protected void onPause() {
        PhoneService.homeChanged = null;
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (writing == null) super.onBackPressed();
        else toast("Saving contact…");
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != WRITE) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) saveGoogle();
        else toast("Allow editing contacts or use the device editor");
    }
}
