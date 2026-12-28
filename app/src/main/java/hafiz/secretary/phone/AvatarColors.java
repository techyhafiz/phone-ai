package hafiz.secretary.phone;

import android.content.SharedPreferences;
import android.graphics.Color;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Set;

final class AvatarColors {
    // Visually separated swatches to use before generating additional colors.
    private static final int[] PALETTE = {
            0xff1e40af, 0xfffecdd3, 0xff065f46, 0xfffed7aa, 0xff6b21a8, 0xffbae6fd,
            0xff9f1239, 0xffd9f99d, 0xff155e75, 0xffddd6fe, 0xff92400e, 0xff99f6e4,
            0xff3f6212, 0xfffbcfe8, 0xff3730a3, 0xfffde68a, 0xff0f766e, 0xffbfdbfe,
            0xff9d174d, 0xffbbf7d0, 0xff9a3412, 0xffe9d5ff, 0xff334155, 0xfffef08a,
            0xff136398, 0xffe2e8f0
    };

    private final SharedPreferences assignments;
    private Set<Integer> used;

    AvatarColors(SharedPreferences assignments) {
        this.assignments = assignments;
    }

    int background(long contactId) {
        String key = Long.toString(contactId);
        if (assignments.contains(key)) return assignments.getInt(key, PALETTE[0]);
        if (used == null) {
            used = new HashSet<>();
            for (Object value : assignments.getAll().values()) {
                if (value instanceof Integer color) used.add(color);
            }
        }

        int start = Math.floorMod(Long.hashCode(contactId), PALETTE.length);
        for (int offset = 0; offset < PALETTE.length; offset++) {
            int color = PALETTE[(start + offset * 11) % PALETTE.length];
            if (used.add(color)) return remember(key, color);
        }

        // Step around the hue wheel and alternate dark and light backgrounds.
        // Check the resulting RGB value because nearby hues can round to the same color.
        int seed = new java.util.Random(contactId).nextInt(360);
        for (int i = 0; ; i++) {
            float hue = (float) ((seed + i * 137.507764) % 360);
            float value = (i % 2 == 0 ? 0.39f : 0.76f) + (i % 17 - 8) * 0.01f;
            float saturation = 0.62f + (i % 7 - 3) * 0.04f;
            int color = Color.HSVToColor(new float[]{hue, saturation, value});
            if (used.add(color)) return remember(key, color);
        }
    }

    private int remember(String key, int color) {
        assignments.edit().putInt(key, color).apply();
        return color;
    }

    static String initial(String name) {
        String normalized = Normalizer.normalize(name.trim(), Normalizer.Form.NFC);
        if (normalized.isEmpty() || !Character.isLetter(normalized.codePointAt(0))) return "#";
        return new String(Character.toChars(Character.toUpperCase(normalized.codePointAt(0))));
    }

    static int foreground(int background) {
        // Select the higher-contrast text color using the background's relative luminance.
        return Color.luminance(background) > 0.179f ? Color.BLACK : Color.WHITE;
    }
}
