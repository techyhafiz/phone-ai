package hafiz.secretary.phone;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LauncherIconTest {
    @Test public void handsetFitsAdaptiveMaskAndHasThemedLayer() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        var icon = (AdaptiveIconDrawable) app.getDrawable(R.mipmap.ic_launcher);
        assertNotNull(icon.getMonochrome());
        Drawable handset = icon.getForeground();
        Bitmap image = Bitmap.createBitmap(768, 768, Bitmap.Config.ARGB_8888);
        handset.setBounds(0, 0, 768, 768);
        handset.draw(new Canvas(image));
        // The 66 dp safe circle is centered in the 108 dp artwork.
        int colored = 0;
        for (int y = 0; y < 768; y++) {
            for (int x = 0; x < 768; x++) {
                if (Color.alpha(image.getPixel(x, y)) == 0) continue;
                colored++;
                assertTrue(Math.hypot(x - 384, y - 384) < 235);
            }
        }
        assertTrue(colored > 30000);
        Bitmap preview = Bitmap.createBitmap(1152, 600, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(preview);
        canvas.drawColor(0xffe8edf5);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(292, 300, 256, paint);
        canvas.drawRoundRect(604, 44, 1116, 556, 78, 78, paint);
        canvas.drawBitmap(image, 292 - 384, 300 - 384, null);
        canvas.drawBitmap(image, 860 - 384, 300 - 384, null);
        File dir = new File("build/reports/screens");
        dir.mkdirs();
        try (FileOutputStream file = new FileOutputStream(new File(dir, "launcher.png"))) {
            preview.compress(Bitmap.CompressFormat.PNG, 100, file);
        }
    }
}
