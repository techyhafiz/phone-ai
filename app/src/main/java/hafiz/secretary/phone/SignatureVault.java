package hafiz.secretary.phone;

import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** Only encrypted bytes ever reach the temporary file or the final signature file. */
final class SignatureVault {
    private static final String ALIAS="secretary.signature.v1";
    private static final byte[] HEADER={'S','I','G',1};
    private static final int IV_BYTES=12;

    static byte[] read(File file) throws IOException {
        try (DataInputStream in=new DataInputStream(new FileInputStream(file))) {
            byte[] header=new byte[HEADER.length], iv=new byte[IV_BYTES];
            in.readFully(header);
            if (!Arrays.equals(header,HEADER)) throw new IOException("Unknown signature format");
            in.readFully(iv);
            int count=Math.toIntExact(file.length()-header.length-iv.length);
            if (count<=16) throw new IOException("Incomplete signature");
            byte[] encrypted=new byte[count];
            in.readFully(encrypted);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,SecretaryStore.deviceKey(ALIAS,false),new GCMParameterSpec(128,iv));
            cipher.updateAAD(HEADER);
            return cipher.doFinal(encrypted);
        } catch (Exception e) { throw new IOException("Cannot read saved signature",e); }
    }

    static void write(File dest,byte[] png) throws IOException {
        File temp=File.createTempFile("signature-",".enc",dest.getParentFile());
        try {
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,SecretaryStore.deviceKey(ALIAS,true));
            byte[] iv=cipher.getIV();
            if (iv.length!=IV_BYTES) throw new IOException("Unexpected IV length");
            cipher.updateAAD(HEADER);
            byte[] encrypted=cipher.doFinal(png);
            try (FileOutputStream out=new FileOutputStream(temp)) {
                out.write(HEADER);
                out.write(iv);
                out.write(encrypted);
                out.getFD().sync();
            }
            byte[] verified=read(temp);
            try {
                if (!Arrays.equals(png,verified)) throw new IOException("Could not verify the saved signature");
            } finally { Arrays.fill(verified,(byte)0); }
            Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) { throw new IOException("Cannot protect signature",e); }
        finally { if (temp.exists()) temp.delete(); }
    }

    static void removeKey() {
        try {
            KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            keys.deleteEntry(ALIAS);
        } catch (Exception unavailable) {
            // Both signature files have already been removed. The API key uses another alias.
        }
    }
}
