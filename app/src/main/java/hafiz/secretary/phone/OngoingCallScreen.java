package hafiz.secretary.phone;

import static android.telecom.Call.Details.*;
import static android.telecom.CallAudioState.*;
import static hafiz.secretary.phone.Page.*;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.telecom.Call;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

/** Layout for one foreground call. In a conference the same two lower slots become Merge and Swap. */
final class OngoingCallScreen {
    private final CallActivity a;
    private final PhoneService service;
    private final Call call;
    private final int route;
    private final boolean night, landscape;
    private final int ink, secondary, surface, control, accent, green;
    private final float scale;
    private final CallLine line;

    OngoingCallScreen(CallActivity activity, PhoneService service, Call call, int route, CallLine line) {
        a = activity;
        this.service = service;
        this.call = call;
        this.route = route;
        this.line = line;
        Configuration config = a.getResources().getConfiguration();
        night = (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        landscape = config.screenWidthDp > config.screenHeightDp && config.screenWidthDp >= 540;
        // The portrait reference is 390dp wide. Shrink vertical gaps first on short screens.
        int width = landscape ? config.screenWidthDp / 2 : config.screenWidthDp;
        int height = config.screenHeightDp;
        scale = Math.max(.64f, Math.min(1.1f, Math.min(width / 390f, height / (landscape ? 465f : 850f))));
        ink = night ? 0xffe2e8ff : 0xff0a122d;
        secondary = night ? 0xffbbc6df : 0xff4c576f;
        surface = night ? 0xff171e2b : 0xfff7f9ff;
        control = night ? 0xff2e3b54 : 0xffdfe7ff;
        accent = night ? 0xffaec6ff : 0xff115fce;
        green = night ? 0xff7cda96 : 0xff107423;
    }

    private int unit(int dp) { return Math.round(dp * scale); }

    void show(ScrollView scroll, LinearLayout body, String name, String number, View avatar) {
        int top = night ? 0xff111b30 : 0xffe5edff;
        int middle = night ? 0xff141b28 : 0xffeef2ff;
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, middle, surface}));
        if (Build.VERSION.SDK_INT < 35) {
            a.getWindow().setStatusBarColor(top);
            if (Build.VERSION.SDK_INT >= 27) a.getWindow().setNavigationBarColor(surface);
        }
        body.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);
        a.pad(body, 0, 0);
        LinearLayout identity = a.column();
        identity.setGravity(Gravity.CENTER_HORIZONTAL);
        identity.addView(toolbar(), a.size(FILL, Math.max(48, unit(52))));
        identity.addView(new View(a), new LinearLayout.LayoutParams(FILL, 0, 1));
        int halo = unit(217);
        CallPortrait portrait = new CallPortrait(a);
        int diameter = a.dp(portraitSize());
        portrait.addView(avatar, new FrameLayout.LayoutParams(diameter, diameter, Gravity.CENTER));
        identity.addView(portrait, a.size(halo, halo));
        identity.addView(new View(a), a.size(1, unit(6)));
        identity.addView(label(name, 39, 22, ink), a.size(FILL, unit(50)));
        if (!number.isEmpty()) identity.addView(label(number, 20, 13, secondary), a.size(FILL, unit(30)));
        identity.addView(status(), a.size(FILL, Math.max(34, unit(46))));
        Call held = service.held(call);
        if (held != null)
            identity.addView(label("On hold · " + PhoneService.name(held), 16, 12, secondary), a.size(FILL, 27));
        identity.addView(new View(a), new LinearLayout.LayoutParams(FILL, 0, landscape ? 1 : 3));
        if (landscape) {
            body.addView(identity, a.grow(0, WRAP));
            body.addView(controls(held), a.grow(0, WRAP));
        } else {
            identity.setPadding(0, a.dp(unit(9)), 0, 0);
            body.addView(identity, a.grow(FILL, WRAP));
            body.addView(controls(held), a.size(FILL, WRAP));
        }
    }

    int portraitSize() { return unit(180); }

    private TextView label(String text, int target, int minimum, int color) {
        int max = Math.max(minimum + 1, unit(target));
        TextView v = a.center(text, max, color, false);
        a.pad(v, 12, 0);
        v.setAutoSizeTextTypeUniformWithConfiguration(minimum, max, 1, TypedValue.COMPLEX_UNIT_SP);
        return v;
    }

    private LinearLayout toolbar() {
        LinearLayout bar = a.row();
        a.pad(bar, 7, 0);
        ImageView down = a.icon(R.drawable.ic_live_keyboard_arrow_down, ink, "Minimize call",
                a::minimizeToApp);
        down.setScaleType(ImageView.ScaleType.FIT_CENTER);
        a.pad(down, 8, 8);
        bar.addView(down, a.size(48, 48));
        LinearLayout info = a.row();
        info.setGravity(Gravity.CENTER);
        if (line.slot > 0) {
            TextView badge = a.center(Integer.toString(line.slot), 13, night ? 0xff132654 : WHITE, true);
            badge.setBackgroundResource(R.drawable.ic_live_sim);
            badge.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            info.addView(badge, a.size(16, 20));
            info.addView(new View(a), a.size(9, 1));
        }
        info.addView(a.center(line.label, Math.max(15, unit(17)), ink, true), a.size(WRAP, WRAP));
        bar.addView(info, a.grow(0, FILL));
        ImageView more = a.image(R.drawable.ic_more_vert, ink);
        more.setContentDescription("More options");
        more.setBackgroundResource(android.R.drawable.list_selector_background);
        more.setOnClickListener(this::showMenu);
        bar.addView(more, a.size(48, 48));
        return bar;
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(a, anchor);
        menu.getMenu().add("Call details").setOnMenuItemClickListener(item -> {
            String number = PhoneService.number(call);
            new android.app.AlertDialog.Builder(a).setTitle(PhoneService.name(call))
                    .setMessage((number.isEmpty() ? "" : number + "\n") + line.label + "\n" + PhoneService.status(call))
                    .setPositiveButton("OK", null).show();
            return true;
        });
        menu.getMenu().add("Call audio").setOnMenuItemClickListener(item -> {
            if (PhoneService.current() == call) a.audioMenu(service, route, true);
            return true;
        });
        if (canMerge() && service.canAddCall())
            menu.getMenu().add("Add call").setOnMenuItemClickListener(item -> { addCall(); return true; });
        menu.show();
    }

    private View status() {
        long start = call.getDetails().getConnectTimeMillis();
        if (call.getState() != Call.STATE_ACTIVE || start <= 0)
            return label(PhoneService.status(call), 21, 15, accent);
        LinearLayout row = a.row();
        row.setGravity(Gravity.CENTER);
        row.addView(glyph(R.drawable.ic_live_call, green), a.size(unit(26), unit(26)));
        Chronometer timer = new Chronometer(a);
        timer.setBase(SystemClock.elapsedRealtime() - Math.max(0L, System.currentTimeMillis() - start));
        timer.setTextSize(Math.max(16, unit(22)));
        timer.setTextColor(green);
        timer.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        timer.setGravity(Gravity.CENTER);
        timer.start();
        row.addView(timer, a.margin(WRAP, FILL, unit(11), 0));
        if (call.getDetails().hasProperty(PROPERTY_HIGH_DEF_AUDIO)) {
            TextView hd = a.center("HD", Math.max(10, unit(12)), green, true);
            GradientDrawable stroke = a.shape(0, 2);
            stroke.setStroke(a.dp(1), green);
            hd.setBackground(stroke);
            row.addView(hd, a.size(Math.max(22, unit(26)), Math.max(16, unit(19))));
        }
        return row;
    }

    private boolean canMerge() {
        return !call.getConferenceableCalls().isEmpty() || call.getDetails().can(CAPABILITY_MERGE_CONFERENCE);
    }

    private void merge() {
        if (!call.getConferenceableCalls().isEmpty()) call.conference(call.getConferenceableCalls().get(0));
        else if (call.getDetails().can(CAPABILITY_MERGE_CONFERENCE)) call.mergeConference();
    }

    private void addCall() {
        if (service.canAddCall()) a.launch(new Intent(a, MainActivity.class).setAction(Intent.ACTION_DIAL)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private LinearLayout controls(Call held) {
        LinearLayout sheet = a.column();
        sheet.setGravity(Gravity.CENTER_HORIZONTAL);
        int radius = a.dp(unit(32));
        GradientDrawable bg = a.shape(surface, 0);
        bg.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(0, a.dp(unit(35)), 0, a.dp(Math.max(6, unit(8))));
        LinearLayout first = a.row();
        a.pad(first, unit(10), 0);
        boolean muted = service.audio != null && service.audio.isMuted();
        circle(first, muted ? "Unmute" : "Mute", muted ? R.drawable.ic_live_mic : R.drawable.ic_mic_off,
                muted, () -> service.setMuted(!muted));
        circle(first, "Keypad", R.drawable.ic_live_keypad, false, a::openKeypad);
        boolean bluetooth = route == ROUTE_BLUETOOTH;
        circle(first, bluetooth ? "Bluetooth" : "Speaker", bluetooth ? R.drawable.ic_bluetooth : R.drawable.ic_volume_up,
                bluetooth || route == ROUTE_SPEAKER, () -> a.audioMenu(service, route, false));
        sheet.addView(first, a.size(FILL, WRAP));
        sheet.addView(new View(a), a.size(1, unit(37)));
        LinearLayout second = a.row();
        a.pad(second, unit(16), 0);
        if (canMerge()) pill(second, "Merge", R.drawable.ic_call_merge, false, true, this::merge);
        else pill(second, "Add call", R.drawable.ic_live_add_call, false, service.canAddCall(), this::addCall);
        second.addView(new View(a), a.size(unit(8), 1));
        if (held != null) {
            pill(second, "Swap", R.drawable.ic_swap_calls, false, true, held::unhold);
        } else {
            boolean paused = call.getState() == Call.STATE_HOLDING;
            pill(second, paused ? "Resume" : "Hold", paused ? R.drawable.ic_play_arrow : R.drawable.ic_pause,
                    paused, call.getDetails().can(CAPABILITY_HOLD), paused ? call::unhold : call::hold);
        }
        sheet.addView(second, a.size(FILL, WRAP));
        sheet.addView(new View(a), a.size(1, unit(55)));
        ImageView end = glyph(R.drawable.ic_live_call_end, WHITE);
        end.setContentDescription("End call");
        a.tap(end, 0xffdc252b, 60, call::disconnect);
        int height = Math.max(50, unit(61));
        a.pad(end, 0, (height - unit(45)) / 2);
        sheet.addView(end, a.size(unit(178), height));
        return sheet;
    }

    private ImageView glyph(int icon, int color) {
        ImageView view = a.image(icon, color);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return view;
    }

    private void circle(LinearLayout group, String title, int icon, boolean selected, Runnable action) {
        LinearLayout item = a.column();
        item.setGravity(Gravity.CENTER);
        int d = Math.max(48, unit(76));
        ImageView image = glyph(icon, selected ? (night ? 0xff092150 : WHITE) : ink);
        image.setBackground(a.shape(selected ? accent : control, d));
        int inset = (d - unit(35)) / 2;
        a.pad(image, inset, inset);
        item.addView(image, a.size(d, d));
        TextView text = label(title, 16, 12, ink);
        a.pad(text, 1, 0);
        item.addView(text, a.size(FILL, Math.max(24, unit(27))));
        a.tap(item, 0, 44, action);
        item.setSelected(selected);
        group.addView(item, a.grow(0, WRAP));
    }

    private void pill(LinearLayout group, String title, int icon, boolean selected, boolean enabled, Runnable action) {
        int fg = selected ? (night ? 0xff092150 : WHITE) : ink;
        LinearLayout item = a.row();
        item.setGravity(Gravity.CENTER);
        a.pad(item, unit(8), 0);
        item.addView(glyph(icon, fg), a.size(unit(38), unit(38)));
        item.addView(new View(a), a.size(unit(12), 1));
        item.addView(a.center(title, Math.max(15, unit(18)), fg, false), a.size(WRAP, WRAP));
        a.tap(item, selected ? accent : control, 60, action);
        item.setSelected(selected);
        item.setEnabled(enabled);
        if (!enabled) item.setAlpha(.45f);
        group.addView(item, a.grow(0, Math.max(48, unit(70))));
    }
}
