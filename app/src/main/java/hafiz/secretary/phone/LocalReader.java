package hafiz.secretary.phone;

import android.graphics.Bitmap;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
        run(id -> {
            long expires=android.os.SystemClock.elapsedRealtime()+9800;
            Bitmap source=InkSheet.decode(jpeg,1536);
            if (source==null) return "";
            com.google.android.gms.tasks.Task<Text> full=null;
            try {
                VenueSheet views=new VenueSheet(source);
                List<String> bands;
                com.google.android.gms.tasks.Task<Text> reading=null;
                try {
                    if (closed || generation!=id) return "";
                    reading=textReader().process(InputImage.fromBitmap(views.image,0));
                    bands=views.readings(Tasks.await(reading,Math.max(1,expires-android.os.SystemClock.elapsedRealtime()),
                            TimeUnit.MILLISECONDS));
                } finally { releaseAfterReading(views.image,reading); }
                String match=VenueSheet.agreed(field,draft,bands);
                long remaining=expires-android.os.SystemClock.elapsedRealtime();
                if (!match.isEmpty() || closed || generation!=id || remaining<900) return match;
                // A smaller copy can lose a vowel sign. The full image may
                // support another reading but cannot override disagreement.
                full=textReader().process(InputImage.fromBitmap(source,0));
                bands.add(Tasks.await(full,remaining,TimeUnit.MILLISECONDS).getText());
                String checked=VenueSheet.agreed(field,draft,bands);
                Log.i("SecretaryFlow","photo_full_resolution match="+!checked.isEmpty());
                return checked;
            } finally { releaseAfterReading(source,full); }
        },"",result,11000);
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
            List<String> digital=new ArrayList<>();
            // Stroke order and the visible image are independent evidence. Even a
            // long sequence can corroborate the image, but cannot override it alone.
            if (current!=null && usesStrokes(ink)) {
                try {
                    if (Tasks.await(RemoteModelManager.getInstance().isModelDownloaded(current),600,TimeUnit.MILLISECONDS)) {
                        var options=DigitalInkRecognizerOptions.builder(current).build();
                        try (DigitalInkRecognizer reader=DigitalInkRecognition.getClient(options)) {
                            var candidates=Tasks.await(reader.recognize(ink),2,TimeUnit.SECONDS).getCandidates();
                            for (int index=0;index<Math.min(4,candidates.size());index++) {
                                String option=NoticeDetail.inkWord(candidates.get(index).getText());
                                if (!option.isEmpty() && !digital.contains(option)) digital.add(option);
                            }
                        }
                    }
                } catch (Exception | LinkageError unavailable) {
                    Log.i("SecretaryFlow","ink_unavailable");
                }
            }
            if (closed || id!=generation) return InkReading.EMPTY;
            long start=android.os.SystemClock.elapsedRealtime();
            byte[] preferred=normalized==null?jpeg:normalized;
            List<String> optical=new ArrayList<>();
            InkGeometry.Shape shape=null,original=null;
            try {
                var sample=sheet(Collections.singletonList(jpeg),normalized,9500).get(0);
                shape=sample.outline();
                original=sample.original();
                optical.addAll(sample.readings());
                int remaining=remainingInkMs(start);
                if (!closed && id==generation && remaining>=1000 && optical.size()<2) {
                    String single=readImage(preferred,remaining);
                    if (!single.isEmpty()) optical.add(single);
                }
            } catch (Exception | LinkageError unavailable) {
                Log.i("SecretaryFlow","ink_optical_unavailable type="+unavailable.getClass().getSimpleName());
            }
            if (closed || id!=generation) return InkReading.EMPTY;
            InkReading ranked=InkReading.rank(optical,digital);
            InkReading verified=verify(shape,original,ranked,optical,start+12500);
            Log.i("SecretaryFlow","ink_optical ms="+(android.os.SystemClock.elapsedRealtime()-start)
                    +" views="+optical.size()+" pen_candidates="+digital.size()
                    +" shape_available="+(shape!=null)+" shape_changed="+!verified.equals(ranked));
            return verified;
        },InkReading.EMPTY,result,16000);
    }

    /** Optical-only batch for evaluating independent word images. No vocabulary or labels. */
    void readBatch(List<byte[]> encodedWords,Consumer<List<String>> done) {
        if (encodedWords.isEmpty() || encodedWords.size()>20) throw new IllegalArgumentException("Expected 1–20 words");
        List<byte[]> batch=new ArrayList<>(encodedWords);
        run(id -> {
            long deadline=android.os.SystemClock.elapsedRealtime()+29000;
            List<String> answers=new ArrayList<>();
            for (var sample:sheet(batch,null,28000)) {
                if (closed || id!=generation) break;
                InkReading ranked=InkReading.rank(sample.readings(),Collections.emptyList());
                answers.add(verify(sample.outline(),sample.original(),ranked,sample.readings(),deadline).first());
            }
            return answers;
        },Collections.nCopies(batch.size(),""),done,30000);
    }
    private TextRecognizer textReader() {
        if (textReader==null) textReader=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
        return textReader;
    }
    private static InkReading verify(InkGeometry.Shape shape,InkGeometry.Shape original,InkReading prior,List<String> optical,long deadline) {
        try {
            long limit=Math.min(deadline,android.os.SystemClock.elapsedRealtime()+450);
            return InkGeometry.verify(shape,original,prior,optical,limit);
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("SecretaryFlow","ink_geometry_unavailable type="+unavailable.getClass().getSimpleName());
            return prior;
        }
    }
    private List<InkSheet.Sample> sheet(List<byte[]> words,byte[] normalized,int timeoutMs) throws Exception {
        InkSheet sheet=new InkSheet(words.size());
        com.google.android.gms.tasks.Task<Text> request=null;
        try {
            for (int i=0;i<words.size();i++) sheet.put(i,words.get(i),normalized);
            request=textReader().process(InputImage.fromBitmap(sheet.image,0));
            return sheet.collect(Tasks.await(request,timeoutMs,TimeUnit.MILLISECONDS));
        } finally { releaseAfterReading(sheet.image,request); }
    }

    static int remainingInkMs(long start) {
        long elapsed=android.os.SystemClock.elapsedRealtime()-start;
        return (int)Math.max(0,12500-Math.max(0,elapsed));
    }

    private String readImage(byte[] jpeg,int timeoutMs) throws Exception {
        Bitmap image=InkSheet.decode(jpeg,1536);
        if (image==null) return "";
        com.google.android.gms.tasks.Task<Text> reading=null;
        try {
            reading=textReader().process(InputImage.fromBitmap(image,0));
            Text original=Tasks.await(reading,timeoutMs,TimeUnit.MILLISECONDS);
            return NoticeDetail.inkWord(original.getText());
        } finally { releaseAfterReading(image,reading); }
    }
    private static void releaseAfterReading(Bitmap image,com.google.android.gms.tasks.Task<Text> reading) {
        // Tasks.await timing out doesn't cancel a native reader that still uses the pixels.
        if (reading==null || reading.isComplete()) image.recycle();
        else reading.addOnCompleteListener(Runnable::run,t -> image.recycle());
    }
}
