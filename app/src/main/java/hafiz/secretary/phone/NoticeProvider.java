package hafiz.secretary.phone;

import android.content.*;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.Arrays;

/** Read-only, seekable PDF grant. The decrypted copy exists only in memory. */
public final class NoticeProvider extends ContentProvider {
    private final java.util.concurrent.Semaphore readers=new java.util.concurrent.Semaphore(3);
    @Override public boolean onCreate() { return true; }
    static Uri uri(Context c,int n) {
        return uri(c,n,false);
    }
    static Uri uri(Context c,int n,boolean share) {
        return Uri.parse("content://"+c.getPackageName()+".notices/"+(share?"share/":"")+"Digital-"+n+".pdf");
    }
    static int number(Context c,Uri uri) {
        String name=uri.getLastPathSegment();
        if (name==null || !name.matches("Digital-[1-9][0-9]{0,7}\\.pdf")) return 0;
        int n=Integer.parseInt(name.substring(8,name.length()-4));
        return uri(c,n).equals(uri) || uri(c,n,true).equals(uri) ? n : 0;
    }
    private File file(Uri uri) {
        Context c=getContext();
        int n=number(c,uri);
        if (n==0 || !SecretaryStore.exists(c,n)) throw new IllegalArgumentException("Unknown notice");
        return SecretaryStore.pdf(c,n);
    }
    @Override public String getType(Uri uri) { return "application/pdf"; }
    @Override public MatrixCursor query(Uri uri,String[] projection,String selection,String[] args,String sort) {
        File f=file(uri);
        if (projection==null) projection=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor result=new MatrixCursor(projection,1);
        MatrixCursor.RowBuilder row=result.newRow();
        for (String col:projection) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(uri.getLastPathSegment());
            else if (OpenableColumns.SIZE.equals(col)) row.add(Math.max(0L,f.length()-NoticeVault.OVERHEAD));
            else row.add(null);
        }
        return result;
    }
    static final class Reader extends ProxyFileDescriptorCallback {
        private final byte[] data;
        Reader(byte[] data) { this.data=data; }
        @Override public long onGetSize() { return data.length; }
        @Override public int onRead(long offset,int count,byte[] dest) {
            if (offset<0 || offset>=data.length) return 0;
            int size=Math.min(count,data.length-(int)offset);
            System.arraycopy(data,(int)offset,dest,0,size);
            return size;
        }
        @Override public void onRelease() { Arrays.fill(data,(byte)0); }
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
        if (!readers.tryAcquire()) throw new FileNotFoundException("PDF is busy. Try again.");
        try {
            byte[] plain=NoticeVault.readPdf(file(uri));
            // Always return an unlinked regular seekable descriptor (no plaintext path remains on disk)
            // so strict viewers using mmap/pread (e.g., Google Drive PDF Viewer, WhatsApp) read cleanly.
            return export(plain);
        } catch (IOException | RuntimeException e) { throw new FileNotFoundException("PDF unavailable"); }
        finally { readers.release(); }
    }
    // Share receivers can open and seek this regular descriptor after unlinking.
    private ParcelFileDescriptor export(byte[] plain) throws IOException {
        File tmp=null;
        try {
            tmp=File.createTempFile("notice-share-",".pdf",getContext().getCacheDir());
            try (FileOutputStream out=new FileOutputStream(tmp);
                 ParcelFileDescriptor descriptor=ParcelFileDescriptor.open(tmp,ParcelFileDescriptor.MODE_READ_ONLY)) {
                // Unlink the empty file first. A process death during writing can leave no named plaintext file.
                if (!tmp.delete()) throw new IOException("Could not remove temporary export");
                out.write(plain);
                return ParcelFileDescriptor.dup(descriptor.getFileDescriptor());
            }
        } finally {
            Arrays.fill(plain,(byte)0);
            if (tmp!=null && tmp.exists()) tmp.delete();
        }
    }
    @Override public Uri insert(Uri uri,ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri,String where,String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri,ContentValues values,String where,String[] args) { throw new UnsupportedOperationException(); }
}
