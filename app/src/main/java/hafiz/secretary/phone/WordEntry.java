package hafiz.secretary.phone;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import com.google.mlkit.vision.digitalink.recognition.Ink;
import java.io.ByteArrayOutputStream;

/** Short input for a live call. Ink stays in memory and is independent of the signature. */
final class WordEntry extends LinearLayout {
    static final int COUNTDOWN_SECONDS=5;
    private final SecretaryActivity a;
    private final Handwriting pad;
    private final ScanBeam beam;
    private final LinearLayout bgReadyBar;
    private final TextView bgReadyText;
    private final TextView title;
    private final LinearLayout buttons;
    private final TextView exact;
    private final TextView alternative;
    private LinearLayout penButton,eraseButton,undoButton,clearButton;
    private boolean waiting,bgProcessing,erasing,swapped;
    private int seconds,nextScan,activeScan,bgScan;
    private String bgResult="";
    private final Runnable countdown=this::countDown;

    WordEntry(SecretaryActivity host) {
        super(host);
        a=host;
        setOrientation(VERTICAL);
        a.pad(this,12,4);
        title=a.center("",19,a.ink,true);
        title.setIncludeFontPadding(true);
        title.setAutoSizeTextTypeUniformWithConfiguration(13,20,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        addView(title,a.size(Page.FILL,46));
        FrameLayout paper=new FrameLayout(a);
        paper.setBackground(a.shape(Page.WHITE,20));
        paper.setClipToOutline(true);
        pad=new Handwriting(a);
        paper.addView(pad,new FrameLayout.LayoutParams(Page.FILL,Page.FILL));
        beam=new ScanBeam(a);
        beam.setVisibility(GONE);
        paper.addView(beam,new FrameLayout.LayoutParams(Page.FILL,Page.FILL));
        bgReadyBar=a.row();
        bgReadyBar.setVisibility(GONE);
        bgReadyBar.setBackground(a.shape(0xffe6f6ec,14));
        a.pad(bgReadyBar,12,6);
        bgReadyText=a.single("",14,0xff0f5132,true);
        bgReadyBar.addView(bgReadyText,a.grow(0,Page.WRAP));
        bgReadyBar.addView(a.button(0,getResources().getString(R.string.word_pad_use_old),0xff16a34a,Page.WHITE,this::useBackgroundResult),a.size(Page.WRAP,36));
        FrameLayout.LayoutParams bgParams=new FrameLayout.LayoutParams(Page.FILL,Page.WRAP,Gravity.TOP);
        bgParams.setMargins(a.dp(8),a.dp(8),a.dp(8),0);
        paper.addView(bgReadyBar,bgParams);
        exact=a.text("",38,0xff0a122d,true);
        exact.setGravity(Gravity.CENTER);
        exact.setIncludeFontPadding(true);
        a.pad(exact,12,6);
        exact.setAutoSizeTextTypeUniformWithConfiguration(16,38,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        paper.addView(exact,new FrameLayout.LayoutParams(Page.FILL,Page.FILL));
        addView(paper,a.grow(Page.FILL,0));
        alternative=a.center("",22,a.ink,true);
        alternative.setBackground(a.shape(Page.WHITE,18));
        alternative.setVisibility(GONE);
        alternative.setOnClickListener(v -> {
            swapped=true;
            String previous=exact.getText().toString();
            exact.setText(alternative.getText());
            alternative.setText(previous);
        });
        addView(alternative,a.size(Page.FILL,56));
        buttons=a.row();
        buttons.setGravity(Gravity.CENTER);
        addView(buttons,a.size(Page.FILL,76));
        drawMode();
    }

    private LinearLayout button(int icon,String name,Runnable action) {
        LinearLayout b=a.column();
        b.setGravity(Gravity.CENTER);
        b.addView(a.image(icon,a.ink),a.size(24,24));
        TextView label=a.center(name,15,a.ink,true);
        label.setIncludeFontPadding(true);
        label.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.addView(label,a.size(Page.FILL,24));
        a.tap(b,Color.TRANSPARENT,16,action);
        paintButton(b,false,true);
        var p=a.grow(0,60);
        p.setMargins(a.dp(3),0,a.dp(3),0);
        buttons.addView(b,p);
        return b;
    }
    private void paintButton(LinearLayout b,boolean selected,boolean enabled) {
        int color=selected ? Page.WHITE : a.ink;
        ((ImageView)b.getChildAt(0)).setColorFilter(color);
        ((TextView)b.getChildAt(1)).setTextColor(color);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44738bca),
                a.shape(selected ? Page.BLUE : a.high,16),a.shape(Page.WHITE,16)));
        b.setSelected(selected);
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : .46f);
    }
    private void refreshTools() {
        paintButton(penButton,!erasing,true);
        paintButton(eraseButton,erasing,true);
        paintButton(undoButton,false,!pad.history.isEmpty());
        paintButton(clearButton,false,pad.hasStrokes());
    }
    private void selectTool(boolean erase) {
        continueWriting(false);
        erasing=erase;
        refreshTools();
        title.setText(bgProcessing ? R.string.word_pad_bg_processing
                : (erase ? R.string.word_pad_erase : R.string.word_pad_prompt));
        if (!erase && pad.hasStrokes()) scheduleRead();
    }
    private void scheduleRead() {
        removeCallbacks(countdown);
        if (pad.hasStrokes()) { seconds=COUNTDOWN_SECONDS; countDown(); }
    }
    private void drawMode() {
        exact.setVisibility(GONE);
        alternative.setVisibility(GONE);
        pad.setVisibility(VISIBLE);
        beam.stop();
        bgReadyBar.setVisibility(GONE);
        bgResult="";
        title.setText(R.string.word_pad_prompt);
        buttons.removeAllViews();
        erasing=false;
        penButton=button(R.drawable.ic_write,"पेन",() -> selectTool(false));
        eraseButton=button(R.drawable.ic_word_erase,"खोडा",() -> selectTool(true));
        undoButton=button(R.drawable.ic_word_undo,"मागे",() -> pad.edit(false));
        clearButton=button(R.drawable.ic_word_clear,"पुसा",() -> pad.edit(true));
        button(R.drawable.ic_close,"रद्द करा",() -> a.wordDone(this,""));
        refreshTools();
    }
    // Start timing only on finger-up. A new vowel mark or dot restarts the entire pause.
    // If an earlier scan is already running, let it finish in the background while the user writes.
    private void continueWriting(boolean keepBackground) {
        removeCallbacks(countdown);
        if (waiting) {
            if (keepBackground) {
                bgScan=activeScan;
                activeScan=0;
                bgProcessing=true;
            } else {
                a.cancelWordRead();
                activeScan=0;
                bgProcessing=false;
                bgScan=0;
            }
            waiting=false;
            beam.stop();
        }
        title.setText(bgProcessing ? R.string.word_pad_bg_processing : R.string.word_pad_prompt);
    }
    private void countDown() {
        if (!isAttachedToWindow() || pad.getVisibility()!=VISIBLE || waiting) return;
        if (seconds>0) {
            String count=getResources().getString(R.string.word_pad_countdown,
                    Character.toString((char)('०'+seconds--)));
            title.setText(bgProcessing
                    ? getResources().getString(R.string.word_pad_bg_processing)
                    : count);
            postDelayed(countdown,1000);
            return;
        }
        byte[] jpeg=pad.snapshot();
        if (jpeg==null) { title.setText(R.string.word_pad_empty); return; }
        waiting=true;
        bgProcessing=false;
        bgScan=0;
        bgResult="";
        bgReadyBar.setVisibility(GONE);
        activeScan=++nextScan;
        title.setText(R.string.word_pad_wait);
        beam.start();
        a.readWord(jpeg,activeScan);
    }
    boolean scanning() { return waiting && beam.getVisibility()==VISIBLE; }
    String reading() { return exact.getVisibility()==VISIBLE?exact.getText().toString():""; }
    String otherReading() { return alternative.getVisibility()==VISIBLE?alternative.getText().toString():""; }
    String spokenSelection(String reply) {
        String first=reading(), second=otherReading();
        if (first.isEmpty() || waiting || NoticeSession.cancelsInput(reply) || NoticeSession.explicitIssue(reply)) return "";
        if (second.isEmpty() || swapped) {
            if (NoticeDetail.confirmName(reply,first)) return first;
        }
        if (second.isEmpty()) return "";
        return NoticeChecks.spokenChoice(reply,first,second);
    }
    void retry() {
        a.cancelWordRead();
        activeScan=0;
        pad.history.clear();
        pad.invalidate();
        drawMode();
    }
    byte[] normalizedInk() { return pad.normalized; }
    boolean hasInput() { return pad.hasStrokes() || exact.getVisibility()==VISIBLE; }
    Ink strokes() {
        if (pad.history.isEmpty() || pad.history.size()>160) return null;
        Ink.Builder strokes=Ink.builder();
        float[] point=new float[2];
        int remaining=8192;
        for (Stroke stroke:pad.history) {
            // White eraser strokes must never bring back a discarded letter.
            if (stroke.erase) return null;
            PathMeasure measure=new PathMeasure(stroke.path,false);
            float length=measure.getLength();
            int steps=Math.max(1,(int)Math.ceil(length/Math.max(1f,pad.pen.getStrokeWidth()/3)));
            if (steps>=remaining) return null;
            remaining-=steps+1;
            var builder=Ink.Stroke.builder();
            for (int i=0;i<=steps;i++) {
                if (!measure.getPosTan(i*length/steps,point,null)) return null;
                builder.addPoint(Ink.Point.create(point[0],point[1]));
            }
            strokes.addStroke(builder.build());
        }
        return strokes.build();
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(countdown);
        beam.stop();
        super.onDetachedFromWindow();
    }
    private void useBackgroundResult() {
        if (bgResult.isEmpty()) return;
        String chosen=bgResult;
        bgReadyBar.setVisibility(GONE);
        bgResult="";
        exact.setText(chosen);
        confirmWord();
    }
    private void confirmWord() {
        swapped=false;
        beam.stop();
        bgReadyBar.setVisibility(GONE);
        title.setText(R.string.word_pad_check);
        pad.setVisibility(GONE);
        exact.setVisibility(VISIBLE);
        buttons.removeAllViews();
        int id=activeScan;
        button(R.drawable.ic_close,"रद्द करा",() -> { if (activeScan==id) a.wordDone(this,""); });
        button(R.drawable.ic_word_retry,"पुन्हा लिहा",() -> { if (activeScan==id) retry(); });
        LinearLayout accept=button(R.drawable.ic_word_accept,"बरोबर आहे",() -> {
            if (id!=activeScan || exact.getVisibility()!=VISIBLE) return;
            String text=exact.getText().toString().trim();
            if (text.isEmpty() || text.contains("[?]")) {
                title.setText(R.string.word_pad_unclear);
                return;
            }
            a.wordDone(this,text);
        });
        paintButton(accept,true,true);
    }
    void delayed() { if (waiting) title.setText(R.string.word_pad_delayed); }
    void recognized(String text) { recognized(activeScan,text); }
    void recognized(int scanId,String text) {
        recognized(scanId,text,"");
    }
    void recognized(int scanId,String text,String other) {
        if (bgProcessing && scanId==bgScan && scanId!=activeScan) {
            bgProcessing=false;
            bgScan=0;
            if (!text.isEmpty() && text.length()<=80 && !text.contains("\n") && pad.getVisibility()==VISIBLE) {
                bgResult=text;
                bgReadyText.setText(getResources().getString(R.string.word_pad_bg_ready,text));
                bgReadyBar.setVisibility(VISIBLE);
            }
            if (!waiting && pad.getVisibility()==VISIBLE && !pad.hasStrokes()) title.setText(R.string.word_pad_prompt);
            return;
        }
        if (scanId!=activeScan) return;
        waiting=false;
        beam.stop();
        removeCallbacks(countdown);
        if (text.isEmpty() || text.length()>80 || text.contains("\n")) {
            drawMode();
            title.setText(R.string.word_pad_failed);
            return;
        }
        exact.setText(text);
        alternative.setVisibility(GONE);
        confirmWord();
        offerAlternative(scanId,other);
    }
    void checkingMore(int scanId,boolean active) {
        if (scanId==activeScan && exact.getVisibility()==VISIBLE)
            title.setText(active?R.string.word_pad_checking_more:R.string.word_pad_check);
    }
    void offerAlternative(int scanId,String other) {
        if (scanId!=activeScan || exact.getVisibility()!=VISIBLE || alternative.getVisibility()==VISIBLE
                || other.isEmpty() || other.length()>80 || other.contains("[?]") || other.contains("\n")
                || other.equalsIgnoreCase(exact.getText().toString())) return;
        alternative.setText(other);
        alternative.setVisibility(VISIBLE);
    }

    private static final class ScanBeam extends View {
        private static final long PASS_MS=1400;
        private final Paint line=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final LinearGradient trailShader=new LinearGradient(0,0,0,1,
                0x0022c55e,0x5522c55e,Shader.TileMode.CLAMP);
        private final Matrix trailPosition=new Matrix();
        private boolean active;
        private long startedAt;
        private final Runnable frame=this::invalidate;
        ScanBeam(Page a) {
            super(a);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.setColor(0xff16a34a);
            line.setStrokeWidth(a.dp(3));
            glow.setShader(trailShader);
        }
        void start() {
            active=true;
            startedAt=android.os.SystemClock.uptimeMillis();
            setVisibility(VISIBLE);
            invalidate();
        }
        void stop() {
            active=false;
            removeCallbacks(frame);
            setVisibility(GONE);
        }
        @Override protected void onDraw(Canvas c) {
            if (!active) return;
            int w=getWidth(),h=getHeight();
            if (w<=0 || h<=0) return;
            long elapsed=(android.os.SystemClock.uptimeMillis()-startedAt)%(PASS_MS*2);
            boolean down=elapsed<PASS_MS;
            float progress=down ? elapsed/(float)PASS_MS : 1f-(elapsed-PASS_MS)/(float)PASS_MS;
            float y=progress*h;
            float trail=Math.min(h*0.24f,line.getStrokeWidth()*24f);
            float top=down ? Math.max(0,y-trail) : y;
            float bottom=down ? y : Math.min(h,y+trail);
            if (top<bottom) {
                trailPosition.setScale(1,down ? bottom-top : top-bottom);
                trailPosition.postTranslate(0,down ? top : bottom);
                trailShader.setLocalMatrix(trailPosition);
                c.drawRect(0,top,w,bottom,glow);
            }
            c.drawLine(0,y,w,y,line);
            postOnAnimation(frame);
        }
    }

    private static final class Stroke {
        final Path path;
        final boolean erase;
        Stroke(Path path,boolean erase) { this.path=path; this.erase=erase; }
    }

    private final class Handwriting extends View {
        private byte[] normalized;
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rubber=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final java.util.ArrayList<Stroke> history=new java.util.ArrayList<>();
        private Path path;
        Handwriting(Page a) {
            super(a);
            setContentDescription(a.getString(R.string.word_pad_prompt));
            pen.setColor(0xff101e3a);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            pen.setStrokeWidth(a.dp(3));
            rubber.set(pen);
            rubber.setColor(Color.WHITE);
            rubber.setStrokeWidth(a.dp(23));
        }
        boolean hasStrokes() { return !history.isEmpty() && history.get(history.size()-1).path!=null; }
        void edit(boolean clear) {
            if (history.isEmpty()) return;
            continueWriting(clear);
            path=null;
            // A clear marker makes even a whole-pad reset reversible with one tap.
            if (clear) history.add(new Stroke(null,false));
            else history.remove(history.size()-1);
            erasing=false;
            invalidate();
            refreshTools();
            scheduleRead();
        }
        private void drawInk(Canvas canvas) {
            drawInk(canvas,pen);
        }
        private void drawInk(Canvas canvas,Paint nib) {
            int start=history.size();
            while (start>0 && history.get(start-1).path!=null) start--;
            for (int i=start;i<history.size();i++) {
                Stroke s=history.get(i);
                canvas.drawPath(s.path,s.erase ? rubber : nib);
            }
        }
        @Override protected void onDraw(Canvas c) { drawInk(c); }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            if (oldW>0 && oldH>0 && w>0 && h>0 && !history.isEmpty()) {
                Matrix transform=new Matrix();
                transform.setRectToRect(new RectF(0,0,oldW,oldH),new RectF(0,0,w,h),Matrix.ScaleToFit.CENTER);
                for (Stroke stroke:history) if (stroke.path!=null) stroke.path.transform(transform);
            }
        }
        @Override public boolean performClick() { super.performClick(); return true; }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled()) return false;
            int type=event.getActionMasked();
            if (type==MotionEvent.ACTION_DOWN) {
                continueWriting(true);
                if (erasing && !hasStrokes()) return true;
                path=new Path();
                history.add(new Stroke(path,erasing));
                path.moveTo(event.getX(),event.getY());
                path.rLineTo(.1f,.1f);
            } else if (path!=null && type==MotionEvent.ACTION_CANCEL) {
                path=null;
                history.remove(history.size()-1);
                refreshTools();
            } else if (path!=null && (type==MotionEvent.ACTION_MOVE || type==MotionEvent.ACTION_UP)) {
                for (int i=0;i<event.getHistorySize();i++)
                    path.lineTo(event.getHistoricalX(i),event.getHistoricalY(i));
                path.lineTo(event.getX(),event.getY());
                if (type==MotionEvent.ACTION_UP) {
                    performClick();
                    path=null;
                    refreshTools();
                    scheduleRead();
                }
            }
            invalidate();
            return true;
        }
        byte[] snapshot() {
            normalized=null;
            if (!hasStrokes() || getWidth()==0 || getHeight()==0) return null;
            int margin=(int)pen.getStrokeWidth()*6;
            Bitmap image=Bitmap.createBitmap(getWidth()+2*margin,getHeight()+2*margin,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(image);
            canvas.drawColor(Color.WHITE);
            canvas.translate(margin,margin);
            drawInk(canvas);
            // A completely erased pad must never initiate an OCR request.
            int[] row=new int[image.getWidth()];
            int dark=0,minimum=(int)(pen.getStrokeWidth()*pen.getStrokeWidth()*2);
            int left=image.getWidth(),right=0,top=image.getHeight(),bottom=0;
            for (int y=0;y<image.getHeight();y++) {
                image.getPixels(row,0,row.length,0,y,row.length,1);
                for (int x=0;x<row.length;x++) if (Color.red(row[x])<150) {
                    dark++;
                    left=Math.min(left,x);
                    right=Math.max(right,x);
                    top=Math.min(top,y);
                    bottom=y;
                }
            }
            if (dark<minimum) { image.recycle(); return null; }
            // Keep the entire written bounding box including detached dots and vowel marks.
            int x=Math.max(0,left-margin), y=Math.max(0,top-margin);
            Bitmap crop=Bitmap.createBitmap(image,x,y,Math.min(image.getWidth(),right+margin+1)-x,
                    Math.min(image.getHeight(),bottom+margin+1)-y);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            boolean success=crop.compress(Bitmap.CompressFormat.JPEG,97,data);
            int w=crop.getWidth(),h=crop.getHeight();
            if (crop!=image) crop.recycle();
            image.recycle();
            // Render the same paths at a legible print weight as a second view.
            // Never reconstruct erased strokes or join separated marks. Bound memory
            // on tablets and skip an equivalent view for ordinary sized writing.
            float width=pen.getStrokeWidth();
            float weight=Math.max(.7f*width,Math.min(3f*width,(bottom-top+1)*.065f));
            if (success && bottom-top>=8*width && Math.abs(weight-width)>.18f*width && history.size()<=320
                    && history.stream().noneMatch(s -> s.erase)) {
                float scale=Math.min(2f,768f/Math.max(w,h));
                Bitmap view=Bitmap.createBitmap(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)),Bitmap.Config.ARGB_8888);
                Canvas second=new Canvas(view);
                second.drawColor(Color.WHITE);
                second.scale(scale,scale);
                second.translate(margin-x,margin-y);
                Paint nib=new Paint(pen);
                nib.setColor(Color.BLACK);
                nib.setStrokeWidth(weight);
                drawInk(second,nib);
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                if (view.compress(Bitmap.CompressFormat.JPEG,97,out)) normalized=out.toByteArray();
                view.recycle();
            }
            return success ? data.toByteArray() : null;
        }
    }
}
