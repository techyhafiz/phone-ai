package hafiz.secretary.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telecom.Call;
import android.telecom.VideoProfile;

public final class CallAction extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        PhoneService service = PhoneService.get();
        if (service == null || intent.getData() == null) return;
        Call call = service.find(intent.getData().getSchemeSpecificPart());
        if (call == null) return;
        boolean ringing = PhoneService.ringing(call);
        if (ringing && "answer".equals(intent.getAction())) {
            call.answer(VideoProfile.STATE_AUDIO_ONLY);
            service.onBringToForeground(false);
        } else if (ringing && "decline".equals(intent.getAction())) call.reject(false, null);
        else if (!ringing && "end".equals(intent.getAction())) call.disconnect();
    }
}
