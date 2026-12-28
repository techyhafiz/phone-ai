package hafiz.secretary.phone;

import android.Manifest;
import android.os.Build;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;

// Use the account that actually carries this call, never the default data SIM.
final class CallLine {
    final PhoneAccountHandle account;
    final int slot;
    final String label;

    CallLine(PhoneAccountHandle account, int slot, String label) {
        this.account = account;
        this.slot = slot;
        this.label = label;
    }

    static CallLine resolve(Page page, PhoneAccountHandle handle) {
        String label = "Phone call";
        int slot = -1;
        if (handle != null && page.granted(Manifest.permission.READ_PHONE_STATE)) {
            try {
                PhoneAccount account = page.getSystemService(TelecomManager.class).getPhoneAccount(handle);
                if (account != null && !TextUtils.isEmpty(account.getLabel()))
                    label = account.getLabel().toString();
                TelephonyManager tm = page.getSystemService(TelephonyManager.class);
                TelephonyManager line = tm == null ? null : tm.createForPhoneAccountHandle(handle);
                if (line != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        int index = SubscriptionManager.getSlotIndex(line.getSubscriptionId());
                        if (index >= 0 && index < Integer.MAX_VALUE) slot = index + 1;
                    }
                    String carrier = line.getSimOperatorName();
                    if (!TextUtils.isEmpty(carrier)) label = carrier;
                }
            } catch (RuntimeException unavailable) {
                // A SIM can be removed or access revoked while a call is in progress.
            }
        }
        if (slot > 0) {
            String prefix = "SIM " + slot;
            label = label.equalsIgnoreCase(prefix) || label.equals("Phone call")
                    ? prefix : prefix + " · " + label;
        }
        return new CallLine(handle, slot, label);
    }
}
