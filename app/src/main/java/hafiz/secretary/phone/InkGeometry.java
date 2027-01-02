package hafiz.secretary.phone;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Local check for short Devanagari words. Compare the original ink against
 * independent system-font outlines, without a list of expected words. A
 * proposed spelling always keeps the original reading available for review.
 */
final class InkGeometry {
    private static final int W=64,H=40,MAX_DISTANCE=7;
    private static final String MARKS="ािीुूेैोौॅॉ";

    private InkGeometry() {}

    /** Capped Manhattan distance transform. Every dark point on one image
     * must be explained by ink on the other, in both directions. */
    static final class Shape {
        private final byte[] distance=new byte[W*H];
        private final int points;
        private final int stems;

        private Shape(int[] density,int threshold) {
            int count=0;
            int[] columns=new int[W];
            for (int i=0;i<distance.length;i++) {
                if (density[i]>=threshold) { count++; columns[i%W]++; }
                else distance[i]=MAX_DISTANCE;
            }
            points=count;
            int bars=0,last=-3;
            for (int i=0;i<W;i++) if (columns[i]>=H*.64) {
                if (i>last+2) bars++;
                last=i;
            }
            stems=bars;
            for (int i=0;i<distance.length;i++) {
                if (i>=W) relax(i,i-W);
                if (i%W!=0) relax(i,i-1);
            }
            for (int i=distance.length-1;i>=0;i--) {
                if (i+W<distance.length) relax(i,i+W);
                if (i%W!=W-1) relax(i,i+1);
            }
        }
        private void relax(int i,int from) {
            if (distance[i]>distance[from]+1) distance[i]=(byte)(distance[from]+1);
        }
        double error(Shape other) {
            if (other==null || points==0 || other.points==0) return Double.POSITIVE_INFINITY;
            int missing=0,extra=0;
            for (int i=0;i<distance.length;i++) {
                if (distance[i]==0) missing+=other.distance[i];
                if (other.distance[i]==0) extra+=distance[i];
            }
            return .5*((double)missing/points+(double)extra/other.points)
                    +.08*Math.abs(stems-other.stems);
        }
    }

    static Shape fromBitmap(Bitmap input) {
        // Work on a bounded copy. Avoid retaining call images in a static cache.
        int w=input.getWidth(),h=input.getHeight();
        float scale=Math.min(1,320f/Math.max(w,h));
        Bitmap reduced=Bitmap.createScaledBitmap(input,Math.max(1,Math.round(w*scale)),
                Math.max(1,Math.round(h*scale)),true);
        try {
            w=reduced.getWidth();
            h=reduced.getHeight();
            int[] pixels=new int[w*h];
            reduced.getPixels(pixels,0,w,0,0,w,h);
            return measure(pixels,w,h);
        } finally { if (reduced!=input) reduced.recycle(); }
    }

