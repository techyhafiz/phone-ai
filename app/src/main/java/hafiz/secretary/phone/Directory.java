package hafiz.secretary.phone;

import android.Manifest;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Profile;
import android.provider.ContactsContract.RawContacts;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Directory {
    // Keep IO single-threaded for serialized contact writes and test barriers.
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    // Dedicated read pool so contacts & call-log queries never wait behind writes or migrations.
    static final ExecutorService READ_IO = Executors.newFixedThreadPool(2);
    static volatile Directory cached;
    static final String GOOGLE = "com.google";

    static final class Entry {
        final long id;
        final String name, number, label, folded, t9;
        final boolean starred, preferred;
        final Uri photo;
        Entry(long id, String name, String number, String label, boolean starred) {
            this(id, name, number, label, starred, false);
        }
        Entry(long id, String name, String number, String label, boolean starred, boolean preferred) {
            this(id, name, number, label, starred, preferred, null);
        }
        Entry(long id, String name, String number, String label, boolean starred, boolean preferred, Uri photo) {
            this.photo = photo;
            this.preferred = preferred;
            this.id = id;
            this.name = name == null || name.isEmpty() ? number : name;
            this.number = number;
            this.label = label;
            this.starred = starred;
            folded = Numbers.fold(this.name);
            t9 = Numbers.t9FromFolded(folded);
        }
        Uri uri() { return ContentUris.withAppendedId(Contacts.CONTENT_URI, id); }
    }

    static final class Recent {
        final Entry entry;
        final long time, duration, id;
        final int type;
        Recent(Entry entry, long time, long duration, int type, long id) {
            this.entry = entry;
            this.time = time;
            this.duration = duration;
            this.type = type;
            this.id = id;
        }

        String direction() {
            return switch (type) {
                case Calls.OUTGOING_TYPE -> "Outgoing";
                case Calls.MISSED_TYPE -> "Missed";
                case Calls.BLOCKED_TYPE -> "Blocked";
                case Calls.REJECTED_TYPE -> "Declined";
                case Calls.VOICEMAIL_TYPE -> "Voicemail";
                case Calls.ANSWERED_EXTERNALLY_TYPE -> "Answered elsewhere";
                default -> "Incoming";
            };
        }
    }

    final List<Entry> contacts = new ArrayList<>();
    final List<Recent> recents = new ArrayList<>();
    final Map<Long, Integer> frequency = new HashMap<>();
    final Map<Long, String> lastDialed = new HashMap<>();
    private final Map<String, String> keys = new ConcurrentHashMap<>();
    private final Map<String, String> formattedCache = new ConcurrentHashMap<>();
    private final Map<String, Entry> byNumber = new HashMap<>();
    Entry me;
    boolean contactsFailed, callsFailed;
    boolean hasContacts, hasCalls;
    private final String region;

    Directory(Context app) {
        region = country(app);
    }

    static String country(Context context) {
        TelephonyManager tm = context.getSystemService(TelephonyManager.class);
        String iso = null;
        try { if (tm != null) iso = tm.getNetworkCountryIso(); }
        catch (UnsupportedOperationException | SecurityException unavailable) { /* Wi-Fi or unavailable telephony */ }
        if (iso == null || iso.isEmpty()) iso = Locale.getDefault().getCountry();
        return iso.toUpperCase(Locale.ROOT);
    }

    void load(Context app,boolean readLog) { load(app,readLog,new android.os.CancellationSignal()); }
    void load(Context app,boolean readLog,android.os.CancellationSignal cancellation) {
        if (app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            try { loadContacts(app,cancellation); }
            catch (RuntimeException unavailable) { contactsFailed = true; }
            if (cancellation.isCanceled()) return;
            try { loadProfile(app.getContentResolver(),cancellation); }
            catch (RuntimeException unavailable) { /* Profiles are optional on Android devices. */ }
            hasContacts = true;
        }
        if (readLog && !cancellation.isCanceled()) {
            try { loadCalls(app.getContentResolver(),500,cancellation); }
            catch (RuntimeException unavailable) { callsFailed = true; }
            hasCalls = true;
        }
    }

    // Fast Phase-1 call log load using CallLog.Calls cached display columns so Recents paints immediately
    // without blocking on thousands of contact rows.
    // Source: android.provider.CallLog.Calls (API 35 SDK)
    void loadCallsOnly(Context app,int limit,android.os.CancellationSignal cancellation) {
        try { loadCalls(app.getContentResolver(),limit,cancellation); }
        catch (RuntimeException unavailable) { callsFailed = true; }
        hasCalls = true;
    }

    private void loadProfile(ContentResolver resolver,android.os.CancellationSignal cancellation) {
        Uri data = Uri.withAppendedPath(Profile.CONTENT_URI, Contacts.Data.CONTENT_DIRECTORY);
        try (Cursor c = resolver.query(data, new String[]{Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI},
                 Data.MIMETYPE + "=?", new String[]{Phone.CONTENT_ITEM_TYPE},null,cancellation)) {
            if (c != null && c.moveToFirst() && c.getString(2) != null)
                me = new Entry(c.getLong(0), c.getString(1), c.getString(2), "My number", false, false, photo(c.getString(3)));
        }
    }

    private static Uri photo(String uri) {
        return uri == null || uri.isEmpty() ? null : Uri.parse(uri);
    }

    private static boolean isSimplePhone(String number) {
        int len = number.length();
        if (len == 0) return false;
        int start = number.charAt(0) == '+' ? 1 : 0;
        if (start == len) return false;
        for (int i = start; i < len; i++) {
            char ch = number.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    // Lightweight key used during bulk contact ingestion to avoid 5,000+ libphonenumber parses on launch.
    private String fastContactKey(String number, String normalized) {
        if (normalized != null && !normalized.isEmpty()) {
            if (normalized.charAt(0) == '+' && isSimplePhone(number)) keys.put(number, normalized);
            return normalized;
        }
        String known = keys.get(number);
        if (known != null) return known;
        if (number.length() >= 10 && isSimplePhone(number)) {
            String tail = number.substring(number.length() - 10);
            if ("IN".equals(region) && !number.startsWith("+")) {
                String e164 = "+91" + tail;
                keys.put(number, e164);
                return e164;
            }
        }
        return number;
    }

    private void loadContacts(Context app,android.os.CancellationSignal cancellation) {
        Set<String> seen = new HashSet<>(1024);
        SparseArray<String> typeCache = new SparseArray<>(16);
        android.content.res.Resources res = app.getResources();
        String[] columns = {Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER,
                Phone.TYPE, Phone.LABEL, Phone.STARRED, Phone.NORMALIZED_NUMBER, Phone.IS_SUPER_PRIMARY, Phone.PHOTO_THUMBNAIL_URI};
        String order = Phone.SORT_KEY_PRIMARY + " ASC, " + Phone.IS_SUPER_PRIMARY + " DESC";
        try (Cursor c=app.getContentResolver().query(Phone.CONTENT_URI,columns,null,null,order,cancellation)) {
            if (c == null) { contactsFailed = true; return; }
            while (!cancellation.isCanceled() && c.moveToNext()) {
                String number = Numbers.clean(c.getString(2));
                if (!Numbers.callable(number)) continue;
                int typeId = c.getInt(3);
                String customLabel = c.getString(4);
                String typeLabel;
                if (typeId == Phone.TYPE_CUSTOM && customLabel != null) {
                    typeLabel = customLabel;
                } else {
                    typeLabel = typeCache.get(typeId);
                    if (typeLabel == null) {
                        typeLabel = Phone.getTypeLabel(res, typeId, null).toString();
                        typeCache.put(typeId, typeLabel);
                    }
                }
                String normalized = c.getString(6);
                String key = fastContactKey(number, normalized);
                long id = c.getLong(0);
                if (!seen.add(id + ":" + key)) continue;
                Entry e = new Entry(id, c.getString(1), number, typeLabel, c.getInt(5) != 0,
                        c.getInt(7) != 0, photo(c.getString(8)));
                contacts.add(e);
                byNumber.putIfAbsent(number, e);
                byNumber.putIfAbsent(key, e);
                if (number.length() >= 10 && isSimplePhone(number))
                    byNumber.putIfAbsent(number.substring(number.length() - 10), e);
            }
        }
    }

    private void loadCalls(ContentResolver resolver,int limit,android.os.CancellationSignal cancellation) {
        Uri log = Calls.CONTENT_URI.buildUpon().appendQueryParameter(Calls.LIMIT_PARAM_KEY, String.valueOf(limit)).build();
        String[] cols = {Calls.NUMBER, Calls.DATE, Calls.DURATION, Calls.TYPE,
                Calls._ID, Calls.NUMBER_PRESENTATION, Calls.CACHED_NAME, Calls.CACHED_NUMBER_LABEL,
                Calls.CACHED_PHOTO_URI, Calls.CACHED_NORMALIZED_NUMBER};
        try (Cursor c=resolver.query(log,cols,null,null,Calls.DEFAULT_SORT_ORDER,cancellation)) {
            if (c == null) { callsFailed = true; return; }
            while (recents.size()<limit && !cancellation.isCanceled() && c.moveToNext()) {
                int presentation = c.getInt(5);
                String number = presentation == Calls.PRESENTATION_ALLOWED ? Numbers.clean(c.getString(0)) : "";
                if (!Numbers.callable(number)) number = "";
                String cachedNorm = c.getString(9);
                if (cachedNorm != null && cachedNorm.startsWith("+") && !number.isEmpty() && isSimplePhone(number))
                    keys.putIfAbsent(number, cachedNorm);
                Entry contact = byNumber.get(number);
                if (!number.isEmpty() && contact == null) {
                    if (cachedNorm != null && !cachedNorm.isEmpty()) contact = byNumber.get(cachedNorm);
                    if (contact == null && number.length() >= 10 && isSimplePhone(number))
                        contact = byNumber.get(number.substring(number.length() - 10));
                    if (contact == null && !byNumber.isEmpty()) contact = byNumber.get(flagKey(number));
                }
                int type = c.getInt(3);
                String unknown = presentation == Calls.PRESENTATION_RESTRICTED ? "Private number" : "Unknown caller";
                Entry entry;
                if (contact != null) {
                    entry = new Entry(contact.id, contact.name, number, contact.label, contact.starred, contact.preferred, contact.photo);
                } else {
                    String cachedName = c.getString(6);
                    String cachedLabel = c.getString(7);
                    Uri cachedPhoto = photo(c.getString(8));
                    String display = cachedName != null && !cachedName.trim().isEmpty() ? cachedName.trim()
                            : number.isEmpty() ? unknown : number;
                    entry = new Entry(0, display, number, cachedLabel == null ? "" : cachedLabel, false, false, cachedPhoto);
                }
                recents.add(new Recent(entry, c.getLong(1), c.getLong(2), type, c.getLong(4)));
                if (contact != null && type == Calls.OUTGOING_TYPE) {
                    frequency.merge(contact.id, 1, Integer::sum);
                    lastDialed.putIfAbsent(contact.id, contact.number);
                }
            }
        }
    }

    String flagKey(String number) {
        String known = keys.get(number);
        if (known != null) return known;
        if (!isSimplePhone(number)) return number;
        return keys.computeIfAbsent(number, n -> {
            String normalized = PhoneNumberUtils.formatNumberToE164(n, region);
            return normalized == null ? n : normalized;
        });
    }

    String format(String number) {
        if (number.isEmpty() || !isSimplePhone(number)) return number;
        return formattedCache.computeIfAbsent(number, n -> {
            String formatted = PhoneNumberUtils.formatNumber(n, region);
            return formatted == null ? n : formatted;
        });
    }

    // Keep all three writes in one transaction. Never substitute a local account for Google.
    static ArrayList<ContentProviderOperation> googleContact(String account, String name, String phone) {
        String number = Numbers.clean(phone);
        if (account == null || account.trim().isEmpty() || name.trim().isEmpty() || !Numbers.callable(number))
            throw new IllegalArgumentException("Missing contact details");
        ArrayList<ContentProviderOperation> operations = new ArrayList<>();
        operations.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, GOOGLE)
                .withValue(RawContacts.ACCOUNT_NAME, account).build());
        operations.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, name.trim()).build());
        operations.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                .withValue(Phone.NUMBER, number).build());
        return operations;
    }
}
