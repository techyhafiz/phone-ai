package hafiz.secretary.phone;

import android.Manifest;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract.RawContacts;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class GoogleAccounts {
    private GoogleAccounts() {}

    // Android can expose a contacts account through the provider while hiding it
    // from AccountManager until the system account picker has been used.
    static String defaultAccount(Context context, String last) {
        if (last != null && available(context, last)) return last;

        Map<String, Set<Long>> people = new HashMap<>();
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            try (Cursor rows = context.getContentResolver().query(RawContacts.CONTENT_URI,
                    new String[]{RawContacts.ACCOUNT_NAME, RawContacts.CONTACT_ID},
                    RawContacts.ACCOUNT_TYPE + "=? AND " + RawContacts.DELETED + "=0",
                    new String[]{Directory.GOOGLE}, null)) {
                while (rows != null && rows.moveToNext()) {
                    String name = rows.getString(0);
                    if (name != null && !name.trim().isEmpty() && !rows.isNull(1))
                        people.computeIfAbsent(name, k -> new HashSet<>()).add(rows.getLong(1));
                }
            } catch (RuntimeException unavailable) { people.clear(); }
        }
        try {
            for (Account account : AccountManager.get(context).getAccountsByType(Directory.GOOGLE))
                people.computeIfAbsent(account.name, k -> new HashSet<>());
        } catch (SecurityException ignored) { /* The system picker remains available. */ }
        int max = -1;
        String best = null;
        for (var entry : people.entrySet()) {
            int count = entry.getValue().size();
            if (count > max) {
                max = count;
                best = entry.getKey();
            } else if (count == max) {
                best = null;
            }
        }
        return best;
    }

    static boolean available(Context context, String target) {
        try {
            for (Account account : AccountManager.get(context).getAccountsByType(Directory.GOOGLE))
                if (account.name.equals(target)) return true;
        } catch (SecurityException ignored) { /* Check the contacts provider below. */ }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return false;
        try (Cursor rows = context.getContentResolver().query(RawContacts.CONTENT_URI,
                new String[]{RawContacts._ID}, RawContacts.ACCOUNT_TYPE + "=? AND "
                + RawContacts.ACCOUNT_NAME + "=? AND " + RawContacts.DELETED + "=0",
                new String[]{Directory.GOOGLE, target}, null)) {
            return rows != null && rows.moveToFirst();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