    static Shape measure(int[] pixels,int w,int h) {
        if (w<24 || h<24 || w>1024 || h>1024 || w*h>pixels.length) return null;
        int left=w,right=-1,top=h,bottom=-1;
        int[] rows=new int[h];
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            int p=pixels[y*w+x];
            if ((p>>>24)<80 || ((p>>>8)&255)>175) continue;
            left=Math.min(left,x); right=Math.max(right,x);
            rows[y]++;
        }
        int span=right-left+1;
        if (span<24) return null;
        // Exclude the shared headline when comparing letters. Otherwise a
        // continuous horizontal line can mask a missing glyph underneath it.
        int headline=0;
        for (int y=0;y<h;y++) if (rows[y]>rows[headline]) headline=y;
        if (rows[headline]<span*.48) return null;
        for (int y=0;y<h;y++) {
            if (rows[y]>=span*.57) rows[y]=0;
            if (rows[y]>0) { top=Math.min(top,y); bottom=y; }
        }
        int height=bottom-top+1;
        if (height<22 || headline>top+height*.55 || span>height*5) return null;
        // Undo a small common pen slant. Use all strokes in the word and
        // penalize unnecessary shear, particularly for upright writing.
        int best=0;
        double bestScore=-1;
        int[] projected=new int[w+2*height+1];
        for (int step=-4;step<=4;step++) {
            Arrays.fill(projected,0);
            long score=0;
            for (int y=top;y<=bottom;y++) {
                if (rows[y]==0) continue;
                int offset=height+Math.round((y-top)*step*.05f);
                for (int x=left;x<=right;x++) {
                    int p=pixels[y*w+x];
                    if ((p>>>24)<80 || ((p>>>8)&255)>175) continue;
                    score+=2L*projected[x+offset]+1;
                    projected[x+offset]++;
                }
            }
            double adjusted=score*(1-.025*Math.abs(step));
            if (adjusted>bestScore) { bestScore=adjusted; best=step; }
        }
        int first=w+height,last=-height;
        for (int y=top;y<=bottom;y++) {
            if (rows[y]==0) continue;
            int offset=Math.round((y-top)*best*.05f);
            for (int x=left;x<=right;x++) {
                int p=pixels[y*w+x];
                if ((p>>>24)<80 || ((p>>>8)&255)>175) continue;
                first=Math.min(first,x+offset);
                last=Math.max(last,x+offset);
            }
        }
        int width=last-first+1;
        if (width<20) return null;
        int[] density=new int[W*H];
        // Measure areas at half-pixel intervals to avoid dropping a thin
        // stem when the source has fewer samples than the canonical grid.
        for (int y=top;y<=bottom;y++) {
            if (rows[y]==0) continue;
            int offset=Math.round((y-top)*best*.05f)-first;
            int y0=((y-top)*4+1)*H/(4*height)*W;
            int y1=((y-top)*4+3)*H/(4*height)*W;
            for (int x=left;x<=right;x++) {
                int p=pixels[y*w+x];
                if ((p>>>24)<80 || ((p>>>8)&255)>175) continue;
                int x0=((x+offset)*4+1)*W/(4*width);
                int x1=((x+offset)*4+3)*W/(4*width);
                density[x0+y0]++; density[x1+y0]++;
                density[x0+y1]++; density[x1+y1]++;
            }
        }
        Shape shape=new Shape(density,Math.max(1,Math.round(1.5f*width*height/(W*H))));
        return shape.points<70 || shape.points>W*H*.7?null:shape;
    }

    private static boolean consonant(char c) { return c>='\u0915' && c<='\u0939'; }
    private static int bases(String value) {
        if (value.isEmpty() || value.length()>6 || !consonant(value.charAt(0))) return 0;
        int letters=0;
        for (int i=0;i<value.length();i++) {
            char c=value.charAt(i);
            if (consonant(c)) letters++;
            else if (MARKS.indexOf(c)<0 || !consonant(value.charAt(i-1))) return 0;
        }
        return letters;
    }
    static Set<String> hypotheses(String word) {
        Set<String> variants=new LinkedHashSet<>();
        int bases=bases(word);
        if (bases==0 || bases>3) return variants;
        // Only one omission at a time. Never combine two guessed letters.
        if (bases<=2) for (char c='\u0915';c<='\u0939';c++) variants.add(c+word);
        for (int i=1;i<=word.length();i++) if (consonant(word.charAt(i-1))
                && (i==word.length() || consonant(word.charAt(i)))) {
            for (int j=0;j<MARKS.length();j++)
                variants.add(word.substring(0,i)+MARKS.charAt(j)+word.substring(i));
        }
        return variants;
    }

    private static final class Templates {
        final Bitmap raster=Bitmap.createBitmap(512,160,Bitmap.Config.ARGB_8888);
        final Canvas canvas=new Canvas(raster);
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] pixels=new int[raster.getWidth()*raster.getHeight()];
        final Rect bounds=new Rect();
        Templates() {
            paint.setColor(Color.BLACK);
            paint.setTextSize(96);
        }
        Shape render(String spelling) {
            paint.getTextBounds(spelling,0,spelling.length(),bounds);
            int w=bounds.width()+8,h=bounds.height()+8;
            if (w>raster.getWidth() || h>raster.getHeight()) return null;
            raster.eraseColor(Color.WHITE);
            canvas.drawText(spelling,4-bounds.left,4-bounds.top,paint);
            raster.getPixels(pixels,0,w,0,0,w,h);
            return measure(pixels,w,h);
        }
    }

    static boolean confident(double original,double best,double next) {
        return Double.isFinite(original) && original>=1.2 && best<=1.12 &&
                best<=original*.65 && original-best>=.48 && next-best>=.16;
    }
    static final class Match {
        final double baseline;
        double best,second=Double.POSITIVE_INFINITY;
        String spelling="";
        Match(double baseline) { this.baseline=best=baseline; }
        void check(String candidate,double score) {
            if (score<best) {
                second=best;
                best=score;
                spelling=candidate;
            } else if (score<second) second=score;
        }
        // Two widths are related views of the same strokes, not separate
        // confirmations. Require a substantial improvement and a clear margin
        // in each view, even with a small tolerance for the writer's style.
        private boolean supports() {
            return !spelling.isEmpty() && Double.isFinite(baseline) && best<=H*.05
                    && best<=baseline*.65 && baseline-best>=1 && second-best>=.20;
        }
        boolean consistentWith(Match original) {
            return original!=null && supports() && original.supports() && spelling.equals(original.spelling);
        }
    }
    static InkReading verify(Shape actual,InkReading prior,List<String> optical,long deadline) {
        return verify(actual,null,prior,optical,deadline);
    }
    static InkReading verify(Shape actual,Shape original,InkReading prior,List<String> optical,long deadline) {
        if (actual==null || prior.corroborated() || !optical.contains(prior.first())
                || SystemClock.elapsedRealtime()>=deadline) return prior;
        Set<String> candidates=hypotheses(prior.first());
        if (candidates.isEmpty()) return prior;
        for (String word:optical) if (!word.equals(prior.first()) && bases(word)>0 && bases(word)<=3)
            candidates.add(word);
        Templates fonts=new Templates();
        try {
            Shape base=fonts.render(prior.first());
            Match match=new Match(actual.error(base));
            if (!Double.isFinite(match.baseline) || match.baseline<1.2) return prior;
            Match raw=original==null || original==actual ? null : new Match(original.error(base));
            for (String candidate:candidates) {
                // A partial search cannot establish the runner-up margin.
                if (SystemClock.elapsedRealtime()>=deadline) return prior;
                Shape shape=fonts.render(candidate);
                match.check(candidate,actual.error(shape));
                if (raw!=null) raw.check(candidate,original.error(shape));
            }
            if (!confident(match.baseline,match.best,match.second) && !match.consistentWith(raw)) return prior;
            if (NoticeDetail.inkWord(match.spelling).isEmpty()) return prior;
            return new InkReading(match.spelling,prior.first(),false);
        } finally { fonts.raster.recycle(); }
    }
}
