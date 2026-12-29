package hafiz.secretary.phone;

import static android.Manifest.permission.*;
import static hafiz.secretary.phone.Directory.Entry;
import static hafiz.secretary.phone.Directory.Recent;

import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.BlockedNumberContract.BlockedNumbers;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

public final class MainActivity extends Page {
    static final int RECENTS = 0, CONTACTS = 1, KEYPAD = 2, MANAGE = 3;
    private static final int ROLE = 10, VOICE = 11, CALL = 12, STAR = 13, SIM = 14, ACCESS = 15;
    private static final String[] TABS = {"Recents", "Contacts", "Keypad", "Manage"};
    private static final int[] ICONS = {R.drawable.ic_schedule, R.drawable.ic_group, R.drawable.ic_dialpad, R.drawable.ic_notices};
    private final ImageView[] navIcons = new ImageView[TABS.length];
    private final TextView[] navLabels = new TextView[TABS.length];
    private ManageView manage;
    private int tab = RECENTS, generation;
    private android.os.CancellationSignal quickDirectory, fullDirectory;
    int filter;
    private boolean resumed, picking;
    private String query = "", pendingNumber;
    private long pendingStar;
    private boolean pendingValue, awaitingCallPermission;
    private String lastNumber;
    private long lastCallAt;
    private EditText search;
    private ImageView leading, mic, overflow;
    private LinearLayout header, filters, nav, updateBanner;
    private TextView updateLabel, updateAction;
    private OngoingCallBar returnCall;
    private ListView list;
    private LinearLayout capsule, home;
    private FrameLayout overlay;
    private HomeList favorites;
    private DialPad pad;
    private HomeList adapter;
    private TelecomManager telecom;
    private PhoneAccountHandle chosen;
    private SharedPreferences flags;
    private final Handler handler = new Handler(android.os.Looper.getMainLooper());
    private final Runnable reload = this::load;
    private boolean dataDirty = true;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean self) {
            photos.clear();
            dataDirty = true;
            handler.removeCallbacks(reload);
            handler.postDelayed(reload, 220);
        }
    };
    Directory data;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        android.content.Context store=getApplicationContext();
        // Run storage migrations on STORAGE_IO so dialer contacts/recents loading is never blocked.
        SecretaryStore.STORAGE_IO.execute(() -> {
            if (!SecretaryStore.migrateNotices(store)) runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) toast("Could not protect all older notices. Keep the app installed and retry.");
            });
            if (SecretaryStore.legacyInk(store).isFile() && !SecretaryStore.migrateInk(store)) runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed())
                    toast("Could not protect the old signature. Replace or delete it in Manage → ⋮.");
            });
        });
        telecom = getSystemService(TelecomManager.class);
        flags = getSharedPreferences("spam", MODE_PRIVATE);
        Directory warm = Directory.cached;
        if (warm != null && (granted(READ_CONTACTS) || warm.contacts.isEmpty() && warm.me == null)
                && (canReadCalls() || warm.recents.isEmpty())) {
            data = warm;
        } else {
            data = new Directory(this);
        }
        LinearLayout root = home = column();
        returnCall = new OngoingCallBar(this);
        root.addView(returnCall, margin(FILL, WRAP, 12, 6));
        buildUpdateBanner(root);
        buildSearch();
        root.addView(header, size(FILL, WRAP));
        filters = row();
        String[] labels = {"All", "Missed", "Spam"};
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            FrameLayout slot = new FrameLayout(this);
            TextView chip = center(labels[i], 14, soft, true);
            pad(chip, 16, 0);
            slot.addView(chip, new FrameLayout.LayoutParams(WRAP, dp(30), Gravity.CENTER));
            slot.setOnClickListener(v -> { filter = index; refresh(true); });
            filters.addView(slot, margin(WRAP, 48, 4, 0));
        }
        pad(filters, 12, 0);
        root.addView(filters, size(FILL, 48));

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setItemsCanFocus(true);
        adapter = new HomeList(this);
        list.setAdapter(adapter);
        body.addView(list, new FrameLayout.LayoutParams(FILL, FILL));
        capsule = button(R.drawable.ic_star_border, "Favorites", BLUE, WHITE, this::showFavorites);
        capsule.setContentDescription("Open favorites and frequently dialed");
        pad(capsule, 18, 0);
        capsule.setElevation(dp(4));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(WRAP, dp(50), Gravity.BOTTOM | Gravity.END);
        fp.setMargins(dp(16), dp(12), dp(16), dp(14));
        body.addView(capsule, fp);
        root.addView(body, grow(FILL, 0));
        manage = new ManageView(this);
        root.addView(manage, grow(FILL, 0));
        pad = new DialPad(this);
        root.addView(pad, size(FILL, WRAP));
        root.addView(divider(), size(FILL, 1));
        nav = row();
        nav.setBackgroundColor(panel);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            navIcons[i] = image(ICONS[i], soft);
            item.addView(navIcons[i], size(i == MANAGE ? 46 : 64, 32));
            navLabels[i] = center(TABS[i], i == MANAGE ? 11 : 12, soft, true);
            item.addView(navLabels[i], size(FILL, 23));
            tap(item, Color.TRANSPARENT, 20, () -> go(index));
            LinearLayout.LayoutParams slot = grow(0, 76);
            if (i == MANAGE) slot.weight = .78f;
            nav.addView(item, slot);
        }
        root.addView(nav, size(FILL, WRAP));
        FrameLayout screen = new FrameLayout(this);
        screen.addView(root);
        buildFavorites(screen);
        content(screen);
        UpdateJobService.schedule(getApplicationContext());
        if (state == null) {
            intent(getIntent());
        } else {
            tab = state.getInt("tab");
            filter = state.getInt("filter");
            picking = state.getBoolean("picking");
            lastNumber = state.getString("lastNumber");
            lastCallAt = state.getLong("lastCallAt");
            pendingStar = state.getLong("star");
            pendingValue = state.getBoolean("value");
            chosen = state.getParcelable("sim");
            pad.open = state.getBoolean("pad");
            if (state.getBoolean("invalid")) pad.reject();
            else pad.set(state.getString("digits", ""));
            search.setText(state.getString("query", ""));
            refresh(false);
            list.setSelection(state.getInt("position"));
            if (state.getBoolean("favorites")) showFavorites();
        }
    }

    private void buildFavorites(FrameLayout screen) {
        overlay = new FrameLayout(this);
        overlay.setVisibility(View.GONE);
        overlay.setBackgroundColor(0x66091328);
        overlay.setOnClickListener(v -> hideFavorites());
        screen.addView(overlay);
        LinearLayout sheet = column();
        sheet.setClickable(true);
        sheet.setBackground(shape(surface, 30));
        pad(sheet, 14, 12);
        LinearLayout title = row();
        title.addView(text("Favorites", 22, ink, true), grow(0, 52));
        title.addView(button(R.drawable.ic_add, "Add", high, primary, this::pickFavorite));
        title.addView(icon(R.drawable.ic_close, soft, "Close favorites", this::hideFavorites), size(48, 48));
        title.setPadding(dp(8), 0, 0, 0);
        sheet.addView(title, size(FILL, 60));
        ListView people = new ListView(this);
        people.setDivider(null);
        people.setItemsCanFocus(true);
        people.setSelector(android.R.color.transparent);
        favorites = new HomeList(this);
        people.setAdapter(favorites);
        sheet.addView(people, grow(FILL, 0));
        int height = Math.min(620, getResources().getConfiguration().screenHeightDp * 3 / 4);
        var bounds = new FrameLayout.LayoutParams(FILL, dp(height), Gravity.BOTTOM);
        bounds.setMargins(dp(10), dp(12), dp(10), dp(10));
        overlay.addView(sheet, bounds);
    }

    void showFavorites() {
        cancelPendingCall();
        hideKeyboard();
        favorites.populateFavorites();
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        home.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        overlay.setVisibility(View.VISIBLE);
    }

    void callSecretary() {
        hideFavorites();
        cancelPendingCall();
        if (PhoneService.current() != null) { toast("Finish the phone call first"); return; }
        if (!SecretaryStore.hasKey(this)) {
            go(MANAGE);
            manage.keyDialog(this::callSecretary);
            return;
        }
        if (tab == MANAGE) go(RECENTS);
        launch(SecretaryCallService.screen(this));
    }

    private void hideFavorites() {
        if (overlay.getVisibility() != View.VISIBLE) return;
        overlay.setVisibility(View.GONE);
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        home.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        header.requestFocus();
    }

    private void buildSearch() {
        header = column();
        LinearLayout bar = row();
        bar.setBackground(shape(high, 36));
        pad(bar, 4, 0);
        leading = icon(R.drawable.ic_search, soft, "Search", () -> {
            if (picking || !query.isEmpty() || search.hasFocus()) {
                if (picking) { go(RECENTS); showFavorites(); return; }
                clearSearch();
                refresh(true);
            } else {
                search.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            }
        });
        bar.addView(leading, size(46, 48));
        search = new EditText(this);
        search.setTextColor(ink);
        search.setTextSize(15);
        search.setHintTextColor(soft);
        search.setBackground(null);
        search.setSingleLine();
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(0, 0, 0, 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                cancelPendingCall();
                query = s.toString().trim();
                if (pad != null) refresh(true);
            }
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable e) {}
        });
        search.setOnFocusChangeListener((v, focus) -> {
            if (focus && pad.open) { cancelPendingCall(); pad.open = false; refresh(true); }
            updateSearch();
        });
        search.setOnEditorActionListener((v, action, e) -> { hideKeyboard(); return true; });
        bar.addView(search, grow(0, 52));
        mic = icon(R.drawable.ic_mic, soft, "Voice search", () -> {
            if (!query.isEmpty()) search.setText("");
            else {
                try { startActivityForResult(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM), VOICE); }
                catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                    toast("Voice search is unavailable on this phone");
                }
            }
        });
        bar.addView(mic, size(46, 48));
        overflow = icon(R.drawable.ic_more_vert, soft, "More options", this::menu);
        bar.addView(overflow, size(46, 48));
        header.addView(bar, margin(FILL, 52, 16, 0));
        header.setPadding(0, dp(16), 0, dp(4));
        header.setFocusableInTouchMode(true);
        header.requestFocus();
    }

    private void updateSearch() {
        boolean back = picking || search.hasFocus() || !query.isEmpty();
        leading.setImageResource(back ? R.drawable.ic_arrow_back : R.drawable.ic_search);
        leading.setContentDescription(back ? "Back" : "Search");
        mic.setImageResource(query.isEmpty() ? R.drawable.ic_mic : R.drawable.ic_close);
        mic.setContentDescription(query.isEmpty() ? "Voice search" : "Clear search");
        int available = dp(getResources().getConfiguration().screenWidthDp - 178);
        String hint = picking ? "Choose a favorite" : "Search contacts & places";
        if (search.getPaint().measureText(hint) > available) hint = "Search contacts";
        if (search.getPaint().measureText(hint) > available) hint = "Search";
        search.setHint(hint);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("tab", tab);
        b.putBoolean("favorites", overlay.getVisibility() == View.VISIBLE);
        b.putInt("filter", filter);
        b.putBoolean("picking", picking);
        // A restored screen must never replay a request to place a call.
        b.putString("lastNumber", lastNumber);
        b.putLong("lastCallAt", lastCallAt);
        b.putBoolean("invalid", pad.invalid);
        b.putLong("star", pendingStar);
        b.putBoolean("value", pendingValue);
        b.putParcelable("sim", chosen);
        b.putBoolean("pad", pad.open);
        b.putString("digits", pad.number);
        b.putString("query", query);
        b.putInt("position", list.getFirstVisiblePosition());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        intent(intent);
    }

    private void intent(Intent intent) {
        Uri uri = intent.getData();
        if (Intent.ACTION_DIAL.equals(intent.getAction()) || uri != null && "tel".equals(uri.getScheme())) {
            String value = uri == null ? "" : uri.getSchemeSpecificPart();
            String number = Numbers.clean(value);
            boolean invalid = uri != null && (!"tel".equals(uri.getScheme()) || uri.getFragment() != null
                    || !uri.isOpaque() || !value.isEmpty() && !Numbers.callable(number));
            dial(invalid ? "" : number);
            if (invalid) pad.reject();
        } else {
            go(RECENTS);
            if (intent.getBooleanExtra("missed", false)) { filter = 1; refresh(true); }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        // Drop cached names, suggestions and redial data immediately if permissions/role were revoked.
        if (!granted(READ_CONTACTS) && (!data.contacts.isEmpty() || data.me != null || !data.recents.isEmpty())
                || !canReadCalls() && !data.recents.isEmpty()) {
            photos.clear();
            Directory.cached = null;
            data = new Directory(this);
            dataDirty = true;
            refresh(false);
        }
        if (granted(READ_CONTACTS)) observe(ContactsContract.AUTHORITY_URI);
        if (canReadCalls()) observe(Calls.CONTENT_URI);
        PhoneService.homeChanged = this::callBanner;
        callBanner();
        if (tab==MANAGE) manage.refresh();
        if (dataDirty || (!data.hasContacts && granted(READ_CONTACTS)) || (!data.hasCalls && canReadCalls())) {
            load();
        } else {
            // Silently refresh in background without clearing cached avatars or showing empty states.
            load();
        }
        pad.updateSim();
        AppUpdater.resumePendingInstall(this);
        AppUpdater.autoCheck(this, this::onUpdateState);
    }

    private void buildUpdateBanner(LinearLayout root) {
        updateBanner = row();
        android.graphics.drawable.GradientDrawable bg = shape(0xffeff6ff, 16);
        bg.setStroke(dp(1), 0xffbfdbfe);
        updateBanner.setBackground(bg);
        updateBanner.setGravity(Gravity.CENTER_VERTICAL);
        updateBanner.setVisibility(View.GONE);
        pad(updateBanner, 14, 10);
        updateLabel = text("", 14, 0xff0f172a, true);
        updateBanner.addView(updateLabel, grow(0, WRAP));
        updateAction = center("Install", 13, WHITE, true);
        updateAction.setBackground(shape(BLUE, 14));
        pad(updateAction, 14, 8);
        updateAction.setOnClickListener(v -> AppUpdater.install(this,AppUpdater.readyUpdate()));
        updateBanner.addView(updateAction, margin(WRAP, WRAP, 6, 0));
        root.addView(updateBanner, margin(FILL, WRAP, 12, 4));
    }

    void checkForUpdates() {
        AppUpdater.manualCheck(this, this::onUpdateState);
    }
    boolean canShowUpdate() { return resumed && !isFinishing() && !isDestroyed(); }

    private void onUpdateState(AppUpdater.State state, AppUpdater.Release release, java.io.File apk, String message, boolean manual) {
        if (isFinishing() || isDestroyed()) return;
        switch (state) {
            case CHECKING -> {
                if (manual) toast(message);
            }
            case DOWNLOADING -> {
                updateLabel.setText(getString(R.string.update_downloading,release.versionName));
                updateAction.setVisibility(View.GONE);
                updateBanner.setVisibility(View.VISIBLE);
            }
            case READY -> {
                updateLabel.setText(getString(R.string.update_ready,release.versionName));
                updateAction.setVisibility(View.VISIBLE);
                updateBanner.setVisibility(View.VISIBLE);
                if (resumed && (manual || AppUpdater.shouldAutoPrompt(release))) {
                    AppUpdater.install(this,AppUpdater.readyUpdate());
                }
            }
            case UP_TO_DATE -> {
                updateBanner.setVisibility(View.GONE);
                if (manual && message != null) toast(message);
            }
            case ERROR -> {
                AppUpdater.ReadyUpdate cached=AppUpdater.readyUpdate();
                if (cached==null || !cached.apk().isFile()) updateBanner.setVisibility(View.GONE);
                else {
                    updateLabel.setText(getString(R.string.update_ready,cached.release().versionName));
                    updateAction.setVisibility(View.VISIBLE);
                }
                if (manual && message != null) toast(message);
            }
        }
    }

    private void observe(Uri uri) {
        try { getContentResolver().registerContentObserver(uri, true, observer); }
        catch (SecurityException denied) { /* Refresh again on resume. */ }
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        generation++;
        cancelDirectoryLoad();
        handler.removeCallbacks(reload);
        getContentResolver().unregisterContentObserver(observer);
        PhoneService.homeChanged = null;
    }

    private void callBanner() {
        returnCall.refresh();
    }

    private void load() {
        if (!resumed) return;
        cancelDirectoryLoad();
        int request = ++generation;
        boolean log = canReadCalls();
        boolean contactsPerm = granted(READ_CONTACTS);
        Directory baseline = data;
        dataDirty = false;
        android.content.Context app = getApplicationContext();
        // Phase 1: If recents are empty, fetch the latest 120 calls immediately using CallLog cached
        // display names/photos so the Recents screen paints in milliseconds without waiting for all contacts.
        if (log && baseline.recents.isEmpty() && !baseline.hasCalls) {
            android.os.CancellationSignal quickRead=quickDirectory=new android.os.CancellationSignal();
            Directory.READ_IO.execute(() -> {
                if (quickRead.isCanceled()) return;
                Directory quick = new Directory(app);
                quick.loadCallsOnly(app,120,quickRead);
                runOnUiThread(() -> {
                    if (quickRead.isCanceled() || request!=generation || !resumed || data!=baseline) return;
                    if (!quick.recents.isEmpty()) {
                        data = quick;
                        refresh(false);
                    }
                });
            });
        }
        // Phase 2: Full contacts + call log load on dedicated READ_IO pool (never blocked by migrations).
        if (contactsPerm || log) {
            android.os.CancellationSignal fullRead=fullDirectory=new android.os.CancellationSignal();
            Directory.READ_IO.execute(() -> {
                if (fullRead.isCanceled()) return;
                Directory snapshot = new Directory(app);
                snapshot.load(app,log,fullRead);
                runOnUiThread(() -> {
                    if (fullRead.isCanceled() || request!=generation || !resumed) return;
                    // Guard against tests replacing `data` manually while an async load was in flight.
                    if (data != baseline && !data.hasCalls && !data.hasContacts && (!data.contacts.isEmpty() || !data.recents.isEmpty())) return;
                    Directory.cached = snapshot;
                    data = snapshot;
                    refresh(false);
                });
            });
        }
    }
    private void cancelDirectoryLoad() {
        if (quickDirectory!=null) quickDirectory.cancel();
        if (fullDirectory!=null) fullDirectory.cancel();
        quickDirectory=null;
        fullDirectory=null;
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        header.requestFocus();
    }

    private void clearSearch() {
        hideKeyboard();
        search.setText("");
    }

    int tab() { return tab; }

    void cancelPendingCall() {
        pendingNumber = null;
    }

    void go(int target) {
        if (target == KEYPAD) {
            if (!pad.open) dial("");
            return;
        }
        hideFavorites();
        cancelPendingCall();
        tab = target;
        picking = false;
        pad.open = false;
        clearSearch();
        refresh(true);
    }

    void dial(String value) {
        hideFavorites();
        picking = false;
        clearSearch();
        pad.open = true;
        pad.set(value);
        pad.updateSim();
        refresh(true);
    }

    void pickFavorite() {
        if (!granted(READ_CONTACTS)) { askContacts(); return; }
        hideFavorites();
        picking = true;
        refresh(true);
    }

    void refresh(boolean top) {
        updateSearch();
        boolean keypad = pad.open;
        int selectedTab = keypad ? KEYPAD : tab;
        boolean normal = !keypad && query.isEmpty() && !picking;
        boolean compact = getResources().getConfiguration().screenHeightDp < 520;
        boolean managing = selectedTab == MANAGE && normal;
        manage.setVisibility(managing ? View.VISIBLE : View.GONE);
        if (managing) manage.refresh();
        ((View) list.getParent()).setVisibility(managing ? View.GONE : View.VISIBLE);
        header.setVisibility(managing || keypad && compact ? View.GONE : View.VISIBLE);
        filters.setVisibility(normal && tab == RECENTS ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            TextView chip = (TextView) ((FrameLayout) filters.getChildAt(i)).getChildAt(0);
            chip.setBackground(shape(i == filter ? selection : high, 20));
            chip.setTextColor(i == filter ? selectedText : soft);
            filters.getChildAt(i).setSelected(i == filter);
        }
        for (int i = 0; i < TABS.length; i++) {
            navIcons[i].setBackground(shape(i == selectedTab ? selection : Color.TRANSPARENT, 32));
            navIcons[i].setColorFilter(i == selectedTab ? selectedText : soft);
            navLabels[i].setTextColor(i == selectedTab ? ink : soft);
            nav.getChildAt(i).setSelected(i == selectedTab);
        }
        nav.setVisibility(compact && keypad ? View.GONE : View.VISIBLE);
        pad.setVisibility(keypad ? View.VISIBLE : View.GONE);
        capsule.setVisibility(normal && tab == RECENTS ? View.VISIBLE : View.GONE);
        if (overlay.getVisibility() == View.VISIBLE) favorites.populateFavorites();
        if (list.isStackFromBottom() != keypad) list.setStackFromBottom(keypad);
        list.setPadding(dp(16), dp(4), dp(16), dp(normal && tab == RECENTS ? 82 : 4));
        if (!managing) adapter.populate(tab, keypad, picking, keypad ? pad.number : query);
        if (top && adapter.getCount() > 0) list.setSelection(keypad ? adapter.getCount() - 1 : 0);
        if (normal && tab == RECENTS && resumed && (filter == 0 || filter == 1)) clearMissed();
    }

    // Telecom permits the current default dialer to acknowledge missed calls.
    @android.annotation.SuppressLint("MissingPermission")
    private void clearMissed() {
        if (isDefault()) {
            getSystemService(NotificationManager.class).cancel(MissedCalls.ID);
            try { telecom.cancelMissedCallsNotification(); } catch (SecurityException ignored) {}
        }
    }

    @Override public void onBackPressed() {
        if (overlay.getVisibility() == View.VISIBLE) hideFavorites();
        else if (picking) { go(RECENTS); showFavorites(); }
        else if (pad.open || !query.isEmpty() || search.hasFocus()) go(tab);
        else if (tab == MANAGE) go(RECENTS);
        else super.onBackPressed();
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (overlay.getVisibility() == View.VISIBLE) return super.onKeyDown(key, e);
        if (!search.hasFocus()) {
            char c = (char) e.getUnicodeChar();
            if ("0123456789*#+".indexOf(c) >= 0) {
                if (!pad.open) dial("");
                pad.append(String.valueOf(c));
                return true;
            }
            if (key == KeyEvent.KEYCODE_DEL && pad.open) { pad.erase(); return true; }
        }
        return super.onKeyDown(key, e);
    }
    boolean isDefault() {
        return telecom != null && getPackageName().equals(telecom.getDefaultDialerPackage());
    }

    boolean canReadCalls() { return isDefault() && granted(READ_CALL_LOG); }

    void askContacts() { requestPermissions(new String[]{READ_CONTACTS}, ACCESS); }

    void setup() {
        if (telecom == null) { toast("Calling is unavailable on this device"); return; }
        if (isDefault()) {
            ArrayList<String> needed = new ArrayList<>();
            for (String access : new String[]{CALL_PHONE, READ_PHONE_STATE, READ_CONTACTS, READ_CALL_LOG}) {
                if (!granted(access)) needed.add(access);
            }
            if (Build.VERSION.SDK_INT >= 33 && !granted(POST_NOTIFICATIONS)) needed.add(POST_NOTIFICATIONS);
            if (!needed.isEmpty()) requestPermissions(needed.toArray(new String[0]), ACCESS);
            else settings();
            return;
        }
        Intent request;
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager roles = getSystemService(RoleManager.class);
            if (!roles.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                toast("This device doesn’t support a default phone app");
                return;
            }
            request = roles.createRequestRoleIntent(RoleManager.ROLE_DIALER);
        } else {
            request = new Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, getPackageName());
        }
        try { startActivityForResult(request, ROLE); }
        catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            launch(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        }
    }

    Intent alertSettings() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled())
            return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        if (PhoneService.incomingChannelMuted(manager))
            return new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, PhoneService.INCOMING);
        if (Build.VERSION.SDK_INT >= 34 && !manager.canUseFullScreenIntent())
            return new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:" + getPackageName()));
        return null;
    }

    private void settings() {
        launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    @Override protected void onActivityResult(int request, int result, Intent values) {
        super.onActivityResult(request, result, values);
        if (request==ManageView.VERIFY) {
            if (result==RESULT_OK && values!=null && values.getData()!=null) manage.verify(values.getData());
            return;
        }
        if (request==ManageView.UPLOAD_SIGNATURE) {
            if (result==RESULT_OK && values!=null && values.getData()!=null) manage.importSignaturePng(values.getData());
            return;
        }
        if (request==AppUpdater.INSTALL_PERMISSION_REQUEST) {
            AppUpdater.resumePendingInstall(this);
            return;
        }
        if (result != RESULT_OK) return;
        if (request == ROLE && isDefault()) {
            if (!granted(CALL_PHONE) || !granted(READ_CALL_LOG) || !granted(READ_CONTACTS)
                    || !granted(READ_PHONE_STATE) || Build.VERSION.SDK_INT >= 33 && !granted(POST_NOTIFICATIONS))
                setup();
        } else if (request == VOICE && values != null) {
            ArrayList<String> matches = values.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                pad.open = false;
                search.setText(matches.get(0));
            }
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == CALL) {
            String number = pendingNumber;
            pendingNumber = null;
            awaitingCallPermission = false;
            if (number != null && !isFinishing() && !isDestroyed()) {
                if (names.length == 1 && CALL_PHONE.equals(names[0]) && grants.length == 1
                        && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
                        && granted(CALL_PHONE)) place(number);
                else toast("Allow phone access to make a call");
            }
        } else if (code == STAR && granted(WRITE_CONTACTS)) {
            star(pendingStar, pendingValue);
        } else if (code == SIM && granted(READ_PHONE_STATE)) {
            chooseSim();
        }
        for (int grant : grants) {
            if (grant != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                new AlertDialog.Builder(this).setTitle("Permission unavailable")
                        .setMessage("You can review permissions in Android app settings.")
                        .setNegativeButton("Close", null).setPositiveButton("Settings", (d, w) -> settings()).show();
                break;
            }
        }
        load();
    }

    private void menu() {
        PopupMenu menu = new PopupMenu(this, overflow);
        menu.getMenu().add(isDefault() ? "Phone permissions" : "Set as default phone app")
                .setOnMenuItemClickListener(i -> { setup(); return true; });
        menu.getMenu().add("Check for updates")
                .setOnMenuItemClickListener(i -> { checkForUpdates(); return true; });
        if (pad.open) {
            menu.getMenu().add("Add 2-second pause").setOnMenuItemClickListener(i -> { pad.append(","); return true; });
            menu.getMenu().add("Add wait").setOnMenuItemClickListener(i -> { pad.append(";"); return true; });
            if (!pad.number.isEmpty())
                menu.getMenu().add("Create new contact").setOnMenuItemClickListener(i -> { create(pad.number); return true; });
        }
        menu.getMenu().add("Blocked numbers").setOnMenuItemClickListener(i -> {
            if (isDefault()) launch(telecom.createManageBlockedNumbersIntent());
            else setup();
            return true;
        });
        if (Build.VERSION.SDK_INT >= 34 && isDefault()) {
            menu.getMenu().add("Full-screen incoming calls").setOnMenuItemClickListener(i ->
                    launch(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.parse("package:" + getPackageName()))));
        }
        menu.getMenu().add("Call settings").setOnMenuItemClickListener(i ->
                launch(new Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)));
        menu.getMenu().add("App settings").setOnMenuItemClickListener(i -> { settings(); return true; });
        menu.show();
    }

    void chooseSim() {
        if (telecom == null) { toast("No calling accounts"); return; }
        if (!granted(READ_PHONE_STATE)) {
            requestPermissions(new String[]{READ_PHONE_STATE}, SIM);
            return;
        }
        try {
            List<PhoneAccountHandle> accounts = telecom.getCallCapablePhoneAccounts();
            if (accounts.isEmpty() && chosen == null) { toast("No calling accounts available"); return; }
            String[] items = new String[accounts.size() + 1];
            items[0] = "System default";
            for (int i = 0; i < accounts.size(); i++) items[i + 1] = accountLabel(accounts.get(i));
            new AlertDialog.Builder(this).setTitle("Calling account").setItems(items, (dialog, index) -> {
                cancelPendingCall();
                chosen = index == 0 ? null : accounts.get(index - 1);
                pad.updateSim();
            }).show();
        } catch (SecurityException unavailable) { toast("Can’t access calling accounts"); }
    }

    private String accountLabel(PhoneAccountHandle handle) {
        PhoneAccount account = handle == null ? null : telecom.getPhoneAccount(handle);
        return account == null || account.getLabel() == null ? "SIM" : account.getLabel().toString();
    }

    String simLabel() {
        if (telecom != null && granted(READ_PHONE_STATE)) {
            try {
                if (chosen != null && !telecom.getCallCapablePhoneAccounts().contains(chosen))
                    return "Choose SIM";
                PhoneAccountHandle handle = chosen != null ? chosen : telecom.getDefaultOutgoingPhoneAccount("tel");
                if (handle != null) return accountLabel(handle);
            } catch (SecurityException ignored) {}
        }
        return "SIM";
    }

    void place(String number) {
        boolean voicemail = "voicemail".equals(number);
        if (!voicemail && !Numbers.callable(number)) { toast("Check the phone number"); return; }
        if (telecom == null) { toast("This device can’t place calls"); return; }
        if (awaitingCallPermission) {
            if (!number.equals(pendingNumber)) cancelPendingCall();
            return;
        }
        if (!granted(CALL_PHONE)) {
            awaitingCallPermission = true;
            pendingNumber = number;
            requestPermissions(new String[]{CALL_PHONE}, CALL);
            return;
        }
        // Suppress a second tap while Telecom opens its UI. Other destinations stay available.
        long now = SystemClock.elapsedRealtime();
        if (number.equals(lastNumber) && now - lastCallAt < 1000) return;
        Bundle extras = new Bundle();
        try {
            if (chosen != null) {
                if (granted(READ_PHONE_STATE) && telecom.getCallCapablePhoneAccounts().contains(chosen)) {
                    extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, chosen);
                } else if (voicemail || !android.telephony.PhoneNumberUtils.isEmergencyNumber(number)) {
                    // Never redirect an ordinary call, even on a second tap. Telecom routes emergencies.
                    new AlertDialog.Builder(this).setTitle("Selected SIM unavailable")
                            .setMessage("Choose another calling account, then tap Call again.")
                            .setNegativeButton("Cancel", null)
                            .setNeutralButton("System default", (d, w) -> {
                                cancelPendingCall();
                                chosen = null;
                                pad.updateSim();
                            })
                            .setPositiveButton("Choose SIM", (d, w) -> chooseSim()).show();
                    return;
                }
            }
            Uri uri = voicemail ? Uri.parse("voicemail:") : Uri.fromParts("tel", number, null);
            telecom.placeCall(uri, extras);
            lastNumber = number;
            lastCallAt = now;
        } catch (SecurityException denied) {
            toast("Allow phone access to make a call");
        } catch (RuntimeException unavailable) {
            toast("Can’t place this call. Check your SIM and phone permissions.");
        }
    }

    void create(String number) {
        launch(new Intent(this, CreateActivity.class).putExtra("number", number));
    }

    void star(long id, boolean value) {
        if (!granted(WRITE_CONTACTS)) {
            pendingStar = id;
            pendingValue = value;
            requestPermissions(new String[]{WRITE_CONTACTS}, STAR);
            return;
        }
        change(() -> {
            ContentValues values = new ContentValues();
            values.put(ContactsContract.Contacts.STARRED, value ? 1 : 0);
            Uri uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id);
            return getContentResolver().update(uri, values, null, null) > 0;
        }, value ? "Added to favorites" : "Removed from favorites");
        if (picking) { go(RECENTS); showFavorites(); }
    }

    private void change(BooleanSupplier operation, String message) {
        Directory.IO.execute(() -> {
            boolean success;
            try { success = operation.getAsBoolean(); }
            catch (RuntimeException error) { success = false; }
            String outcome = success ? message : "Couldn’t make that change";
            runOnUiThread(() -> { if (!isDestroyed()) { dataDirty = true; toast(outcome); load(); } });
        });
    }

    boolean flagged(String number) {
        return !number.isEmpty() && (flags.getBoolean(number, false)
                || flags.getBoolean(data.flagKey(number), false));
    }

    void block(String number) {
        if (!isDefault()) { setup(); return; }
        new AlertDialog.Builder(this).setTitle("Block " + data.format(number) + "?")
                .setMessage("Android will block calls and messages from this number.")
                .setNegativeButton("Cancel", null).setPositiveButton("Block", (dialog, which) ->
                    change(() -> {
                        ContentValues values = new ContentValues();
                        values.put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number);
                        return getContentResolver().insert(BlockedNumbers.CONTENT_URI, values) != null;
                    }, "Number blocked")).show();
    }

    void details(Entry entry, Recent call) {
        String number = entry.number;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        LinearLayout title = column();
        pad(title, 24, 18);
        title.addView(text(entry.name, 21, ink, true));
        if (entry.id != 0) title.addView(text(entry.label + " · " + data.format(number), 15, soft, false));
        if (call != null) {
            String when = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(call.time));
            String duration = String.format(Locale.getDefault(), "%d:%02d", call.duration / 60, call.duration % 60);
            title.addView(text(call.direction() + " · " + duration + "\n" + when, 14, soft, false));
        }
        builder.setCustomTitle(title);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!number.isEmpty()) {
            labels.add("Call"); actions.add(() -> place(number));
            labels.add("Message"); actions.add(() -> launch(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))));
            if (entry.id != 0) {
                labels.add(entry.starred ? "Remove from favorites" : "Add to favorites");
                actions.add(() -> star(entry.id, !entry.starred));
                if (entry.starred && call == null && data.contacts.stream().filter(e -> e.id == entry.id).count() > 1) {
                    labels.add("Use this number for favorites");
                    actions.add(() -> { favorites.remember(entry); toast("Favorite number updated"); });
                }
                labels.add("Edit contact"); actions.add(() -> launch(new Intent(Intent.ACTION_EDIT, entry.uri())));
            } else {
                labels.add("Create new contact"); actions.add(() -> create(number));
                labels.add("Add to a contact"); actions.add(() -> launch(new Intent(Intent.ACTION_INSERT_OR_EDIT)
                        .setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                        .putExtra(ContactsContract.Intents.Insert.PHONE, number)));
            }
            labels.add("Edit before calling"); actions.add(() -> dial(number));
            labels.add("Copy number"); actions.add(() -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Phone", number));
                if (Build.VERSION.SDK_INT < 33) toast("Number copied");
            });
            if (call != null) {
                boolean marked = flagged(number);
                labels.add(marked ? "Unmark spam" : "Mark as spam on this device");
                actions.add(() -> {
                    String key = data.flagKey(number);
                    if (marked) flags.edit().remove(number).remove(key).apply();
                    else flags.edit().putBoolean(key, true).apply();
                    refresh(false);
                });
                if (call.type != Calls.BLOCKED_TYPE) {
                    labels.add("Block number"); actions.add(() -> block(number));
                } else {
                    labels.add("Manage blocked numbers"); actions.add(() -> launch(telecom.createManageBlockedNumbersIntent()));
                }
            }
        }
        if (call != null && granted(WRITE_CALL_LOG)) {
            labels.add("Delete from call history");
            actions.add(() -> new AlertDialog.Builder(this).setTitle("Delete this call?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, w) ->
                            change(() -> getContentResolver().delete(Calls.CONTENT_URI, Calls._ID + "=?",
                                    new String[]{String.valueOf(call.id)}) > 0, "Call deleted")).show());
        }
        builder.setItems(labels.toArray(new String[0]), (dialog, index) -> actions.get(index).run())
                .setNegativeButton("Close", null).show();
    }
}
