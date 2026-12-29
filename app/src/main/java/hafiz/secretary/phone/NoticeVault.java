package hafiz.secretary.phone;

import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** Distinct key from the API key and reusable signature. Bind each value to its record. */
final class NoticeVault {
    private static final String ALIAS="secretary.notices.v1";
    static final int OVERHEAD=12+16;
    private static final int MAX_PDF_BYTES=16*1024*1024;
    private static final int MAX_RECORD_BYTES=512*1024;

    private static byte[] crypt(String field,byte[] data,boolean seal) throws IOException {
        try {
            Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
            if (seal) aes.init(Cipher.ENCRYPT_MODE,SecretaryStore.deviceKey(ALIAS,true));
            else {
                if (data.length<OVERHEAD) throw new IOException("Incomplete record");
                aes.init(Cipher.DECRYPT_MODE,SecretaryStore.deviceKey(ALIAS,false),new GCMParameterSpec(128,data,0,12));
            }
            aes.updateAAD((ALIAS+"/"+field).getBytes(StandardCharsets.UTF_8));
            if (!seal) return aes.doFinal(data,12,data.length-12);
            byte[] iv=aes.getIV();
            if (iv.length!=12) throw new IOException("Invalid IV");
            byte[] encrypted=aes.doFinal(data);
            byte[] result=Arrays.copyOf(iv,12+encrypted.length);
            System.arraycopy(encrypted,0,result,12,encrypted.length);
            return result;
        } catch (Exception e) { throw new IOException("Protected notice unavailable",e); }
    }
    static String seal(String field,String text) throws IOException {
        byte[] plain=text.getBytes(StandardCharsets.UTF_8);
        try {
            if (plain.length>MAX_RECORD_BYTES) throw new IOException("Notice record too large");
            String encoded=Base64.encodeToString(crypt(field,plain,true),Base64.NO_WRAP);
            if (!text.equals(read(field,encoded))) throw new IOException("Verification failed");
            return encoded;
        } finally { Arrays.fill(plain,(byte)0); }
    }
    static String read(String field,String encoded) throws IOException {
        try {
            if (encoded.length()>((MAX_RECORD_BYTES+OVERHEAD+2)/3)*4) throw new IOException("Notice record too large");
            byte[] plain=crypt(field,Base64.decode(encoded,Base64.NO_WRAP),false);
            try { return new String(plain,StandardCharsets.UTF_8); }
            finally { Arrays.fill(plain,(byte)0); }
        } catch (IllegalArgumentException ex) { throw new IOException(ex); }
    }
    static byte[] readPdf(File file) throws IOException {
        if (Files.size(file.toPath())>MAX_PDF_BYTES+OVERHEAD) throw new IOException("PDF too large");
        return crypt(file.getName(),Files.readAllBytes(file.toPath()),false);
    }
    static void writePdf(File file,byte[] plain) throws IOException {
        if (plain.length>MAX_PDF_BYTES) throw new IOException("PDF too large");
        File temp=File.createTempFile("notice-",".tmp",file.getParentFile());
        try {
            try (FileOutputStream stream=new FileOutputStream(temp)) {
                stream.write(crypt(file.getName(),plain,true));
                stream.getFD().sync();
            }
            byte[] check=crypt(file.getName(),Files.readAllBytes(temp.toPath()),false);
            try { if (!Arrays.equals(plain,check)) throw new IOException("PDF verification failed"); }
            finally { Arrays.fill(check,(byte)0); }
            try { Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temp.toPath(),file.toPath()); }
        } finally { if (temp.exists()) temp.delete(); }
    }
}
