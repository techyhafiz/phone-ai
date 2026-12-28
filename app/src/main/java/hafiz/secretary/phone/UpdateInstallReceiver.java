package hafiz.secretary.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;
import androidx.core.content.IntentCompat;

/** Receives commit results from silent PackageInstaller self-update sessions. */
public final class UpdateInstallReceiver extends BroadcastReceiver {
    static final String EXTRA_BACKGROUND = "background";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        boolean background = intent.getBooleanExtra(EXTRA_BACKGROUND, false);
        Log.i("SecretaryFlow", "update_install_status status=" + status + " bg=" + background);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (background) {
                    // Never launch activities from background (BAL rules); keep verified APK cached for resume.
                    AppUpdater.onInstallFinished(false);
                    return;
                }
                Intent confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent.class);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                    } catch (RuntimeException e) {
                        Log.i("SecretaryFlow", "update_confirm_launch_failed err=" + e.getClass().getSimpleName());
                    }
                }
                AppUpdater.onInstallFinished(false);
            }
            case PackageInstaller.STATUS_SUCCESS -> {
                Log.i("SecretaryFlow", "update_install_success");
                AppUpdater.onInstallFinished(true);
            }
            default -> {
                Log.i("SecretaryFlow", "update_install_fail status=" + status);
                AppUpdater.onInstallFinished(false);
            }
        }
    }
}
