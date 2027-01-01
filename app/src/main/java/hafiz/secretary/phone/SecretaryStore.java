package hafiz.secretary.phone;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.provider.CallLog;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

final class SecretaryStore {
    static final ExecutorService STORAGE_IO = Executors.newSingleThreadExecutor();
    static final ExecutorService STORAGE_READ = Executors.newFixedThreadPool(2);
    static final Directory.Entry ASSISTANT = new Directory.Entry(-10, "Secretary Personal AI", "", "Personal AI", true);
    static final String SOCIETY = "सिध्दीविनायक पार्क सहकारी गृहरचना संस्था मर्यादित";
    static final String SIGNER = "जी. ए. गोलांदाज";
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final String ALIAS = "secretary.device.key";
    private static final Object KEY_LOCK = new Object();
    private static final Object EXPORT_LOCK = new Object();

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("secretary", Context.MODE_PRIVATE);
    }
    static boolean hasKey(Context c) { return prefs(c).contains("sealed"); }

    private static SecretKey deviceKey() throws Exception { return deviceKey(ALIAS,true); }
    static SecretKey deviceKey(String alias,boolean create) throws Exception {
        synchronized (KEY_LOCK) { return getOrCreateKey(alias,create); }
    }
    private static SecretKey getOrCreateKey(String alias,boolean create) throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (keys.containsAlias(alias)) return (SecretKey) keys.getKey(alias, null);
        if (!create) throw new IOException("Device key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    static void setKey(Context c, String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deviceKey());
        byte[] enc = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit().putString("sealed", Base64.encodeToString(enc, Base64.NO_WRAP))
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)).apply();
        ReaderAvailability.keyChanged();
    }

    static String key(Context c) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deviceKey(), new GCMParameterSpec(128,
                Base64.decode(prefs(c).getString("iv", ""), Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(prefs(c).getString("sealed", ""), Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    static synchronized void log(Context c, long time, long seconds) {
        SharedPreferences p = prefs(c);
        StringBuilder lines = new StringBuilder(time + "," + seconds);
        int count = 1;
        for (String s : p.getString("calls", "").split(";")) {
            if (s.isEmpty() || s.startsWith(time + ",")) continue;
            if (++count > 500) break;
            lines.append(';').append(s);
        }
        p.edit().putString("calls", lines.toString()).apply();
    }
    static List<Directory.Recent> calls(Context c) {
        List<Directory.Recent> out = new ArrayList<>();
        for (String s : prefs(c).getString("calls", "").split(";")) {
            String[] cols = s.split(",");
            if (cols.length != 2) continue;
            try {
                long time=Long.parseLong(cols[0]), seconds=Long.parseLong(cols[1]);
                if (time>0 && seconds>=0)
                    out.add(new Directory.Recent(ASSISTANT,time,seconds,CallLog.Calls.OUTGOING_TYPE,-time));
            } catch (NumberFormatException ignored) { /* Recover the remaining history rows. */ }
        }
        return out;
    }

    static File ink(Context c) { return new File(c.getFilesDir(), "signature.enc"); }
    static File legacyInk(Context c) { return new File(c.getFilesDir(), "signature.png"); }
    static synchronized boolean migrateInk(Context c) {
        File old=legacyInk(c);
        if (!old.isFile()) return true;
        try {
            if (!ink(c).exists()) {
                byte[] original=Files.readAllBytes(old.toPath());
                try { SignatureVault.write(ink(c),original); }
                finally { Arrays.fill(original,(byte)0); }
            }
            // Also handle a process exit between the encrypted write and removal.
            Bitmap check=loadInk(c);
            if (check==null) return false;
            check.recycle();
            return old.delete();
        } catch (IOException | RuntimeException e) { return false; }
    }
    static Bitmap loadInk(Context c) {
        try {
            byte[] png=SignatureVault.read(ink(c));
            try { return BitmapFactory.decodeByteArray(png,0,png.length); }
            finally { Arrays.fill(png,(byte)0); }
        } catch (IOException | RuntimeException unavailable) { return null; }
    }
    // A pending phone prompt is valid only for the ink that existed when it opened.
    private static volatile long inkVersion;
    static long inkVersion() { return inkVersion; }
    static synchronized boolean deleteInk(Context c) {
        File old=legacyInk(c);
        if (old.exists() && !old.delete()) return false;
        File file=ink(c);
        if (file.exists() && !file.delete()) return false;
        SignatureVault.removeKey();
        inkVersion++;
        return true;
    }
    static synchronized void saveInk(Context c, Bitmap signature) throws IOException {
        ByteArrayOutputStream stream=new ByteArrayOutputStream();
        if (!signature.compress(Bitmap.CompressFormat.PNG,100,stream)) throw new IOException();
        byte[] png=stream.toByteArray();
        try { SignatureVault.write(ink(c),png); }
        finally { Arrays.fill(png,(byte)0); }
        inkVersion++;
        File old=legacyInk(c);
        if (old.exists() && !old.delete()) throw new IOException("Old signature cleanup failed");
    }

    /** Clean, remove opaque white background if present, crop and bound an uploaded PNG signature. */
    static Bitmap prepareSignaturePng(Bitmap raw) throws IOException {
        if (raw==null || raw.getWidth()<10 || raw.getHeight()<4) throw new IOException("Empty signature image");
        int w=raw.getWidth(), h=raw.getHeight();
        Bitmap src=raw.getConfig()==Bitmap.Config.ARGB_8888 ? raw : raw.copy(Bitmap.Config.ARGB_8888,false);
        if (src==null) throw new IOException("Unreadable signature image");
        int[] pixels=new int[w*h];
        src.getPixels(pixels,0,w,0,0,w,h);
        if (src!=raw) src.recycle();
        // Check if the image has an opaque light/white background (e.g., scanned/white-canvas PNG).
        int transparent=0;
        for (int p:pixels) if ((p>>>24)<240) transparent++;
        boolean removeWhite=transparent < (pixels.length/20) && isWhiteEdge(pixels,w,h);
        int minX=w, minY=h, maxX=-1, maxY=-1;
        for (int y=0;y<h;y++) {
            int row=y*w;
            for (int x=0;x<w;x++) {
                int p=pixels[row+x];
                int a=(p>>>24)&255, r=(p>>>16)&255, g=(p>>>8)&255, b=p&255;
                if (removeWhite) {
                    int lum=(r*77 + g*150 + b*29)>>>8;
                    if (lum>=240 && Math.max(Math.max(r,g),b)-Math.min(Math.min(r,g),b)<22) {
                        a=0;
                    } else if (lum>210 && Math.max(Math.max(r,g),b)-Math.min(Math.min(r,g),b)<26) {
                        a=Math.min(a,(240-lum)*255/30);
                    }
                    pixels[row+x]=(a<<24)|(r<<16)|(g<<8)|b;
                }
                if (a>=24) {
                    if (x<minX) minX=x;
                    if (x>maxX) maxX=x;
                    if (y<minY) minY=y;
                    if (y>maxY) maxY=y;
                }
            }
        }
        if (maxX-minX+1<10 || maxY-minY+1<4) throw new IOException("No visible signature found in PNG");
        int cropW=maxX-minX+1, cropH=maxY-minY+1;
        int pad=12;
        Bitmap cropped=Bitmap.createBitmap(cropW+pad*2,cropH+pad*2,Bitmap.Config.ARGB_8888);
        cropped.setPixels(pixels,minY*w+minX,w,pad,pad,cropW,cropH);
        int outW=cropped.getWidth(), outH=cropped.getHeight();
        if (outW<=900 && outH<=360) return cropped;
        float scale=Math.min(900f/outW,360f/outH);
        Bitmap scaled=Bitmap.createScaledBitmap(cropped,Math.max(10,Math.round(outW*scale)),
                Math.max(4,Math.round(outH*scale)),true);
        if (scaled!=cropped) cropped.recycle();
        return scaled;
    }
    private static boolean isWhiteEdge(int[] pixels,int w,int h) {
        int[][] pts={{0,0},{w-1,0},{0,h-1},{w-1,h-1},{w/2,0},{w/2,h-1}};
        int white=0;
        for (int[] pt:pts) {
            int p=pixels[pt[1]*w+pt[0]];
            int r=(p>>>16)&255, g=(p>>>8)&255, b=p&255;
            if (((p>>>24)&255)>=240 && r>=230 && g>=230 && b>=230) white++;
        }
        return white>=4;
    }

    static File pdf(Context c,int n) {
        return new File(new File(c.getFilesDir(),"notices"),"Digital-"+n+".enc");
    }
    static File oldPdf(Context c,int n) {
        return new File(new File(c.getFilesDir(),"notices"),"Digital-"+n+".pdf");
    }
    static final int MAX_NUMBER=99999999;
    static int last(Context c) { return prefs(c).getInt("last",0); }
    static int next(Context c) { return Math.max(last(c)+1,prefs(c).getInt("next",1)); }
    static synchronized boolean setNext(Context c,int n) {
        return n>last(c) && n<=MAX_NUMBER && !pdf(c,n).exists() && !oldPdf(c,n).exists()
                && prefs(c).edit().putInt("next",n).commit();
    }
    static boolean exists(Context c,int n) {
        SharedPreferences p=prefs(c);
        return n>0 && n<=last(c) && (p.contains("notice"+n) || p.contains("body"+n));
    }
    static List<Integer> numbers(Context c) {
        SortedSet<Integer> ids=new TreeSet<>(Collections.reverseOrder());
        int last=last(c);
        for (String key:prefs(c).getAll().keySet()) {
            if (!key.matches("(notice|body)[1-9][0-9]{0,7}")) continue;
            int n=Integer.parseInt(key.substring(key.startsWith("body")?4:6));
            if (n<=last) ids.add(n);
        }
        return new ArrayList<>(ids);
    }
    private static String sealRecord(int n,String text,String date,boolean signed) throws IOException {
        return sealRecord(n,text,date,signed,"");
    }
    private static String sealRecord(int n,String text,String date,boolean signed,String reference) throws IOException {
        String ref=reference == null ? "" : reference.trim();
        return NoticeVault.seal("notice"+n,SecretaryPrompt.obj("text",text,"date",date,"signed",signed,"reference",ref).toString());
    }
    static JSONObject record(Context c,int n) {
        SharedPreferences p=prefs(c);
        String name="notice"+n;
        if (!p.contains(name) && p.contains("body"+n))
            return SecretaryPrompt.obj("text",p.getString("body"+n,""),"date",p.getString("date"+n,""),"signed",p.getBoolean("signed"+n,false));
        try { return new JSONObject(NoticeVault.read(name,p.getString(name,""))); }
        catch (IOException | JSONException e) { return new JSONObject(); }
    }
    static boolean signed(Context c,int n) { return record(c,n).optBoolean("signed"); }
    static String draft(Context c) {
        SharedPreferences p=prefs(c);
        if (!p.contains("privateDraft")) return p.getString("draft","");
        try { return NoticeVault.read("draft",p.getString("privateDraft","")); }
        catch (IOException ex) { return ""; }
    }
    static boolean draftLocked(Context c) { return prefs(c).contains("privateDraft") && draft(c).isEmpty(); }
    record DraftVersion(String sealed,String legacy,String checks,String reference) {}
    static synchronized DraftVersion draftVersion(Context context) {
        SharedPreferences p=prefs(context);
        return new DraftVersion(p.getString("privateDraft",null),p.getString("draft",null),
                p.getString("draftChecks",null),p.getString("draftReference",null));
    }
    static synchronized boolean draft(Context c,String text) {
        return draft(c,text,"");
    }
    static String draftChecks(Context c) {
        SharedPreferences p=prefs(c);
        if (!p.contains("draftChecks")) return "";
        try { return NoticeVault.read("draftChecks",p.getString("draftChecks","")); }
        catch (IOException unavailable) { return "unavailable"; }
    }
    static String draftReference(Context c) {
        SharedPreferences p=prefs(c);
        if (!p.contains("draftReference")) return "";
        try { return NoticeVault.read("draftReference",p.getString("draftReference","")); }
        catch (IOException ex) { return ""; }
    }
    static synchronized boolean draftReference(Context c,String reference) {
        if (draftLocked(c)) return false;
        String clean=reference == null ? "" : reference.trim();
        try {
            SharedPreferences.Editor edit=prefs(c).edit();
            if (clean.isEmpty()) edit.remove("draftReference");
            else edit.putString("draftReference",NoticeVault.seal("draftReference",clean));
            return edit.commit();
        } catch (IOException ex) { return false; }
    }
    static synchronized boolean draft(Context c,String text,String checks) {
        if (draftLocked(c)) return false;
        try {
            SharedPreferences.Editor edit=prefs(c).edit().remove("draft");
            if (text.isEmpty() || checks.isEmpty()) edit.remove("draftChecks");
            else edit.putString("draftChecks",NoticeVault.seal("draftChecks",checks));
            if (text.isEmpty()) edit.remove("privateDraft").remove("draftReference");
            else edit.putString("privateDraft",NoticeVault.seal("draft",text));
            return edit.commit();
        } catch (IOException ex) { return false; }
    }
    static final class ParkedDraft {
        final String id, text, checks, reference;
        final long time;
        ParkedDraft(String id,String text,String checks,String reference,long time) {
            this.id=id; this.text=text; this.checks=checks; this.reference=reference; this.time=time;
        }
    }
    private static final String PARKED="parkedDraft_";
    private static ParkedDraft parkedDraft(Context c,String id) throws IOException, JSONException {
        String field=PARKED+id;
        JSONObject value=new JSONObject(NoticeVault.read(field,prefs(c).getString(field,"")));
        return new ParkedDraft(id,value.getString("text"),value.getString("checks"),value.optString("reference",""),value.getLong("time"));
    }
    static List<ParkedDraft> parked(Context c) {
        List<ParkedDraft> result=new ArrayList<>();
        for (String field:prefs(c).getAll().keySet()) if (field.startsWith(PARKED)) {
            try { result.add(parkedDraft(c,field.substring(PARKED.length()))); }
            catch (IOException | JSONException ignored) {}
        }
        result.sort(Comparator.comparingLong((ParkedDraft d)->d.time).reversed());
        return result;
    }
    // Swap the working draft and the parked copy in one preferences transaction.
    static synchronized boolean switchDraft(Context c,String parkedId,Integer templateNumber) {
        if (draftLocked(c)) return false;
        SharedPreferences p=prefs(c);
        try {
            String restored="", restoredChecks="", restoredRef="";
            if (parkedId!=null) {
                if (!parkedId.matches("[0-9a-f-]{36}") || !p.contains(PARKED+parkedId)) return false;
                ParkedDraft existing=parkedDraft(c,parkedId);
                restored=existing.text;
                restoredChecks=existing.checks;
                restoredRef=existing.reference;
            } else if (templateNumber!=null) {
                restored=record(c,templateNumber).optString("text");
                if (restored.isEmpty()) return false;
            }
            SharedPreferences.Editor change=p.edit().remove("draft").remove("privateDraft").remove("draftChecks").remove("draftReference");
            String working=draft(c);
            if (!working.isEmpty()) {
                String field=PARKED+UUID.randomUUID();
                String archived=SecretaryPrompt.obj("text",working,"checks",draftChecks(c),"reference",draftReference(c),"time",System.currentTimeMillis()).toString();
                change.putString(field,NoticeVault.seal(field,archived));
            }
            if (parkedId!=null) change.remove(PARKED+parkedId);
            if (!restored.isEmpty()) change.putString("privateDraft",NoticeVault.seal("draft",restored));
            if (!restoredChecks.isEmpty()) change.putString("draftChecks",NoticeVault.seal("draftChecks",restoredChecks));
            if (!restoredRef.isEmpty()) change.putString("draftReference",NoticeVault.seal("draftReference",restoredRef));
            return change.commit();
        } catch (IOException | JSONException e) { return false; }
    }
    static synchronized boolean migrateNotices(Context c) {
        SharedPreferences p=prefs(c);
        File stale=new File(c.getCacheDir(),"writing-notice.pdf");
        boolean ok=!stale.exists() || stale.delete();
        File[] orphaned=c.getCacheDir().listFiles((dir,name) -> name.startsWith("notice-share-") && name.endsWith(".pdf"));
        if (orphaned!=null) for (File file:orphaned)
            if (file.lastModified()<System.currentTimeMillis()-60_000 && !file.delete()) ok=false;
        boolean hasLegacy=p.contains("draft");
        if (!hasLegacy) {
            for (String key:p.getAll().keySet()) if (key.startsWith("body")) { hasLegacy=true; break; }
        }
        if (!hasLegacy && p.getBoolean("migrated_v1",false)) {
            File folder=new File(c.getFilesDir(),"notices");
            File[] legacyPdfs=folder.isDirectory() ? folder.listFiles((d,name) -> name.endsWith(".pdf")) : null;
            if (legacyPdfs==null || legacyPdfs.length==0) return ok;
        }
        if (p.contains("draft") && !draft(c,draft(c))) ok=false;
        for (int n:numbers(c)) {
            File old=oldPdf(c,n), dest=pdf(c,n);
            try {
                if (p.contains("body"+n)) {
                    String record=sealRecord(n,p.getString("body"+n,""),p.getString("date"+n,""),p.getBoolean("signed"+n,false));
                    if (!p.edit().putString("notice"+n,record).remove("body"+n).remove("date"+n).remove("signed"+n).commit()) ok=false;
                }
                if (old.isFile()) {
                    byte[] data=Files.readAllBytes(old.toPath());
                    try {
                        if (!dest.exists()) NoticeVault.writePdf(dest,data);
                        byte[] check=NoticeVault.readPdf(dest);
                        try { if (!Arrays.equals(check,data) || !old.delete()) ok=false; }
                        finally { Arrays.fill(check,(byte)0); }
                    } finally { Arrays.fill(data,(byte)0); }
                }
            } catch (IOException e) { ok=false; }
        }
        if (ok) p.edit().putBoolean("migrated_v1",true).apply();
        return ok;
    }

    static Exporter defaultExporter=Letterhead::write;
    static int save(Context c,String text,boolean signed,java.util.function.BooleanSupplier current) throws IOException {
        return save(c,text,signed,"",current,defaultExporter);
    }
    static int save(Context c,String text,boolean signed,String reference,java.util.function.BooleanSupplier current) throws IOException {
        return save(c,text,signed,reference,current,defaultExporter);
    }
    interface Exporter { void write(Letterhead layout,ByteArrayOutputStream bytes) throws IOException; }
    static final class SaveFailure extends IOException {
        SaveFailure(String message) { super(message); }
        SaveFailure(String message,Exception cause) { super(message,cause); }
    }
    static int save(Context c,String text,boolean signed,java.util.function.BooleanSupplier current,Exporter exporter) throws IOException {
        return save(c,text,signed,"",current,exporter);
    }
    static int save(Context c,String text,boolean signed,String reference,java.util.function.BooleanSupplier current,Exporter exporter) throws IOException {
        synchronized (EXPORT_LOCK) { return export(c,text,signed,reference,current,exporter); }
    }
    private record DraftSnapshot(int last,int next,long signature,String sealed,String legacy,String checks,String reference) {
        static DraftSnapshot capture(SharedPreferences p) {
            return new DraftSnapshot(p.getInt("last",0),p.getInt("next",0),inkVersion(),p.getString("privateDraft",null),
                    p.getString("draft",null),p.getString("draftChecks",null),p.getString("draftReference",null));
        }
    }
    @android.annotation.SuppressLint("ApplySharedPref") // Export and rollback both require a durable receipt.
    private static int export(Context c,String text,boolean signed,String reference,java.util.function.BooleanSupplier current,Exporter exporter) throws IOException {
        SharedPreferences p=prefs(c);
        DraftSnapshot snapshot;
        synchronized (SecretaryStore.class) {
            if (text.trim().isEmpty() || !current.getAsBoolean() || draftLocked(c))
                throw new SaveFailure("The draft or approval changed.");
            snapshot=DraftSnapshot.capture(p);
        }
        String ref=reference == null ? "" : reference.trim();
        int n=Math.max(snapshot.last+1,snapshot.next);
        // A previous process can stop after writing a PDF but before indexing it.
        // Preserve that file and choose an unused serial.
        while (n<=MAX_NUMBER && (pdf(c,n).exists() || oldPdf(c,n).exists())) n++;
        String date=LocalDate.now(INDIA).format(DateTimeFormatter.ofPattern("dd/MM/yyyy",Locale.ROOT));
        File dest=pdf(c,n),folder=dest.getParentFile();
        if (n>MAX_NUMBER) throw new SaveFailure("No available notice number.");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new SaveFailure("The phone could not create the notices folder.");
        String record;
        try { record=sealRecord(n,text,date,signed,ref); }
        catch (IOException failed) { throw new SaveFailure("The phone could not protect the notice record.",failed); }
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        try { exporter.write(new Letterhead(c,n,date,text,signed,ref),output); }
        catch (IOException | RuntimeException failed) { throw new SaveFailure("The phone could not create the PDF.",failed); }
        if (!current.getAsBoolean()) throw new SaveFailure("Saving was stopped before the notice was issued.");
        if (output.size()==0) throw new SaveFailure("The PDF was empty.");
        byte[] plain=output.toByteArray();
        try { NoticeVault.writePdf(dest,plain); }
        catch (IOException failed) { throw new SaveFailure("The phone could not write the protected PDF.",failed); }
        finally { Arrays.fill(plain,(byte)0); }
        boolean saved=false;
        try {
            synchronized (SecretaryStore.class) {
                if (!current.getAsBoolean() || !snapshot.equals(DraftSnapshot.capture(p)))
                    throw new SaveFailure("The draft, signature or settings changed while saving. The new draft is kept.");
                saved=p.edit().putInt("last",n).remove("next").putString("notice"+n,record)
                        .remove("privateDraft").remove("draft").remove("draftChecks").remove("draftReference").commit();
                if (!saved) {
                    SharedPreferences.Editor rollback=p.edit().putInt("last",snapshot.last).remove("notice"+n)
                            .putString("privateDraft",snapshot.sealed).putString("draft",snapshot.legacy)
                            .putString("draftChecks",snapshot.checks).putString("draftReference",snapshot.reference);
                    if (snapshot.next==0) rollback.remove("next"); else rollback.putInt("next",snapshot.next);
                    rollback.commit();
                    throw new SaveFailure("The phone could not add the PDF to saved notices.");
                }
            }
            return n;
        } finally { if (!saved) dest.delete(); }
    }

    static int verify(Context context,InputStream input) throws IOException {
        java.security.MessageDigest sha;
        try { sha=java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
        long size=0;
        byte[] buffer=new byte[16384];
        for (int count;(count=input.read(buffer))!=-1;) {
            size+=count;
            if (size>100L*1024*1024) throw new IOException("File too large");
            sha.update(buffer,0,count);
        }
        byte[] candidate=sha.digest();
        boolean unreadable=false;
        for (int n:numbers(context)) {
            File stored=pdf(context,n);
            if (stored.length()!=size+NoticeVault.OVERHEAD) continue;
            try {
                byte[] original=NoticeVault.readPdf(stored);
                try {
                    if (java.security.MessageDigest.isEqual(candidate,sha.digest(original)) && record(context,n).has("signed")) return n;
                } finally { Arrays.fill(original,(byte)0); }
            } catch (IOException unavailable) { unreadable=true; }
        }
        if (unreadable) throw new IOException("Cannot check an original");
        return 0;
    }

    static boolean open(Page page, int n, boolean share) {
        if (!exists(page,n) || !pdf(page,n).isFile()) { page.toast("PDF unavailable"); return false; }
        Intent intent=pdfIntent(page,n,share);
        if (share) {
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try { page.startActivity(new Intent(intent).setPackage(pkg)); return true; }
                catch (ActivityNotFoundException | SecurityException ignored) { }
            }
            try {
                // Attach FLAG_GRANT_READ_URI_PERMISSION on chooser wrapper as well.
                // Source: https://developer.android.com/develop/ui/compose/sharing/send
                Intent chooser = Intent.createChooser(intent, "Share Digital/" + n);
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                page.startActivity(chooser);
                return true;
            }
            catch (ActivityNotFoundException | SecurityException unavailable) { page.toast("No app available to share the PDF"); }
        } else {
            try { page.startActivity(intent); return true; }
            catch (ActivityNotFoundException | SecurityException unavailable) { page.toast("Install an app that opens PDFs"); }
        }
        return false;
    }
    static Intent pdfIntent(Context context,int n,boolean share) {
        Uri uri = NoticeProvider.uri(context,n,share);
        Intent intent = new Intent(share ? Intent.ACTION_SEND : Intent.ACTION_VIEW);
        if (share) {
            intent.setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri);
            intent.setClipData(ClipData.newRawUri("Digital/" + n, uri));
        } else intent.setDataAndType(uri, "application/pdf");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }
}
