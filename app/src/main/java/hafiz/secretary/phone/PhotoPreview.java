package hafiz.secretary.phone;

import android.graphics.*;
import android.hardware.Camera;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.*;
import android.widget.FrameLayout;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.function.Consumer;

@SuppressWarnings("deprecation")
final class PhotoPreview extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final int MAX_EDGE_PX = 1600;
    private static final long CAPTURE_TIMEOUT_MS = 4000;
    private final SecretaryActivity activity;
    private final TextureView texture;
    private final Consumer<byte[]> complete;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Camera camera;
    private boolean taking, closed, delivered;
    private int displayRotation;
    private Runnable captureTimeout;

    PhotoPreview(SecretaryActivity a, Consumer<byte[]> result) {
        super(a);
        activity=a;
        complete=result;
        texture=new TextureView(a);
        texture.setSurfaceTextureListener(this);
        setBackgroundColor(Color.BLACK);
        addView(texture,new FrameLayout.LayoutParams(-1,-1));
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface,int w,int h) {
        if (closed) return;
        try {
            Camera.CameraInfo info=new Camera.CameraInfo();
            int id=0;
            for (;id<Camera.getNumberOfCameras();id++) {
                Camera.getCameraInfo(id,info);
                if (info.facing==Camera.CameraInfo.CAMERA_FACING_BACK) break;
            }
            if (id==Camera.getNumberOfCameras()) {
                Log.i("SecretaryFlow","photo_preview_error reason=no_back_camera");
                finishCapture(null);
                return;
            }
            camera=Camera.open(id);
            camera.setErrorCallback((error,cam) -> {
                Log.i("SecretaryFlow","photo_camera_err code="+error);
                finishCapture(null);
            });
            int degrees=activity.getWindowManager().getDefaultDisplay().getRotation()*90;
            int rotation=(info.orientation-degrees+360)%360;
            displayRotation=rotation;
            camera.setDisplayOrientation(rotation);
            Camera.Parameters params=camera.getParameters();
            List<String> modes=params.getSupportedFocusModes();
            if (modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            Camera.Size chosen=Collections.min(params.getSupportedPictureSizes(),
                    Comparator.comparingDouble(s -> Math.abs(s.width*s.height-3500000.0)));
            params.setPictureSize(chosen.width,chosen.height);
            double ratio=(double)chosen.width/chosen.height;
            Camera.Size preview=Collections.min(params.getSupportedPreviewSizes(),
                    Comparator.comparingDouble(s -> Math.abs((double)s.width/s.height-ratio)*10 + Math.abs(s.width-1280)/2000.0));
            params.setPreviewSize(preview.width,preview.height);
            params.setRotation(0);
            params.setJpegQuality(90);
            camera.setParameters(params);
            double displayRatio=rotation%180==0 ? ratio : 1/ratio;
            int width=Math.min(w,(int)(h*displayRatio));
            texture.setLayoutParams(new FrameLayout.LayoutParams(width,(int)(width/displayRatio),Gravity.CENTER));
            camera.setPreviewTexture(surface);
            camera.startPreview();
            texture.setTag(rotation);
            Log.i("SecretaryFlow","photo_preview_open pic="+chosen.width+"x"+chosen.height+" rot="+rotation);
        } catch (Exception e) {
            Log.i("SecretaryFlow","photo_preview_error err="+e.getClass().getSimpleName());
            close();
            finishCapture(null);
        }
    }
    boolean capture() {
        if (closed || taking || camera==null) return false;
        taking=true;
        Log.i("SecretaryFlow","photo_capture_start");
        int rotation=texture.getTag() instanceof Integer r ? r : displayRotation;
        captureTimeout=() -> {
            if (closed || delivered) return;
            Log.i("SecretaryFlow","photo_capture_fallback_frame");
            Bitmap frame=null;
            try { frame=texture.getBitmap(); } catch (Throwable ignored) {}
            close();
            Bitmap captured=frame;
            if (captured==null) { finishCapture(null); return; }
            SecretaryStore.STORAGE_READ.execute(() -> {
                byte[] result=null;
                Bitmap scaled=null;
                try {
                    scaled=downscale(captured,0);
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    if (scaled.compress(Bitmap.CompressFormat.JPEG,88,bytes)) result=bytes.toByteArray();
                } catch (Throwable t) {
                    Log.i("SecretaryFlow","photo_fallback_encode_err err="+t.getClass().getSimpleName());
                } finally {
                    if (scaled!=null && scaled!=captured) scaled.recycle();
                    captured.recycle();
                }
                byte[] jpg=result;
                main.post(() -> finishCapture(jpg));
            });
        };
        main.postDelayed(captureTimeout,CAPTURE_TIMEOUT_MS);
        try {
            camera.takePicture(null,null,(data,device) -> {
                cancelTimeout();
                if (closed || delivered) return;
                byte[] rawCopy=data==null ? null : Arrays.copyOf(data,data.length);
                close();
                if (rawCopy==null || rawCopy.length==0) { finishCapture(null); return; }
                SecretaryStore.STORAGE_READ.execute(() -> {
                    byte[] result=null;
                    Bitmap bmp=null, oriented=null;
                    try {
                        BitmapFactory.Options bounds=new BitmapFactory.Options();
                        bounds.inJustDecodeBounds=true;
                        BitmapFactory.decodeByteArray(rawCopy,0,rawCopy.length,bounds);
                        BitmapFactory.Options decode=new BitmapFactory.Options();
                        decode.inSampleSize=sampleSize(bounds.outWidth,bounds.outHeight);
                        bmp=BitmapFactory.decodeByteArray(rawCopy,0,rawCopy.length,decode);
                        if (bmp!=null) {
                            oriented=downscale(bmp,rotation);
                            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                            if (oriented.compress(Bitmap.CompressFormat.JPEG,88,bytes)) result=bytes.toByteArray();
                        }
                    } catch (Throwable t) {
                        Log.i("SecretaryFlow","photo_encode_err err="+t.getClass().getSimpleName());
                    } finally {
                        if (oriented!=null && oriented!=bmp) oriented.recycle();
                        if (bmp!=null) bmp.recycle();
                    }
                    byte[] jpg=result;
                    main.post(() -> finishCapture(jpg));
                });
            });
        } catch (RuntimeException e) {
            Log.i("SecretaryFlow","photo_capture_err err="+e.getClass().getSimpleName());
            close();
            finishCapture(null);
        }
        return true;
    }
    private static int sampleSize(int w,int h) {
        int longest=Math.max(w,h);
        int sample=1;
        while (longest/sample>MAX_EDGE_PX*2) sample*=2;
        return sample;
    }
    private static Bitmap downscale(Bitmap src,int rotation) {
        int w=src.getWidth(), h=src.getHeight();
        int longest=Math.max(w,h);
        float scale=longest>MAX_EDGE_PX ? MAX_EDGE_PX/(float)longest : 1f;
        if (rotation==0 && scale==1f) return src;
        Matrix transform=new Matrix();
        if (scale<1f) transform.postScale(scale,scale);
        if (rotation!=0) transform.postRotate(rotation);
        return Bitmap.createBitmap(src,0,0,w,h,transform,true);
    }
    private void cancelTimeout() {
        if (captureTimeout!=null) {
            main.removeCallbacks(captureTimeout);
            captureTimeout=null;
        }
    }
    private void finishCapture(byte[] jpg) {
        if (delivered) return;
        delivered=true;
        cancelTimeout();
        complete.accept(jpg);
    }
    void close() {
        closed=true;
        cancelTimeout();
        if (camera!=null) {
            try { camera.stopPreview(); } catch (RuntimeException ignored) { }
            try { camera.release(); } catch (RuntimeException ignored) { }
            camera=null;
        }
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { close(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface,int w,int h) { }
}
