package hafiz.secretary.phone;

import android.content.Context;
import android.graphics.*;
import android.text.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

// Java port of the supplied Letterhead PdfGenerationService, in 72 dpi print points.
final class Letterhead {
    static final float BODY_FONT_SIZE = 12f;
    private static final int PAGE_W = 612, PAGE_H = 792;
    // Render at 3x (216 DPI: 1836x2376) onto an opaque white ARGB_8888 canvas and embed as standard
    // PDF 1.4 /DeviceRGB /DCTDecode images. This completely avoids Android 15/16 Skia PdfDocument
    // /Type3 variable-font subsetting corruption and /ICCBased + /SMask black-box defects in
    // Google Drive PDF Viewer and WhatsApp previews while keeping files compact (~200 KB/page).
    private static final int RENDER_SCALE = 3;
    private static final int ORANGE = 0xffe94625;
    private static Paint type(float size, int color, boolean bold, Paint.Align align) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL));
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        return p;
    }
    private static void header(Canvas c, Bitmap logo, String reference, String date) {
        c.drawBitmap(logo, null, new RectF(90,72,154,136), new Paint(Paint.FILTER_BITMAP_FLAG));
        Paint title = type(15.5f, ORANGE, true, Paint.Align.CENTER);
        title.setTextScaleX(Math.min(1f, 353f / title.measureText(SecretaryStore.SOCIETY)));
        c.drawText(SecretaryStore.SOCIETY,345.5f,90,title);
        c.drawText("सर्व्हे नं. २५७ अ/३ अ ब क ड, भोरी पडळ, हडपसर, पुणे - ४११ ०१३.",345.5f,110,
                type(9, ORANGE, true, Paint.Align.CENTER));
        c.drawText("Reg. No.: PNA / PNA (2), HSG (TC) 3786 / 97-98 Date : 16-5-1997",345.5f,128,
                type(8.5f, ORANGE, true, Paint.Align.CENTER));
        Paint label = type(10, ORANGE, true, Paint.Align.LEFT);
        label.setStrokeWidth(2);
        c.drawLine(90,144,522,144,label);
        if (!reference.isEmpty()) c.drawText("संदर्भ क्रमांक: " + reference,90,162,label);
        label.setTextAlign(Paint.Align.RIGHT);
        c.drawText("दिनांक: " + date,522,162,label);
    }
    private static void sign(Canvas c, Bitmap ink, float y) {
        float scale = Math.min(126f/ink.getWidth(), 52f/ink.getHeight());
        float half = ink.getWidth()*scale/2;
        float h = ink.getHeight()*scale;
        c.drawBitmap(ink, null, new RectF(446-half, y, 446+half, y+h), new Paint(Paint.FILTER_BITMAP_FLAG));
        c.drawText("सचिव",446,y+h+16,type(BODY_FONT_SIZE,Color.BLACK,true,Paint.Align.CENTER));
        c.drawText(SecretaryStore.SIGNER,446,y+h+32,type(BODY_FONT_SIZE,Color.BLACK,false,Paint.Align.CENTER));
    }

    final List<List<String>> pages = new ArrayList<>();
    private final Bitmap logo, signature;
    private final int number;
    private final String date;
    final String reference;
    private final TextPaint text = new TextPaint(type(BODY_FONT_SIZE, Color.BLACK, false, Paint.Align.LEFT));

    Letterhead(Context context, int number, String date, String body, boolean signed) throws IOException {
        this(context, number, date, body, signed, "");
    }
    Letterhead(Context context, int number, String date, String body, boolean signed, String reference) throws IOException {
        this.number=number;
        this.date=date;
        this.reference=reference == null ? "" : reference.trim();
        logo = BitmapFactory.decodeResource(context.getResources(), R.drawable.society_logo);
        signature = signed ? SecretaryStore.loadInk(context) : null;
        if (logo == null || (signed && signature == null)) throw new IOException("Artwork unavailable");
        List<String> pageLines = new ArrayList<>();
        pages.add(pageLines);
        for (String paragraph : body.trim().split("\\n+")) {
            String p = paragraph.trim();
            if (p.isEmpty()) continue;
            StaticLayout layout = StaticLayout.Builder.obtain(p, 0, p.length(), text, 432).build();
            if (!pageLines.isEmpty() && pageLines.size() < 27) pageLines.add("");
            for (int i=0; i<layout.getLineCount(); i++) {
                if (pageLines.size() >= 29) { pageLines = new ArrayList<>(); pages.add(pageLines); }
                pageLines.add(p.substring(layout.getLineStart(i), layout.getLineEnd(i)).trim());
            }
        }
        if (signed && pageLines.size() > 23) {
            int start = pageLines.size()-2;
            while (start > 0 && !pageLines.get(start-1).isEmpty() && pageLines.size()-start < 8) start--;
            List<String> tail = pageLines.subList(start, pageLines.size());
            pages.add(new ArrayList<>(tail));
            tail.clear();
        }
    }

    void drawPage(Canvas c, int index) {
        header(c, logo, reference, date);
        float y = 195;
        for (String line : pages.get(index)) {
            if (!line.isEmpty()) c.drawText(line,90,y,text);
            y += line.isEmpty() ? 13.5f : 17.5f;
        }
        if (signature!=null && index == pages.size()-1) sign(c, signature, y+8);
        c.drawText("दिनांक: " + date,90,747,type(9,Color.GRAY,false,Paint.Align.LEFT));
        c.drawText("Page " + (index+1) + " of " + pages.size(),522,747,type(9,Color.GRAY,false,Paint.Align.RIGHT));
    }

    void write(File out) throws IOException {
        try (OutputStream stream=new FileOutputStream(out)) { write(stream); }
    }

    void write(OutputStream stream) throws IOException {
        List<byte[]> jpegs = new ArrayList<>(pages.size());
        int imgW = PAGE_W * RENDER_SCALE, imgH = PAGE_H * RENDER_SCALE;
        for (int i = 0; i < pages.size(); i++) {
            Bitmap page = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
            try {
                page.eraseColor(Color.WHITE);
                Canvas canvas = new Canvas(page);
                canvas.scale(RENDER_SCALE, RENDER_SCALE);
                drawPage(canvas, i);
                ByteArrayOutputStream jpeg = new ByteArrayOutputStream(65536);
                if (!page.compress(Bitmap.CompressFormat.JPEG, 92, jpeg))
                    throw new IOException("Could not encode notice page");
                jpegs.add(jpeg.toByteArray());
            } finally {
                page.recycle();
            }
        }
        writePdf14(stream, jpegs, imgW, imgH);
    }

    private static void writePdf14(OutputStream out, List<byte[]> jpegs, int imgW, int imgH) throws IOException {
        int count = jpegs.size();
        // Object layout: 1=Catalog, 2=Pages, then per page i (0..count-1):
        //   imgObj = 3 + i*3, contentObj = 4 + i*3, pageObj = 5 + i*3
        int totalObjs = 2 + count * 3;
        long[] offsets = new long[totalObjs + 1];
        CountingStream pdf = new CountingStream(out);
        pdf.ascii("%PDF-1.4\n");
        pdf.raw(new byte[]{'%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});

        offsets[1] = pdf.pos;
        pdf.ascii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) kids.append(' ');
            kids.append(5 + i * 3).append(" 0 R");
        }
        offsets[2] = pdf.pos;
        pdf.ascii("2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + count + " >>\nendobj\n");

        byte[] content = ("q\n" + PAGE_W + " 0 0 " + PAGE_H + " 0 0 cm\n/Im0 Do\nQ\n").getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < count; i++) {
            int imgObj = 3 + i * 3;
            int contentObj = 4 + i * 3;
            int pageObj = 5 + i * 3;
            byte[] jpeg = jpegs.get(i);

            offsets[imgObj] = pdf.pos;
            pdf.ascii(imgObj + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + imgW + " /Height " + imgH
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg.length
                    + " >>\nstream\n");
            pdf.raw(jpeg);
            pdf.ascii("\nendstream\nendobj\n");

            offsets[contentObj] = pdf.pos;
            pdf.ascii(contentObj + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            pdf.raw(content);
            pdf.ascii("endstream\nendobj\n");

            offsets[pageObj] = pdf.pos;
            pdf.ascii(pageObj + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_W + " " + PAGE_H
                    + "] /Resources << /XObject << /Im0 " + imgObj + " 0 R >> >> /Contents " + contentObj
                    + " 0 R >>\nendobj\n");
        }

        long xrefPos = pdf.pos;
        pdf.ascii("xref\n0 " + (totalObjs + 1) + "\n0000000000 65535 f \n");
        for (int id = 1; id <= totalObjs; id++) {
            pdf.ascii(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", offsets[id]));
        }
        pdf.ascii("trailer\n<< /Size " + (totalObjs + 1) + " /Root 1 0 R >>\nstartxref\n" + xrefPos + "\n%%EOF\n");
        out.flush();
    }

    private static final class CountingStream {
        private final OutputStream out;
        long pos;
        CountingStream(OutputStream out) { this.out = out; }
        void ascii(String s) throws IOException { raw(s.getBytes(StandardCharsets.US_ASCII)); }
        void raw(byte[] b) throws IOException { out.write(b); pos += b.length; }
    }
}
