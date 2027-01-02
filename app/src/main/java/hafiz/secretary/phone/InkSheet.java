package hafiz.secretary.phone;

import android.graphics.*;
import com.google.mlkit.vision.text.Text;
import java.util.*;

/**
 * OCR works on detected lines. Present the entire word with a clear boundary
 * and at a few legible aspect ratios. All views count as one source of evidence.
 * No neighbouring label, dictionary entry or sample answer is rendered.
 */
final class InkSheet {
    record Sample(List<String> readings,InkGeometry.Shape outline,InkGeometry.Shape original) {}
    private final int cells,views,columns,cellWidth,cellHeight;
    private final InkGeometry.Shape[] outlines;
    private final InkGeometry.Shape[] originals;
    final Bitmap image;
    private final Canvas canvas;
    private final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);

    InkSheet(int samples) {
        if (samples<1 || samples>20) throw new IllegalArgumentException("Invalid recognition batch");
        cells=samples;
        outlines=new InkGeometry.Shape[samples];
        originals=new InkGeometry.Shape[samples];
        columns=samples==1 ? 1 : Math.min(4,samples);
        views=samples==1 ? 6 : 3;
        cellWidth=samples==1 ? 592 : 352;
        cellHeight=samples==1 ? 142 : 90;
        image=Bitmap.createBitmap(columns*cellWidth,((samples+columns-1)/columns)*views*cellHeight,Bitmap.Config.ARGB_8888);
        canvas=new Canvas(image);
        canvas.drawColor(Color.WHITE);
    }

    static Bitmap decode(byte[] jpeg,int maxSide) {
        if (jpeg==null || jpeg.length==0) return null;
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if (bounds.outWidth<8 || bounds.outHeight<8) return null;
        bounds.inJustDecodeBounds=false;
        bounds.inSampleSize=1;
        while (Math.max(bounds.outWidth,bounds.outHeight)/bounds.inSampleSize>maxSide) bounds.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
    }
    void put(int sample,byte[] ink,byte[] normalized) {
        Bitmap heavy=decode(normalized==null?ink:normalized,1024);
        Bitmap original=normalized==null ? null : decode(ink,1024);
        try {
            Bitmap measure=heavy==null?original:heavy;
            if (measure!=null) outlines[sample]=InkGeometry.fromBitmap(measure);
            if (heavy!=null && original!=null) originals[sample]=InkGeometry.fromBitmap(original);
            if (heavy!=null) render(heavy,sample,original==null?0:1);
            if (original!=null) render(original,sample,heavy==null?0:2);
        } finally {
            if (heavy!=null) heavy.recycle();
            if (original!=null) original.recycle();
        }
    }

    private void render(Bitmap source,int sample,int variant) {
        Rect ink=inkBounds(source);
        if (ink==null) return;
        float aspect=(float)ink.width()/ink.height();
        for (int view=0;view<views;view++) {
            boolean raw=view==2 || view==5;
            if (variant==2&&!raw || variant==1&&raw) continue;
            float height=cellHeight*switch(view) {
                case 1,4 -> .52f;
                case 2 -> .72f;
                default -> .63f;
            };
            // A tall phone pad can make the written word abnormally narrow.
            // Keep an unmodified rendition alongside wider and smaller renditions.
            float wide=switch(view) {
                case 1,5 -> aspect<2.2f?1.45f:1.1f;
                case 3 -> 1.18f;
                case 4 -> .92f;
                default -> 1f;
            };
            float width=height*aspect*wide;
            float maxWidth=cellWidth*.82f;
            if (width>maxWidth) { height*=maxWidth/width; width=maxWidth; }
            float x=(sample%columns+.5f)*cellWidth;
            float y=(sample/columns*views+view+.5f)*cellHeight;
            canvas.drawBitmap(source,ink,new RectF(x-width/2,y-height/2,x+width/2,y+height/2),filter);
        }
    }

    private static Rect inkBounds(Bitmap b) {
        int w=b.getWidth(),h=b.getHeight();
        int[] row=new int[w];
        int left=w,top=h,right=-1,bottom=-1;
        for (int y=0;y<h;y++) {
            b.getPixels(row,0,w,0,y,w,1);
            for (int x=0;x<w;x++) {
                int p=row[x];
                if (Color.alpha(p)<80 || Color.green(p)>175) continue;
                left=Math.min(x,left); top=Math.min(y,top);
                right=Math.max(x,right); bottom=y;
            }
        }
        if (right<=left || bottom<=top) return null;
        return new Rect(Math.max(0,left-2),Math.max(0,top-2),Math.min(w,right+3),Math.min(h,bottom+3));
    }
    List<Sample> collect(Text result) {
        // A detector sometimes joins two neighbouring words into one line.
        // Attribute individual elements by their own boxes, never by list order.
        List<Sample> found=new ArrayList<>();
        for (int i=0;i<cells;i++) found.add(new Sample(new ArrayList<>(),outlines[i],originals[i]));
        Map<Integer,List<Text.Element>> bins=new TreeMap<>();
        for (Text.TextBlock block:result.getTextBlocks()) for (Text.Line line:block.getLines()) {
            for (Text.Element e:line.getElements()) {
                Rect r=e.getBoundingBox();
                if (r==null || r.isEmpty()) continue;
                int col=r.centerX()/cellWidth,row=r.centerY()/cellHeight;
                if (col<0 || row<0 || col>=columns || row>=image.getHeight()/cellHeight) continue;
                if (r.left<col*cellWidth-3 || r.right>(col+1)*cellWidth+3
                        || r.top<row*cellHeight-3 || r.bottom>(row+1)*cellHeight+3) continue;
                bins.computeIfAbsent(row*columns+col,k->new ArrayList<>()).add(e);
            }
        }
        for (var entry:bins.entrySet()) {
            int position=entry.getKey(),col=position%columns,row=position/columns;
            int sample=row/views*columns+col;
            if (sample>=cells) continue;
            List<Text.Element> parts=entry.getValue();
            parts.sort(Comparator.comparingInt(e->e.getBoundingBox().left));
            StringBuilder word=new StringBuilder();
            for (var part:parts) {
                if (word.length()>0) word.append(' ');
                word.append(part.getText());
            }
            String candidate=NoticeDetail.inkWord(word.toString());
            if (!candidate.isEmpty()) found.get(sample).readings().add(candidate);
        }
        return found;
    }
}
