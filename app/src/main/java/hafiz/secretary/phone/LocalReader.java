package hafiz.secretary.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.digitalink.recognition.*;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Offline readers for a single requested field. No document or strokes are written to disk. */
final class LocalReader {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private DigitalInkRecognitionModel model;
    // Owned only by the single reader thread. Keep the printed-text model warm
    // between a photograph and handwriting in the same call.
    private TextRecognizer textReader;
    private volatile int generation;
    private volatile boolean closed;

    void prepareInk(String language) {
        try {
            var id=switch(language) {
                case "en" -> DigitalInkRecognitionModelIdentifier.EN;
                case "hi" -> DigitalInkRecognitionModelIdentifier.HI;
                default -> DigitalInkRecognitionModelIdentifier.MR;
            };
            var required=DigitalInkRecognitionModel.builder(id).build();
            if (required.equals(model)) return;
            model=required;
            RemoteModelManager.getInstance().download(required,new DownloadConditions.Builder().build())
                    .addOnCompleteListener(t -> Log.i("SecretaryFlow","ink_model_ready="+t.isSuccessful()));
        } catch (RuntimeException | LinkageError e) {
            model=null;
            Log.i("SecretaryFlow","ink_model_unavailable");
        }
    }
    private interface Read<T> { T read(int id) throws Exception; }
    private <T> void run(Read<T> read,T fallback,Consumer<T> result,int budgetMs) {
        if (closed) return;
        int id=++generation;
        // The local reader is optional. Never let initialization hold up a network fallback.
        Runnable deadline=() -> deliver(id,fallback,result);
        main.postDelayed(deadline,budgetMs);
        worker.execute(() -> {
            if (id!=generation) return;
            T text=fallback;
            try { text=read.read(id); }
            catch (Exception | LinkageError e) {
                Log.i("SecretaryFlow","local_reader_unavailable type="+e.getClass().getSimpleName());
            }
            T value=text;
            main.post(() -> {
                main.removeCallbacks(deadline);
                deliver(id,value,result);
            });
        });
    }
    private <T> void deliver(int id,T value,Consumer<T> result) {
        if (closed || id!=generation) return;
        generation++;
        result.accept(value);
    }
    void cancel() { generation++; main.removeCallbacksAndMessages(null); }
    void close() {
        if (closed) return;
        closed=true;
        cancel();
        // Queue release behind any in-flight native operation, off the UI thread.
        worker.execute(() -> {
            if (textReader!=null) textReader.close();
            textReader=null;
        });
        worker.shutdown();
    }

    void photo(byte[] jpeg,NoticeDetail.Request field,String draft,Consumer<String> result) {
        run(id -> readImage(jpeg,field,draft,false,6000),"",result,9000);
    }

    static boolean usesStrokes(Ink ink) { return ink!=null && !ink.getStrokes().isEmpty(); }

    void word(Ink ink,byte[] jpeg,Consumer<String> result) {
        word(ink,jpeg,null,result);
    }
    void word(Ink ink,byte[] jpeg,byte[] normalized,Consumer<String> result) {
        readInk(ink,jpeg,normalized,reading -> result.accept(reading.first()));
    }
    void readInk(Ink ink,byte[] jpeg,byte[] normalized,Consumer<InkReading> result) {
        var current=model;
        run(id -> {
            String digital="";
            // Stroke order and the visible image are independent evidence. Even a
            // long sequence can corroborate the image, but cannot override it alone.
            if (current!=null && usesStrokes(ink)) {
                try {
                    if (Tasks.await(RemoteModelManager.getInstance().isModelDownloaded(current),600,TimeUnit.MILLISECONDS)) {
                        var options=DigitalInkRecognizerOptions.builder(current).build();
                        try (DigitalInkRecognizer reader=DigitalInkRecognition.getClient(options)) {
                            var candidates=Tasks.await(reader.recognize(ink),2,TimeUnit.SECONDS).getCandidates();
                            if (!candidates.isEmpty()) digital=NoticeDetail.inkWord(candidates.get(0).getText());
                        }
                    }
                } catch (Exception | LinkageError unavailable) {
                    Log.i("SecretaryFlow","ink_unavailable");
                }
            }
            if (closed || id!=generation) return InkReading.EMPTY;
            long start=android.os.SystemClock.elapsedRealtime();
            byte[] preferred=normalized==null?jpeg:normalized;
            String visual="",original="",smaller="";
            try {
                visual=readImage(preferred,null,"",false,9500);
                // A large glyph, a fine pen or fragmented strokes can lose a
                // vowel mark at one scale. The additional views are local only.
                if (visual.isEmpty() || !visual.equalsIgnoreCase(digital)) {
                    // Use the remaining budget for useful views instead of
                    // assigning a fixed 1.5 s to each cold recognition pass.
                    int remaining=remainingInkMs(start);
                    if (!closed && id==generation && remaining>=1000)
                        smaller=readImage(preferred,null,"",true,remaining);
                    remaining=remainingInkMs(start);
                    if (!closed && id==generation && remaining>=1000 && normalized!=null
                            && (smaller.isEmpty() || !smaller.equalsIgnoreCase(visual)))
                        original=readImage(jpeg,null,"",false,remaining);
                }
            } catch (Exception | LinkageError unavailable) {
                Log.i("SecretaryFlow","ink_optical_unavailable type="+unavailable.getClass().getSimpleName());
            }
            Log.i("SecretaryFlow","ink_optical ms="+(android.os.SystemClock.elapsedRealtime()-start)
                    +" primary="+!visual.isEmpty()+" original="+!original.isEmpty()+" scaled="+!smaller.isEmpty());
            return InkReading.local(visual,digital,original,smaller);
        },InkReading.EMPTY,result,16000);
    }

