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
    private <T> void run(java.util.concurrent.Callable<T> read,T fallback,Consumer<T> result) {
        if (closed) return;
        int id=++generation;
        // The local reader is optional. Never let initialization hold up a network fallback.
        Runnable deadline=() -> deliver(id,fallback,result);
        main.postDelayed(deadline,9000);
        worker.execute(() -> {
            if (id!=generation) return;
            T text=fallback;
            try { text=read.call(); }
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
    void close() { closed=true; cancel(); worker.shutdownNow(); }

    void photo(byte[] jpeg,NoticeDetail.Request field,String draft,Consumer<String> result) {
        run(() -> readImage(jpeg,field,draft),"",result);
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
        run(() -> {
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
            String visual="";
            try {
                visual=readImage(normalized==null?jpeg:normalized,null,"");
                if (normalized!=null && visual.isEmpty()) visual=readImage(jpeg,null,"");
            } catch (Exception | LinkageError unavailable) {
                Log.i("SecretaryFlow","ink_optical_unavailable");
            }
            return InkReading.local(visual,digital);
        },InkReading.EMPTY,result);
    }

    private static String readImage(byte[] jpeg,NoticeDetail.Request field,String draft) throws Exception {
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if (bounds.outWidth<16 || bounds.outHeight<16) return "";
        bounds.inJustDecodeBounds=false;
        bounds.inSampleSize=1;
        // These are short labelled fields. Keep the full resolution for the document
        // service but bound the pixels processed twice by the on-device check.
        int longest=field==null?1536:1152;
        while (Math.max(bounds.outWidth,bounds.outHeight)/bounds.inSampleSize>longest) bounds.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if (image==null) return "";
        com.google.android.gms.tasks.Task<Text> reading=null;
        try (TextRecognizer reader=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build())) {
            reading=reader.process(InputImage.fromBitmap(image,0));
            Text original=Tasks.await(reading,6,TimeUnit.SECONDS);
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
