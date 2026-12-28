package hafiz.secretary.phone;

import static org.junit.Assert.*;

import android.graphics.Color;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AvatarColorsTest {
    @Test public void contactsWithMatchingInitialsKeepDifferentColorsAfterReload() {
        var preferences = RuntimeEnvironment.getApplication().getSharedPreferences("avatar_test", 0);
        AvatarColors first = new AvatarColors(preferences);
        assertEquals(AvatarColors.initial("Alice"), AvatarColors.initial("Amina"));
        // These IDs start at the same swatch and must receive different colors.
        int alice = first.background(1);
        int amina = first.background(27);
        assertNotEquals(alice, amina);
        AvatarColors reopened = new AvatarColors(preferences);
        assertEquals(amina, reopened.background(27));
        assertEquals(alice, reopened.background(1));
        assertNotEquals(alice, reopened.background(53));
        assertNotEquals(amina, reopened.background(53));
    }

    @Test public void aLargeContactListGetsDistinctReadableSwatches() {
        var preferences = RuntimeEnvironment.getApplication().getSharedPreferences("avatar_large_test", 0);
        AvatarColors colors = new AvatarColors(preferences);
        Set<Integer> backgrounds = new HashSet<>();
        Map<Long, Integer> original = new HashMap<>();
        for (long id = 1; id <= 300; id++) {
            int background = colors.background(id);
            assertTrue(backgrounds.add(background));
            original.put(id, background);
            float bg = Color.luminance(background);
            float fg = Color.luminance(AvatarColors.foreground(background));
            assertTrue((Math.max(bg, fg) + 0.05f) / (Math.min(bg, fg) + 0.05f) >= 4.5f);
        }
        AvatarColors reopened = new AvatarColors(preferences);
        for (long id = 300; id > 0; id--)
            assertEquals(original.get(id).intValue(), reopened.background(id));
    }

    @Test public void initialsSupportAccentsAndNonLatinNames() {
        assertEquals("A", AvatarColors.initial("  amina"));
        assertEquals("É", AvatarColors.initial("E\u0301va"));
        assertEquals("李", AvatarColors.initial("李明"));
        assertEquals("#", AvatarColors.initial("+14155550123"));
    }
}