    static int remainingInkMs(long start) {
        long elapsed=android.os.SystemClock.elapsedRealtime()-start;
        return (int)Math.max(0,12500-Math.max(0,elapsed));
    }

    private String readImage(byte[] jpeg,NoticeDetail.Request field,String draft,boolean small,int timeoutMs) throws Exception {
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if (bounds.outWidth<16 || bounds.outHeight<16) return "";
        bounds.inJustDecodeBounds=false;
        bounds.inSampleSize=1;
        // These are short labelled fields. Keep the full resolution for the document
        // service but bound the pixels processed twice by the on-device check.
        int longest=small?256:field==null?1536:1152;
        while (Math.max(bounds.outWidth,bounds.outHeight)/bounds.inSampleSize>longest) bounds.inSampleSize*=2;
        if (small && bounds.inSampleSize==1) return "";
        if (textReader==null) textReader=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
        TextRecognizer reader=textReader;
        Bitmap image=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if (image==null) return "";
        com.google.android.gms.tasks.Task<Text> reading=null;
        try {
            reading=reader.process(InputImage.fromBitmap(image,0));
            Text original=Tasks.await(reading,timeoutMs,TimeUnit.MILLISECONDS);
            if (field==null) return NoticeDetail.inkWord(original.getText());
            // Only use local OCR directly for a single clearly labelled venue. Keep full
            // documents, ambiguous layouts and names on the document recognition path.
            String first=NoticeDetail.printedVenue(field,draft,original.getText());
            if (first.isEmpty()) return "";
            float angle=0;
            for (var block:original.getTextBlocks()) for (var line:block.getLines()) {
                if (!line.getText().contains(first)) continue;
                angle=line.getAngle();
            }
            if (!Float.isFinite(angle) || Math.abs(angle)>20) return "";
            Matrix matrix=new Matrix();
            matrix.setRotate(-angle);
            matrix.postScale(.82f,.82f);
            Bitmap straight=Bitmap.createBitmap(image,0,0,image.getWidth(),image.getHeight(),matrix,true);
            com.google.android.gms.tasks.Task<Text> verifying=null;
            try {
                verifying=reader.process(InputImage.fromBitmap(straight,0));
                Text second=Tasks.await(verifying,2,TimeUnit.SECONDS);
                String checked=NoticeDetail.printedVenue(field,draft,second.getText());
                return first.equals(checked) ? original.getText() : "";
            } finally { if (straight!=image) releaseAfterReading(straight,verifying); }
        } finally { releaseAfterReading(image,reading); }
    }
    private static void releaseAfterReading(Bitmap image,com.google.android.gms.tasks.Task<Text> reading) {
        // Tasks.await timing out doesn't cancel a native reader that still uses the pixels.
        if (reading==null || reading.isComplete()) image.recycle();
        else reading.addOnCompleteListener(Runnable::run,t -> image.recycle());
    }
}
