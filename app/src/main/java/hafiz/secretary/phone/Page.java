package hafiz.secretary.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

abstract class Page extends Activity {
    private static AvatarColors contactColors;

    AvatarColors contactColors() {
        if (contactColors == null)
            contactColors = new AvatarColors(getApplicationContext().getSharedPreferences("avatar_colors", MODE_PRIVATE));
        return contactColors;
    }

    final ContactPhotos photos = new ContactPhotos();
    static final int FILL = -1, WRAP = -2;
    static final int BLUE = 0xff0b57d0, GREEN = 0xff146c2e, RED = 0xffba1a1a, WHITE = Color.WHITE;
    int surface, card, panel, high, ink, soft, line, primary, selection, selectedText, danger, dangerBg;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        surface = dark ? 0xff11131a : 0xfffaf8ff;
        card = dark ? 0xff191b23 : 0xfff3f3fd;
        panel = dark ? 0xff1d1f27 : 0xffededf8;
        high = dark ? 0xff282a31 : 0xffe7e7f2;
        ink = dark ? 0xffe1e2ec : 0xff191b23;
        soft = dark ? 0xffc3c6d6 : 0xff424654;
        line = dark ? 0xff424654 : 0xffc3c6d6;
        primary = dark ? 0xffb2c5ff : 0xff0041a2;
        selection = dark ? 0xff334573 : 0xffb6c8fe;
        selectedText = dark ? 0xffdae2ff : 0xff1c2e5b;
        danger = dark ? 0xffffb4ab : RED;
        dangerBg = dark ? 0xff690005 : 0xffffdad6;
    }

    void content(View view) {
        view.setBackgroundColor(surface);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            view.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(view);
    }

    boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    boolean launch(Intent intent) {
        try { startActivity(intent); return true; }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            toast("No app available for this action");
            return false;
        }
    }

    void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    LinearLayout.LayoutParams size(int w, int h) {
        return new LinearLayout.LayoutParams(w > 0 ? dp(w) : w, h > 0 ? dp(h) : h);
    }

    LinearLayout.LayoutParams grow(int w, int h) {
        LinearLayout.LayoutParams lp = size(w, h);
        lp.weight = 1;
        return lp;
    }

    LinearLayout.LayoutParams margin(int w, int h, int x, int y) {
        LinearLayout.LayoutParams lp = size(w, h);
        lp.setMargins(dp(x), dp(y), dp(x), dp(y));
        return lp;
    }

    void pad(View v, int x, int y) {
        v.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    TextView text(String label, int sp, int color, boolean medium) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        v.setGravity(Gravity.CENTER_VERTICAL);
        if (medium) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    TextView single(String label, int sp, int color, boolean medium) {
        TextView v = text(label, sp, color, medium);
        v.setMaxLines(1);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    TextView center(String label, int sp, int color, boolean medium) {
        TextView v = single(label, sp, color, medium);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    void tap(View v, int color, int radius, Runnable action) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33738bca),
                shape(color, radius), shape(WHITE, radius)));
        v.setFocusable(true);
        v.setOnClickListener(button -> action.run());
    }

    ImageView image(int drawable, int tint) {
        ImageView v = new ImageView(this);
        v.setImageResource(drawable);
        v.setColorFilter(tint);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        return v;
    }

    ImageView icon(int drawable, int tint, String description, Runnable onClick) {
        ImageView v = image(drawable, tint);
        v.setContentDescription(description);
        tap(v, Color.TRANSPARENT, 32, onClick);
        return v;
    }

    LinearLayout button(int drawable, String label, int color, int fg, Runnable action) {
        LinearLayout l = row();
        l.setGravity(Gravity.CENTER);
        pad(l, 12, 0);
        if (drawable != 0) {
            l.addView(image(drawable, fg), size(22, 22));
            l.addView(new View(this), size(8, 1));
        }
        l.addView(center(label, 15, fg, true), size(WRAP, WRAP));
        tap(l, color, 32, action);
        l.setMinimumHeight(dp(48));
        return l;
    }

    View divider() {
        View view = new View(this);
        view.setBackgroundColor(line);
        return view;
    }

    LinearLayout keyGrid(int height, Consumer<String> digit, Runnable plus, Runnable voicemail) {
        LinearLayout grid = column();
        grid.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (int r = 0; r < 4; r++) {
            LinearLayout line = row();
            grid.addView(line, size(FILL, height + 8));
            for (int c = 0; c < 3; c++) {
                int pos = r * 3 + c;
                String key = Numbers.KEYS[pos], sub = Numbers.LETTERS[pos];
                LinearLayout keyView = column();
                keyView.setGravity(Gravity.CENTER);
                keyView.addView(center(key, height >= 60 ? 26 : 22, ink, false));
                if (key.equals("1") && voicemail != null)
                    keyView.addView(image(R.drawable.ic_voicemail, soft), size(16, 12));
                else if (!sub.isEmpty()) {
                    TextView letters = center(sub, 11, soft, true);
                    letters.setLetterSpacing(0.1f);
                    keyView.addView(letters);
                }
                keyView.setContentDescription(key + (sub.isEmpty() ? "" : " " + sub));
                tap(keyView, high, 60, () -> {
                    keyView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    digit.accept(key);
                });
                Runnable hold = key.equals("0") ? plus : key.equals("1") ? voicemail : null;
                if (hold != null) keyView.setOnLongClickListener(v -> { hold.run(); return true; });
                LinearLayout.LayoutParams lp = grow(0, height);
                lp.setMargins(dp(c == 0 ? 0 : 6), 0, dp(c == 2 ? 0 : 6), 0);
                line.addView(keyView, lp);
            }
        }
        return grid;
    }
}
