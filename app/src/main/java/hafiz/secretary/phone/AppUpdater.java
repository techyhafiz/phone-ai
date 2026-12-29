package hafiz.secretary.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Automatic in-app updater backed by GitHub Releases.
 * Polls the stable zero-rate-limit permalink for update.json, verifies SHA-256 of the downloaded
 * APK over HTTPS, and invokes Android's package installer via FileProvider.
 * Sources:
 * - https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases
 * - https://developer.android.com/reference/android/content/pm/PackageManager#canRequestPackageInstalls()
 * - https://developer.android.com/reference/androidx/core/content/FileProvider
 */
final class AppUpdater {
    static final String REPO = "techyhafiz/phone-ai";
    static final String MANIFEST_URL = "https://github.com/" + REPO + "/releases/latest/download/update.json";
    static final String ALLOWED_APK_PREFIX = "https://github.com/" + REPO + "/releases/download/";
    static final int INSTALL_PERMISSION_REQUEST = 67;
    private static final long AUTO_CHECK_INTERVAL_MS = 3 * 60 * 1000L;
    private static final long MAX_APK_BYTES = 80L * 1024 * 1024;
    private static final ExecutorService UPDATE_IO = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(120, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .addNetworkInterceptor(chain -> {
                Request req = chain.request();
                String host=req.url().host();
                if (!req.url().isHttps() || !(host.equals("github.com") || host.equals("release-assets.githubusercontent.com")
                        || host.equals("objects.githubusercontent.com")))
                    throw new IOException("Untrusted app update server");
                return chain.proceed(req);
            })
            .build();

    interface Listener {
        void onUpdateState(State state, Release release, File apk, String message, boolean manual);
    }

    enum State { CHECKING, DOWNLOADING, READY, UP_TO_DATE, ERROR }

    static final class Release {
        final long versionCode;
        final String versionName;
        final String apkUrl;
        final String sha256;
        final String notes;

        Release(long versionCode, String versionName, String apkUrl, String sha256, String notes) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.sha256 = sha256;
            this.notes = notes;
        }
    }

    private static volatile long lastCheckAt;
    private static CheckTask checkTask;
    private static volatile ReadyUpdate ready;
    private static volatile long autoPromptedVersion;
    private static volatile boolean awaitingInstallPermission;

    private AppUpdater() {}

    record ReadyUpdate(Release release,File apk) {}
    static ReadyUpdate readyUpdate() { return ready; }
    private record CheckListener(Activity activity,Listener listener,boolean manual) {}

    static final class JobCheck implements Call.Factory {
        private Call call;
        private boolean stopped;
        synchronized boolean stopped() { return stopped; }
        synchronized void stop() {
            stopped=true;
            if (call!=null) call.cancel();
        }
        @Override public synchronized Call newCall(Request request) {
            call=HTTP.newCall(request);
            if (stopped) call.cancel();
            return call;
        }
    }
    private static final class CheckTask {
        final List<CheckListener> listeners=new ArrayList<>();
    }

    static Release parseManifest(String raw) throws IOException {
        try {
            JSONObject obj = new JSONObject(raw);
            Object rawCode=obj.opt("versionCode");
            if (!(rawCode instanceof Integer || rawCode instanceof Long)) throw new IOException("Invalid release version");
            long code=((Number)rawCode).longValue();
            String name = obj.optString("versionName", "").trim();
            String url = obj.optString("apkUrl", "").trim();
            String sha = obj.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
            String notes = obj.optString("notes", "").trim();
            if (code<=0 || code>Integer.MAX_VALUE || name.isEmpty() || name.length()>80)
                throw new IOException("Invalid release version");
            okhttp3.HttpUrl parsed=okhttp3.HttpUrl.parse(url);
            if (parsed==null || !parsed.toString().equals(url) || !url.startsWith(ALLOWED_APK_PREFIX)
                    || !parsed.encodedPath().endsWith(".apk") || parsed.encodedPathSegments().size()!=6
                    || parsed.query()!=null || parsed.fragment()!=null)
                throw new IOException("Untrusted update URL");
            if (!sha.matches("[0-9a-f]{64}")) throw new IOException("Invalid update checksum");
            return new Release(code, name, url, sha, notes);
        } catch (JSONException e) {
            throw new IOException("Malformed update manifest", e);
        }
    }

