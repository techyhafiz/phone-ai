package hafiz.secretary.phone;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** Secretary avatar for the same circular frame used by ordinary callers. */
final class VoicePortrait extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path smile=new Path(), collar=new Path();
    private final Shader disc=new LinearGradient(-65,-80,56,83,
            new int[]{0xff438aff,0xff215ad8,0xff173eaa},null,Shader.TileMode.CLAMP);
    private final Shader shell=new LinearGradient(0,-47,0,40,
            new int[]{Color.WHITE,0xfff2f9ff,0xffbad9fc},new float[]{0,.64f,1},Shader.TileMode.CLAMP);
    private final Shader visor=new LinearGradient(0,-32,0,23,0xff193b75,0xff061d4a,Shader.TileMode.CLAMP);
    private boolean speaking;

    VoicePortrait(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        smile.moveTo(-8,7);
        smile.quadTo(0,15,8,7);
        collar.moveTo(-50,73);
        collar.quadTo(-45,46,-18,46);
        collar.lineTo(0,60);
        collar.lineTo(18,46);
        collar.quadTo(45,46,50,73);
        collar.quadTo(0,105,-50,73);
    }

    void setSpeaking(boolean active) {
        if (speaking!=active) { speaking=active; invalidate(); }
    }

    private void fill(int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    @Override protected void onDraw(Canvas c) {
        int saved=c.save();
        float scale=Math.min(getWidth(),getHeight())/178f;
        c.translate(getWidth()/2f,getHeight()/2f);
        c.scale(scale,scale);
        boolean motion=speaking && ValueAnimator.areAnimatorsEnabled();
        float level=motion ? (float)(.5+.5*Math.sin(SystemClock.uptimeMillis()*.009)) : 0;
        fill(Color.WHITE);
        paint.setShader(disc);
        c.drawCircle(0,0,90,paint);
        // Keep the headset, mint eyes and blue silhouette of the Favorites icon.
        fill(0xff93daff);
        c.drawRoundRect(-4,-64,4,-42,4,4,paint);
        c.drawCircle(0,-65,8,paint);
        fill(0xffedffff);
        c.drawCircle(-2,-67,3,paint);
        fill(0xff79c7fd);
        c.drawRoundRect(-67,-18,67,16,10,10,paint);
        c.drawRoundRect(-18,30,18,64,8,8,paint);
        paint.setShader(shell);
        c.drawPath(collar,paint);
        c.drawRoundRect(-56,-47,56,39,32,32,paint);
        paint.setShader(visor);
        c.drawRoundRect(-44,-33,44,23,23,23,paint);
        fill(0xff75ffeb);
        c.drawRoundRect(-26,-17,-14,2,6,6,paint);
        c.drawRoundRect(14,-17,26,2,6,6,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(3.8f);
        if (motion) c.drawOval(-7,7,7,10+6*level,paint);
        else c.drawPath(smile,paint);
        c.restoreToCount(saved);
        if (motion) postInvalidateOnAnimation();
    }
}
