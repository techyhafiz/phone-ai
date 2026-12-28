package hafiz.secretary.phone;

import static hafiz.secretary.phone.Page.*;

import android.os.SystemClock;
import android.telecom.Call;
import android.view.Gravity;
import android.view.View;
import android.widget.Chronometer;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Pinned top bar shown inside the dialer while any cellular or Secretary call is active. */
final class OngoingCallBar extends LinearLayout {
    private final Page host;
    private final LinearLayout infoArea;
    private final TextView title, state;
    private final Chronometer timer;

    OngoingCallBar(Page host) {
        super(host);
        this.host = host;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(host.shape(GREEN, 18));
        host.pad(this, 12, 8);
        setVisibility(GONE);

        infoArea = host.row();
        infoArea.setContentDescription("Return to call");
        infoArea.setFocusable(true);
        infoArea.setOnClickListener(v -> returnToCall());
        ImageView icon = host.image(R.drawable.ic_live_call, WHITE);
        infoArea.addView(icon, host.size(22, 22));
        infoArea.addView(new View(host), host.size(10, 1));
        LinearLayout labels = host.column();
        title = host.single("", 15, WHITE, true);
        labels.addView(title, host.size(FILL, WRAP));
        LinearLayout sub = host.row();
        state = host.single("", 13, 0xffd9f5e4, false);
        sub.addView(state, host.size(WRAP, WRAP));
        timer = new Chronometer(host);
        timer.setTextColor(0xffd9f5e4);
        timer.setTextSize(13);
        timer.setFontFeatureSettings("tnum");
        timer.setVisibility(GONE);
        sub.addView(timer, host.size(WRAP, WRAP));
        labels.addView(sub, host.size(FILL, WRAP));
        infoArea.addView(labels, host.grow(0, WRAP));
        addView(infoArea, host.grow(0, WRAP));

        LinearLayout cut = host.button(R.drawable.ic_live_call_end, "Cut", 0xffdc252b, WHITE, this::cutCall);
        cut.setContentDescription("End call");
        host.pad(cut, 12, 0);
        addView(cut, host.margin(WRAP, 42, 4, 0));
    }

    private void returnToCall() {
        if (PhoneService.current() != null) host.launch(PhoneService.screen(host));
        else if (SecretaryCallService.ongoing()) host.launch(SecretaryCallService.screen(host));
    }

    private void cutCall() {
        Call call = PhoneService.current();
        if (call != null) {
            if (PhoneService.ringing(call)) call.reject(false, null);
            else call.disconnect();
            refresh();
            return;
        }
        if (SecretaryCallService.ongoing()) {
            SecretaryCallService.hangup();
            refresh();
        }
    }

    void refresh() {
        Call call = PhoneService.current();
        if (call != null) {
            setVisibility(VISIBLE);
            title.setText(PhoneService.name(call));
            long connected = call.getDetails().getConnectTimeMillis();
            if (call.getState() == Call.STATE_ACTIVE && connected > 0) {
                state.setText("Ongoing · ");
                timer.setBase(SystemClock.elapsedRealtime() - Math.max(0L, System.currentTimeMillis() - connected));
                timer.setVisibility(VISIBLE);
                timer.start();
            } else {
                timer.stop();
                timer.setVisibility(GONE);
                state.setText(PhoneService.status(call));
            }
            return;
        }
        if (SecretaryCallService.ongoing()) {
            setVisibility(VISIBLE);
            title.setText(SecretaryStore.ASSISTANT.name);
            long elapsedAt = SecretaryCallService.startedElapsed();
            if (SecretaryCallService.paused()) {
                timer.stop();
                timer.setVisibility(GONE);
                state.setText("Paused · Tap to return");
            } else if (elapsedAt > 0) {
                state.setText("Ongoing · ");
                timer.setBase(elapsedAt);
                timer.setVisibility(VISIBLE);
                timer.start();
            } else {
                timer.stop();
                timer.setVisibility(GONE);
                state.setText("Connecting… · Tap to return");
            }
            return;
        }
        timer.stop();
        timer.setVisibility(GONE);
        setVisibility(GONE);
    }

    @Override protected void onDetachedFromWindow() {
        timer.stop();
        super.onDetachedFromWindow();
    }
}
