package hafiz.secretary.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;
import androidx.core.content.IntentCompat;

/** Receives commit results from silent PackageInstaller self-update sessions. */
public final class UpdateInstallReceiver extends BroadcastReceiver {
    static final String COMPLETE="hafiz.secretary.phone.UPDATE_COMPLETE";
    static final String EXPECTED_SESSION="expected_session";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent==null || !COMPLETE.equals(intent.getAction())) return;
        int id=intent.getIntExtra(EXPECTED_SESSION,-1);
        if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,id)!=id || !AppUpdater.ownsInstall(context,id)) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Log.i("SecretaryFlow","update_install_status status="+status);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION -> AppUpdater.confirmationRequired(context,id,
                    IntentCompat.getParcelableExtra(intent,Intent.EXTRA_INTENT,Intent.class));
            case PackageInstaller.STATUS_SUCCESS -> AppUpdater.finishInstall(context,id,true);
            default -> AppUpdater.finishInstall(context,id,false);
        }
    }
}
