package hafiz.secretary.phone;

import android.Manifest;
import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.PhoneLookup;
import android.util.LruCache;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ContactPhotos {
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private final LruCache<Uri, Bitmap> cache = new LruCache<>(4 * 1024 * 1024) {
        @Override protected int sizeOf(Uri key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private int generation;

    void clear() {
        generation++;
        cache.evictAll();
    }

    View avatar(Page page, View fallback, Uri uri, int size) {
        if (uri == null || !page.granted(Manifest.permission.READ_CONTACTS)) return fallback;
        FrameLayout frame = new FrameLayout(page);
        frame.setBackground(page.shape(page.high, size));
        frame.setClipToOutline(true);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        frame.addView(fallback);
        ImageView image = new ImageView(page);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(image);
        Bitmap hit = cache.get(uri);
        if (hit != null) image.setImageBitmap(hit);
        else {
            int request = generation;
            WeakReference<ImageView> target = new WeakReference<>(image);
            ContentResolver resolver = page.getApplicationContext().getContentResolver();
            IO.execute(() -> {
                if (target.get() == null) return;
                Bitmap bitmap = read(resolver, uri);
                if (bitmap == null) return;
                main.post(() -> {
                    ImageView view = target.get();
                    if (view == null || generation != request) return;
                    Page owner = (Page) view.getContext();
                    if (owner.isDestroyed() || !owner.granted(Manifest.permission.READ_CONTACTS)) return;
                    cache.put(uri, bitmap);
                    view.setImageBitmap(bitmap);
                });
            });
        }
        return frame;
    }

    static Bitmap read(ContentResolver resolver, Uri uri) {
        if (!"content".equals(uri.getScheme()) || !ContactsContract.AUTHORITY.equals(uri.getAuthority()))
            return null;
        try {
            if (uri.getPathSegments().contains("phone_lookup")) {
                try (Cursor rows = resolver.query(uri, new String[]{PhoneLookup.PHOTO_THUMBNAIL_URI},
                        null, null, null)) {
                    if (rows == null || !rows.moveToFirst() || rows.isNull(0)) return null;
                    uri = Uri.parse(rows.getString(0));
                    if (!"content".equals(uri.getScheme()) || !ContactsContract.AUTHORITY.equals(uri.getAuthority()))
                        return null;
                }
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (InputStream in = resolver.openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, opts);
            }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 384) opts.inSampleSize *= 2;
            opts.inJustDecodeBounds = false;
            try (InputStream in = resolver.openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (IOException | RuntimeException missing) { return null; }
    }
}