    @SuppressWarnings("deprecation")
    static long installedVersionCode(Context c) {
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    static String installedVersionName(Context c) {
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static void autoCheck(MainActivity activity, Listener listener) {
        if ("robolectric".equalsIgnoreCase(Build.FINGERPRINT)) return;
        if (SecretaryCallService.ongoing() || PhoneService.current() != null) return;
        long now = SystemClock.elapsedRealtime();
        long current = installedVersionCode(activity);
        ReadyUpdate cached=ready;
        if (cached!=null && cached.apk.isFile()) {
            if (cached.release.versionCode>current) {
                listener.onUpdateState(State.READY,cached.release,cached.apk,null,false);
                if (now - lastCheckAt < AUTO_CHECK_INTERVAL_MS) return;
            } else {
                clearReady();
            }
        }
        if (lastCheckAt!=0 && now-lastCheckAt<AUTO_CHECK_INTERVAL_MS) return;
        check(activity, false, listener, HTTP, MANIFEST_URL);
    }

    static void manualCheck(MainActivity activity, Listener listener) {
        check(activity, true, listener, HTTP, MANIFEST_URL);
    }

    static void check(Activity activity, boolean manual, Listener listener, Call.Factory http, String manifestUrl) {
        Context app = activity.getApplicationContext();
        if (manual) listener.onUpdateState(State.CHECKING, null, null, "Checking for updates…", true);
        CheckTask task;
        synchronized (AppUpdater.class) {
            if (checkTask!=null) {
                addListener(checkTask,activity,listener,manual);
                return;
            }
            task=checkTask=new CheckTask();
            addListener(task,activity,listener,manual);
        }
        UPDATE_IO.execute(() -> performCheck(task,app,http,manifestUrl));
    }

    private static void addListener(CheckTask task,Activity owner,Listener listener,boolean manual) {
        boolean showResult=manual || task.listeners.stream().anyMatch(existing -> existing.activity==owner && existing.manual);
        task.listeners.removeIf(existing -> existing.activity==owner || existing.activity.isDestroyed());
        task.listeners.add(new CheckListener(owner,listener,showResult));
    }

    private static ReadyUpdate performCheck(CheckTask task,Context app,Call.Factory http,String manifestUrl) {
        Release latest=null;
        ReadyUpdate verified=null;
        State state=State.ERROR;
        String message="Couldn't check for updates right now";
        try {
            lastCheckAt=SystemClock.elapsedRealtime();
            long installed=installedVersionCode(app);
            cleanupOldApks(app,installed);
            latest=fetchManifest(http,manifestUrl);
            if (latest.versionCode<=installed) {
                clearReady();
                state=State.UP_TO_DATE;
                message="You're on the latest version ("+installedVersionName(app)+")";
            } else {
                File target=apkFile(app,latest.versionCode);
                if (!target.isFile() || !matchesSha256(target,latest.sha256)) {
                    publish(task,State.DOWNLOADING,latest,null,"Downloading update "+latest.versionName+"…",false);
                    downloadVerified(http,latest,target);
                }
                if (!matchesInstallIdentity(app,target,latest.versionCode)) {
                    target.delete();
                    throw new IOException("Release does not match the installed package, version or signer");
                }
                verified=new ReadyUpdate(latest,target);
                ready=verified;
                state=State.READY;
                message=null;
                cleanupOldApks(app,latest.versionCode-1);
                Log.i("SecretaryFlow","update_ready code="+latest.versionCode);
            }
        } catch (IOException | RuntimeException e) {
            Log.i("SecretaryFlow","update_check_failed type="+e.getClass().getSimpleName());
        } finally {
            publish(task,state,latest,verified==null?null:verified.apk,message,true);
        }
        return verified;
    }

    private static void publish(CheckTask task,State state,Release release,File apk,String message,boolean terminal) {
        List<CheckListener> listeners;
        synchronized (AppUpdater.class) {
            if (checkTask!=task) return;
            if (terminal) checkTask=null;
            listeners=new ArrayList<>(task.listeners);
        }
        for (CheckListener observer:listeners)
            post(observer.activity,() -> observer.listener.onUpdateState(state,release,apk,message,observer.manual));
    }

    static Release fetchManifest(Call.Factory http, String manifestUrl) throws IOException {
        Request req = new Request.Builder()
                .url(manifestUrl)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .build();
        Call call=http.newCall(req);
        call.timeout().timeout(25,TimeUnit.SECONDS);
        try (Response res = call.execute()) {
            if (!res.isSuccessful() || res.body() == null)
                throw new IOException("Manifest HTTP " + res.code());
            return parseManifest(HttpBody.readJson(res.body(),32*1024));
        }
    }

    static void downloadVerified(Call.Factory http, Release release, File target) throws IOException {
        File dir = target.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs())
            throw new IOException("Could not create update directory");
        File part = new File(dir, target.getName() + ".part");
        if (part.exists()) part.delete();
        Request req = new Request.Builder().url(release.apkUrl).build();
        try (Response res = http.newCall(req).execute()) {
            if (!res.isSuccessful()) throw new IOException("APK HTTP " + res.code());
            ResponseBody body = res.body();
            if (body==null || body.contentLength()>MAX_APK_BYTES) throw new IOException("Invalid APK size");
            MessageDigest md = sha256Digest();
            long total = 0;
            byte[] buf = new byte[16384];
            try (InputStream in = body.byteStream(); FileOutputStream out = new FileOutputStream(part)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_APK_BYTES) throw new IOException("APK exceeds size limit");
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
                out.getFD().sync();
            }
            String actual = hex(md.digest());
            if (total==0 || !actual.equalsIgnoreCase(release.sha256)) {
                part.delete();
                throw new IOException("APK checksum mismatch");
            }
            java.nio.file.Files.move(part.toPath(),target.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (part.exists()) part.delete();
        }
    }

    @SuppressWarnings("deprecation")
    static boolean matchesInstallIdentity(Context app,File apk,long expectedVersion) {
        PackageManager pm=app.getPackageManager();
        boolean modern=Build.VERSION.SDK_INT>=28;
        int flags=modern?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        try {
            PackageInfo installed=pm.getPackageInfo(app.getPackageName(),flags);
            PackageInfo archive=pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
            if (archive==null || !app.getPackageName().equals(archive.packageName)) return false;
            long version=modern?archive.getLongVersionCode():archive.versionCode;
            long current=modern?installed.getLongVersionCode():installed.versionCode;
            if (version!=expectedVersion || version<=current) return false;
            return sameSigners(signers(installed),signers(archive));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static android.content.pm.Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT<28) return info.signatures;
        return info.signingInfo==null?null:info.signingInfo.getApkContentsSigners();
    }

    static boolean sameSigners(android.content.pm.Signature[] installed,android.content.pm.Signature[] archive) {
        return installed!=null && archive!=null && installed.length>0 && installed.length==archive.length
                && new HashSet<>(Arrays.asList(installed)).equals(new HashSet<>(Arrays.asList(archive)));
    }

    static boolean shouldAutoPrompt(Release release) {
        if (release == null) return false;
        if (autoPromptedVersion == release.versionCode) return false;
        autoPromptedVersion = release.versionCode;
        return true;
    }

    static void install(MainActivity activity,ReadyUpdate update) {
        if (update==null || update!=ready || !update.apk.isFile() || !activity.canShowUpdate() || busy()) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            if (awaitingInstallPermission) return;
            awaitingInstallPermission = true;
            new AlertDialog.Builder(activity)
                    .setTitle("Allow app updates")
                    .setMessage("Enable \"Install unknown apps\" for Phone AI once so updates install automatically.")
                    .setNegativeButton("Later", (d, w) -> awaitingInstallPermission = false)
                    .setPositiveButton("Allow", (d, w) -> {
                        try {
                            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivityForResult(settings, INSTALL_PERMISSION_REQUEST);
                        } catch (android.content.ActivityNotFoundException e) {
                            awaitingInstallPermission = false;
                        }
                    })
                    .show();
            return;
        }
        awaitingInstallPermission = false;
        Context app=activity.getApplicationContext();
        var foreground=new java.lang.ref.WeakReference<>(activity);
        UPDATE_IO.execute(() -> installVerified(app,update,null,foreground));
    }

