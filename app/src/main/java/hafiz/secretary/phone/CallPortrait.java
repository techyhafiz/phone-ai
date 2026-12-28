package hafiz.secretary.phone;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.FrameLayout;

/** Circular contact photo (or initial), surrounded by a thin rim and a soft scalloped halo. */
final class CallPortrait extends FrameLayout {
    private final Path halo = new Path();
    private final Path circle = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int tint, rim, border;
    private int diameter;

    public CallPortrait(Context context) {
        super(context);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        tint = night ? 0xff334573 : 0xffd9e2ff;
        rim = night ? 0xffa9bcf5 : Page.WHITE;
        border = Math.round(getResources().getDisplayMetrics().density * 3);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        diameter = getChildCount() == 0 ? 0 : getChildAt(0).getMeasuredWidth();
        halo.rewind();
        circle.rewind();
        float x = w / 2f, y = h / 2f;
        circle.addCircle(x, y, diameter / 2f, Path.Direction.CW);
        for (int i = 0; i < 360; i++) {
            double angle = Math.toRadians(i);
            double radius = Math.min(x, y) * (.961 + .036 * Math.cos(12 * angle));
            float px = x + (float) (radius * Math.cos(angle));
            float py = y + (float) (radius * Math.sin(angle));
            if (i == 0) halo.moveTo(px, py);
            else halo.lineTo(px, py);
        }
        halo.close();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        paint.setColor(tint);
        canvas.drawPath(halo, paint);
        paint.setColor(rim);
        canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, diameter / 2f + border, paint);
        int save = canvas.save();
        canvas.clipPath(circle);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }
}
