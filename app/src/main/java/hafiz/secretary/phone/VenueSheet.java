package hafiz.secretary.phone;

import android.graphics.*;
import com.google.mlkit.vision.text.Text;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Read a single explicitly labelled venue. No unattended edits from single or competing readings. */
final class VenueSheet {
    private static final Pattern LABEL=Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(स्थळ|ठिकाण|स्थान|जगह|venue|location)[\\t ]*(?:[:：ः][\\t ]*[-–—]?|[-–—])\\s*");
    final Bitmap image;
    private final int bandHeight;
    private static final int VIEWS=3;

    VenueSheet(Bitmap source) {
        int w=source.getWidth(),h=source.getHeight();
        double angle=tilt(source);
        double a=Math.abs(Math.toRadians(angle));
        double fw=w*Math.cos(a)+h*Math.sin(a),fh=h*Math.cos(a)+w*Math.sin(a);
        // Keep labelled text legible without forcing the detector to shrink a
        // three-page image on low-memory phones.
        float factor=(float)Math.min(1.5,Math.min(760/fw,480/fh));
        int bandWidth=(int)Math.ceil(fw*factor)+36;
        bandHeight=(int)Math.ceil(fh*factor)+40;
        image=Bitmap.createBitmap(bandWidth,VIEWS*bandHeight,Bitmap.Config.ARGB_8888);
        Canvas page=new Canvas(image);
        page.drawColor(Color.WHITE);
        Paint ink=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        for (int i=0;i<VIEWS;i++) {
            float scale=(i==0?.84f:i==1?1:.65f)*factor;
            if (i!=0) {
                // Neutralize coloured paper and increase edge contrast without
                // thresholding away isolated vowel marks or text punctuation.
                float gain=i==1?1.45f:1.95f;
                float r=.30f*gain,g=.58f*gain,b=.12f*gain,bias=145*(1-gain);
                ink.setColorFilter(new ColorMatrixColorFilter(new float[] {
                        r,g,b,0,bias, r,g,b,0,bias, r,g,b,0,bias, 0,0,0,1,0 }));
            }
            page.save();
            page.translate(bandWidth*.5f,bandHeight*(i+.5f));
            page.scale(scale,scale);
            if (i!=0) page.rotate((float)-angle);
            page.drawBitmap(source,-w*.5f,-h*.5f,ink);
            page.restore();
        }
    }

    // Estimate the common direction of horizontal strokes by maximizing
    // contrast in a projection of the ink onto deskewed text rows.
    private static double tilt(Bitmap input) {
        float f=Math.min(1,400f/Math.max(input.getWidth(),input.getHeight()));
        int w=Math.max(1,Math.round(input.getWidth()*f)),h=Math.max(1,Math.round(input.getHeight()*f));
        Bitmap small=Bitmap.createScaledBitmap(input,w,h,true);
        int[] pixels=new int[w*h];
        small.getPixels(pixels,0,w,0,0,w,h);
        if (small!=input) small.recycle();
        int count=0;
        for (int i=0;i<pixels.length;i++) if (Color.green(pixels[i])<130) pixels[count++]=i;
        if (count<40 || count>w*h*.4) return 0;
        int[] row=new int[h+2*w+3];
        long best=0,level=0;
        double angle=0;
        for (int k=-24;k<=24;k++) {
            Arrays.fill(row,0);
            double slope=Math.tan(Math.toRadians(k*.5));
            long score=0;
            for (int i=0;i<count;i++) {
                int pixel=pixels[i];
                int bucket=pixel/w+w-(int)Math.round((pixel%w)*slope);
                score+=2L*row[bucket]+1;
                row[bucket]++;
            }
            if (k==0) level=score;
            if (score>best) { best=score; angle=k*.5; }
        }
        return best>level*1.06?angle:0;
    }

    String read(Text result,NoticeDetail.Request field,String draft) {
        List<List<Text.Line>> bands=new ArrayList<>();
        for (int i=0;i<VIEWS;i++) bands.add(new ArrayList<>());
        for (var block:result.getTextBlocks()) for (var line:block.getLines()) {
            Rect box=line.getBoundingBox();
            if (box==null || box.top<0 || box.bottom>image.getHeight() || box.isEmpty()) continue;
            int band=box.top/bandHeight;
            if (band!=(box.bottom-1)/bandHeight || !Float.isFinite(line.getAngle())
                    || Math.abs(line.getAngle())>20) continue;
            bands.get(band).add(line);
        }
        List<String> texts=new ArrayList<>();
        for (var lines:bands) {
            lines.sort(Comparator.comparingInt(l->l.getBoundingBox().centerY()));
            StringBuilder b=new StringBuilder();
            for (Text.Line line:lines) {
                if (b.length()>0) b.append('\n');
                b.append(line.getText());
            }
            texts.add(b.toString());
        }
        return agreed(field,draft,texts);
    }

    static String agreed(NoticeDetail.Request field,String draft,List<String> views) {
        String candidate="",reading="";
        int matches=0;
        for (String view:views) {
            if (view.length()>400) return "";
            String clean=Normalizer.normalize(view,Normalizer.Form.NFC);
            Matcher labels=LABEL.matcher(clean);
            if (!labels.find()) continue;
            if (labels.find()) return "";
            clean=labels.replaceAll("$1: ");
            String value=NoticeDetail.printedVenue(field,draft,clean);
            if (value.isEmpty()) continue;
            if (!candidate.isEmpty() && !candidate.equals(value)) return "";
            candidate=value;
            if (reading.isEmpty()) reading=clean;
            matches++;
        }
        return matches>=2?reading:"";
    }
}
