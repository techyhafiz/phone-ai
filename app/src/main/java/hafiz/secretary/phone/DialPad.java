package hafiz.secretary.phone;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// Constructed only by MainActivity, never inflated from XML.
@android.annotation.SuppressLint("ViewConstructor")
final class DialPad extends ScrollView {
    private final MainActivity a;
    private final TextView display, sim;
    private final ImageView erase;
    boolean open, invalid;
    String number = "";

    DialPad(MainActivity activity) {
        super(activity);
        a = activity;
        int height = getResources().getConfiguration().screenHeightDp;
        boolean compact = height < 690;
        LinearLayout body = a.column();
        a.pad(body, 16, 0);
        addView(body);
        LinearLayout input = a.row();
        input.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        input.addView(new View(a), a.size(48, 1));
        display = a.center("", 32, a.ink, false);
        display.setTextDirection(TEXT_DIRECTION_LTR);
        display.setAutoSizeTextTypeUniformWithConfiguration(14, 32, 1, TypedValue.COMPLEX_UNIT_SP);
        display.setEllipsize(android.text.TextUtils.TruncateAt.START);
        display.setOnLongClickListener(v -> {
            ClipData clip = a.getSystemService(ClipboardManager.class).getPrimaryClip();
            CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
            String value = Numbers.clean(text == null ? null : text.toString());
            if (Numbers.callable(value)) set(value);
            else reject();
            return true;
        });
        input.addView(display, a.grow(0, Page.FILL));
        erase = a.icon(R.drawable.ic_backspace, a.soft, "Delete digit", this::erase);
        erase.setOnLongClickListener(v -> { set(""); return true; });
        input.addView(erase, a.size(48, 48));
        body.addView(input, a.size(Page.FILL, compact ? 52 : 66));
        body.addView(a.divider(), a.size(Page.FILL, 1));
        int keyHeight = height < 600 ? 48 : compact ? 52 : 64;
        body.addView(a.keyGrid(keyHeight, this::append, () -> append("+"), () -> a.place("voicemail")),
                a.margin(Page.FILL, Page.WRAP, 0, compact ? 4 : 12));
        LinearLayout actions = a.row();
        actions.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        LinearLayout account = a.row();
        account.setGravity(Gravity.CENTER);
        LinearLayout pill = a.row();
        a.pad(pill, 10, 0);
        pill.setBackground(a.shape(a.selection, 22));
        pill.addView(a.image(R.drawable.ic_sim_card, a.selectedText), a.size(17, 17));
        sim = a.center("SIM", 12, a.selectedText, true);
        sim.setPadding(a.dp(4), 0, 0, 0);
        pill.addView(sim, a.size(Page.WRAP, Page.WRAP));
        account.addView(pill, a.size(Page.WRAP, 34));
        a.tap(account, Color.TRANSPARENT, 30, a::chooseSim);
        actions.addView(account, a.grow(0, 50));
        actions.addView(a.button(R.drawable.ic_call, "Call", Page.GREEN, Page.WHITE, this::call),
                a.margin(112, compact ? 50 : 56, 8, 0));
        actions.addView(a.icon(R.drawable.ic_dialpad, a.soft, "Hide keypad", () -> a.go(a.tab())),
                a.grow(0, 50));
        body.addView(actions, a.size(Page.FILL, compact ? 58 : 76));
        setVerticalScrollBarEnabled(false);
    }

    void updateSim() { sim.setText(a.simLabel()); }

    void reject() {
        set("");
        invalid = true;
        display.setTextColor(a.danger);
        display.setText(R.string.check_number);
        display.setContentDescription("Invalid number. Enter or paste a number");
        a.toast("Check the phone number");
    }

    void set(String value) {
        a.cancelPendingCall();
        invalid = false;
        display.setTextColor(a.ink);
        number = value;
        display.setText(a.data.format(value));
        display.setContentDescription(value.isEmpty() ? "Long press to paste a number" : value);
        erase.setVisibility(value.isEmpty() ? INVISIBLE : VISIBLE);
        if (open) a.refresh(true);
    }

    void append(String key) {
        if (number.length() < 128 && (number + key).equals(Numbers.clean(number + key))) set(number + key);
    }

    void erase() {
        if (!number.isEmpty()) set(number.substring(0, number.length() - 1));
    }

    private void call() {
        if (!number.isEmpty()) { a.place(number); return; }
        if (invalid || !a.canReadCalls()) { a.toast("Enter a phone number"); return; }
        for (Directory.Recent r : a.data.recents) {
            if (r.type == android.provider.CallLog.Calls.OUTGOING_TYPE && !r.entry.number.isEmpty()) {
                set(r.entry.number);
                return;
            }
        }
        a.toast("Enter a phone number");
    }
}
