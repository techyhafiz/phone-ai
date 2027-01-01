package hafiz.secretary.phone;

import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.*;
import org.junit.Test;
import static androidx.test.platform.app.InstrumentationRegistry.*;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Network-free, aggregate-only diagnostics. Expected labels never enter the readers. */
public final class ReaderCorpusTest {
    private static byte[] blob(DataInputStream in) throws IOException {
        int size=in.readInt();
        if (size<1 || size>5_000_000) throw new IOException("Invalid test sample");
        byte[] b=new byte[size];
        in.readFully(b);
        return b;
    }
    private static String clean(String text) {
        return Normalizer.normalize(text.trim(),Normalizer.Form.NFC).replace("\u200d","").replace("\u200c","");
    }
    @Test public void imageAndNameAudio() throws Exception {
        assumeTrue("true".equals(getArguments().getString("readerCorpus")));
        var inst=getInstrumentation();
        var reader=new LocalReader();
        int exact=0,nonempty=0,acquired=0,observed=0,quietErrors=0;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(new ParcelFileDescriptor.AutoCloseInputStream(
                inst.getUiAutomation().executeShellCommand("cat /data/local/tmp/phoneai-live50/readers.bin"))))) {
            for (int batch=0;batch<25;batch++) {
                var target=new ArrayList<String>();
                var pictures=new ArrayList<byte[]>();
                for (int i=0;i<20;i++) {
                    target.add(clean(new String(blob(in),StandardCharsets.UTF_8)));
                    pictures.add(blob(in));
                }
                CompletableFuture<List<String>> ready=new CompletableFuture<>();
                inst.runOnMainSync(()->reader.readBatch(pictures,ready::complete));
                List<String> out=ready.get(60,TimeUnit.SECONDS);
                assertEquals(20,out.size());
                for (int i=0;i<20;i++) {
                    String seen=clean(out.get(i));
                    if (!seen.isEmpty()) nonempty++;
                    if (!seen.isEmpty() && seen.equals(target.get(i))) exact++;
                }
                Log.i("SecretaryLive50","corpus_image_done="+(20*(batch+1))+" exact="+exact+" nonempty="+nonempty);
            }
            for(int n=0;n<500;n++) {
                String label=clean(new String(blob(in),StandardCharsets.UTF_8));
                assertFalse(label.isEmpty());
                byte[] pcm=blob(in);
                var answer=new ShortAnswer();
                var level=new SpeechLevel();
                var boundary=new SpeechBoundary();
                boolean ended=false,began=false;
                for(int i=0;i<pcm.length;i+=3200) {
                    byte[] frame=level.adjust(Arrays.copyOfRange(pcm,i,i+3200));
                    if (boundary.observe(frame)==SpeechBoundary.Event.START) began=true;
                    if (!ended && answer.append(frame,800)) {
                        ended=true;
                        byte[] clip=answer.wav();
                        if (clip!=null) {
                            assertTrue(clip.length>=44 && clip[0]=='R');
                            acquired++;
                        }
                    }
                }
                if (began) observed++;
                answer.clear();
                for(int i=0;i<12;i++) if(answer.append(new byte[3200],800)) quietErrors++;
            }
            assertEquals(-1,in.read());
            Log.i("SecretaryLive50","corpus_audio_done=500 started="+observed+" wav="+acquired+" silence_errors="+quietErrors);
            assertEquals(0,quietErrors);
            assertTrue("No fixture was processed",acquired>0 && nonempty>0);
        } finally { inst.runOnMainSync(reader::close); }
    }
}