    static void resumePendingInstall(MainActivity activity) {
        if (!awaitingInstallPermission) return;
        awaitingInstallPermission = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) install(activity,ready);
    }

    static PackageInstaller.SessionParams createSessionParams(Context context, long apkSizeBytes) {
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        if (apkSizeBytes > 0) params.setSize(apkSizeBytes);
        params.setInstallReason(PackageManager.INSTALL_REASON_USER);
        if (Build.VERSION.SDK_INT >= 31) {
            // Enables zero-tap self-updates on Android 12+ when UPDATE_PACKAGES_WITHOUT_USER_ACTION is declared.
            // Source: https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams#setRequireUserAction(int)
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        return params;
    }

    private static boolean busy() {
        return SecretaryCallService.ongoing() || PhoneService.telecomBusy();
    }
    private static android.content.SharedPreferences updatePrefs(Context app) {
        return app.getSharedPreferences("app_updates",Context.MODE_PRIVATE);
    }
    private static volatile java.lang.ref.WeakReference<MainActivity> installOwner=new java.lang.ref.WeakReference<>(null);

    private static void installVerified(Context app,ReadyUpdate update,JobCheck job,
                                        java.lang.ref.WeakReference<MainActivity> foreground) {
        boolean background=job!=null;
        if (update!=ready || busy() || (background && job.stopped()) || !app.getPackageManager().canRequestPackageInstalls()) return;
        var prefs=updatePrefs(app);
        var installer=app.getPackageManager().getPackageInstaller();
        int id=-1;
        boolean committed=false;
        try {
            int pending=prefs.getInt("session",-1);
            if (pending>=0 && installer.getSessionInfo(pending)!=null) {
                long age=System.currentTimeMillis()-prefs.getLong("submitted",0);
                if (age>=0 && age<300000) {
                    if (foreground!=null) installOwner=foreground;
                    return;
                }
                abandon(installer,pending);
            }
            if (pending>=0) finishInstall(app,pending,false);
            if (!update.apk.isFile() || !matchesSha256(update.apk,update.release.sha256)
                    || !matchesInstallIdentity(app,update.apk,update.release.versionCode)) {
                clearReady();
                throw new IOException("Cached update verification failed");
            }
            if (Build.VERSION.SDK_INT<31 || prefs.getLong("interactive",-1)==update.release.versionCode) {
                if (!background) launchInteractive(foreground,update);
                return;
            }
            long size=update.apk.length();
            id=installer.createSession(createSessionParams(app,size));
            try (PackageInstaller.Session session=installer.openSession(id)) {
                byte[] buf=new byte[32768];
                try (InputStream in=new FileInputStream(update.apk); OutputStream out=session.openWrite("base.apk",0,size)) {
                    int n;
                    while ((n=in.read(buf))!=-1) {
                        if (stopInstall(job)) return;
                        out.write(buf,0,n);
                    }
                    session.fsync(out);
                }
                if (stopInstall(job)) return;
                if (!prefs.edit().putInt("session",id).putLong("submitted",System.currentTimeMillis())
                        .putLong("version",update.release.versionCode).commit()) throw new IOException("Install state could not be recorded");
                installOwner=foreground==null?new java.lang.ref.WeakReference<>(null):foreground;
                Intent callback=new Intent(app,UpdateInstallReceiver.class).setAction(UpdateInstallReceiver.COMPLETE)
                        .putExtra(UpdateInstallReceiver.EXPECTED_SESSION,id);
                PendingIntent pi=PendingIntent.getBroadcast(app,id,callback,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE);
                if (stopInstall(job)) { pi.cancel(); return; }
                session.commit(pi.getIntentSender());
                committed=true;
                Log.i("SecretaryFlow","update_session_committed id="+id+" background="+background);
            }
        } catch (IOException | RuntimeException e) {
            Log.i("SecretaryFlow","update_install_failed type="+e.getClass().getSimpleName());
            if (!background && update==ready) launchInteractive(foreground,update);
        } finally {
            if (id>=0 && !committed) {
                abandon(installer,id);
                finishInstall(app,id,false);
            }
        }
    }

    private static boolean stopInstall(JobCheck job) { return busy() || job!=null && job.stopped(); }

    static void backgroundCheckAndInstall(Context app,JobCheck job,Runnable done) {
        CheckTask task;
        synchronized (AppUpdater.class) {
            if (busy() || checkTask!=null) { done.run(); return; }
            task=checkTask=new CheckTask();
        }
        UPDATE_IO.execute(() -> {
            try {
                ReadyUpdate update=performCheck(task,app,job,MANIFEST_URL);
                if (update!=null) installVerified(app,update,job,null);
            } finally { done.run(); }
        });
    }

    static boolean ownsInstall(Context app,int id) {
        return id>=0 && updatePrefs(app).getInt("session",-1)==id;
    }
    static void confirmationRequired(Context app,int id,Intent confirm) {
        if (!ownsInstall(app,id)) return;
        MainActivity activity=installOwner.get();
        if (confirm!=null && activity!=null && activity.canShowUpdate() && !busy()) {
            try { activity.startActivity(confirm); return; }
            catch (RuntimeException unavailable) {
                Log.i("SecretaryFlow","update_confirmation_unavailable type="+unavailable.getClass().getSimpleName());
            }
        }
        var prefs=updatePrefs(app);
        prefs.edit().putLong("interactive",prefs.getLong("version",-1)).apply();
        finishInstall(app,id,false);
        abandon(app.getPackageManager().getPackageInstaller(),id);
    }
    static void finishInstall(Context app,int id,boolean success) {
        if (!ownsInstall(app,id)) return;
        updatePrefs(app).edit().remove("session").remove("submitted").remove("version").apply();
        installOwner=new java.lang.ref.WeakReference<>(null);
        if (success) clearReady();
    }
    private static void abandon(PackageInstaller installer,int id) {
        try { installer.abandonSession(id); }
        catch (RuntimeException ignored) { /* Android already finished or abandoned the session. */ }
    }

    static Intent buildInstallIntent(Context context, File apk) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".updates", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private static void launchInteractive(java.lang.ref.WeakReference<MainActivity> owner,ReadyUpdate update) {
        MainActivity activity=owner.get();
        if (activity==null) return;
        post(activity,() -> {
            if (!activity.canShowUpdate() || busy() || update!=ready) return;
            try { activity.startActivity(buildInstallIntent(activity,update.apk)); }
            catch (RuntimeException e) {
                Log.i("SecretaryFlow","update_install_launch_failed type="+e.getClass().getSimpleName());
                activity.toast("Could not open the installer. Tap Install to try again.");
            }
        });
    }

    static File apkFile(Context app, long versionCode) {
        return new File(new File(app.getCacheDir(), "updates"), "Phone-AI-" + versionCode + ".apk");
    }

    static boolean matchesSha256(File file, String expectedHex) throws IOException {
        if (file.length()>MAX_APK_BYTES) return false;
        MessageDigest md = sha256Digest();
        byte[] buf = new byte[16384];
        try (FileInputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
        }
        return hex(md.digest()).equalsIgnoreCase(expectedHex);
    }

    private static void cleanupOldApks(Context app, long maxCodeToDelete) {
        File dir = new File(app.getCacheDir(), "updates");
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.endsWith(".part")) { f.delete(); continue; }
            if (name.startsWith("Phone-AI-") && name.endsWith(".apk")) {
                try {
                    long code = Long.parseLong(name.substring(9, name.length() - 4));
                    if (code <= maxCodeToDelete) f.delete();
                } catch (NumberFormatException ignored) { f.delete(); }
            }
        }
    }

    private static void clearReady() {
        ready=null;
    }

    private static void post(Activity activity, Runnable action) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }

    private static MessageDigest sha256Digest() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }
}
