package hafiz.secretary.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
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
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addNetworkInterceptor(chain -> {
                Request req = chain.request();
                if (!"https".equalsIgnoreCase(req.url().scheme()))
                    throw new IOException("HTTPS required for app updates");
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
    private static volatile boolean inFlight;
    private static volatile Release readyRelease;
    private static volatile File readyApk;
    private static volatile long autoPromptedVersion;
    private static volatile boolean awaitingInstallPermission;

    private AppUpdater() {}

    static Release readyRelease() { return readyRelease; }
    static File readyApk() { return readyApk; }

    static Release parseManifest(String raw) throws IOException {
        try {
            JSONObject obj = new JSONObject(raw);
            long code = obj.optLong("versionCode", 0);
            String name = obj.optString("versionName", "").trim();
            String url = obj.optString("apkUrl", "").trim();
            String sha = obj.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
            String notes = obj.optString("notes", "").trim();
            if (code <= 0 || name.isEmpty()) throw new IOException("Invalid release version");
            if (!url.startsWith(ALLOWED_APK_PREFIX) || !url.endsWith(".apk"))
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
        if (readyRelease != null && readyApk != null && readyApk.isFile()) {
            if (readyRelease.versionCode > current) {
                listener.onUpdateState(State.READY, readyRelease, readyApk, null, false);
                if (now - lastCheckAt < AUTO_CHECK_INTERVAL_MS) return;
            } else {
                clearReady();
            }
        }
        if (inFlight || (lastCheckAt != 0 && now - lastCheckAt < AUTO_CHECK_INTERVAL_MS)) return;
        check(activity, false, listener, HTTP, MANIFEST_URL);
    }

    static void manualCheck(MainActivity activity, Listener listener) {
        if (inFlight) {
            listener.onUpdateState(State.CHECKING, null, null, "Checking for updates…", true);
            return;
        }
        check(activity, true, listener, HTTP, MANIFEST_URL);
    }

    static void check(Activity activity, boolean manual, Listener listener, Call.Factory http, String manifestUrl) {
        Context app = activity.getApplicationContext();
        long installed = installedVersionCode(app);
        inFlight = true;
        lastCheckAt = SystemClock.elapsedRealtime();
        if (manual) listener.onUpdateState(State.CHECKING, null, null, "Checking for updates…", true);
        UPDATE_IO.execute(() -> {
            try {
                cleanupOldApks(app, installed);
                Release latest = fetchManifest(http, manifestUrl);
                if (latest.versionCode <= installed) {
                    clearReady();
                    post(activity, () -> listener.onUpdateState(State.UP_TO_DATE, latest, null,
                            "You're on the latest version (" + installedVersionName(app) + ")", manual));
                    return;
                }
                File target = apkFile(app, latest.versionCode);
                if (!target.isFile() || !matchesSha256(target, latest.sha256)) {
                    post(activity, () -> listener.onUpdateState(State.DOWNLOADING, latest, null,
                            "Downloading update " + latest.versionName + "…", manual));
                    downloadVerified(http, latest, target);
                }
                readyRelease = latest;
                readyApk = target;
                cleanupOldApks(app, latest.versionCode - 1);
                Log.i("SecretaryFlow", "update_ready code=" + latest.versionCode + " name=" + latest.versionName);
                post(activity, () -> listener.onUpdateState(State.READY, latest, target, null, manual));
            } catch (IOException | RuntimeException e) {
                Log.i("SecretaryFlow", "update_check_failed err=" + e.getClass().getSimpleName());
                post(activity, () -> listener.onUpdateState(State.ERROR, null, null,
                        "Couldn't check for updates right now", manual));
            } finally {
                inFlight = false;
            }
        });
    }

    static Release fetchManifest(Call.Factory http, String manifestUrl) throws IOException {
        Request req = new Request.Builder()
                .url(manifestUrl)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .build();
        try (Response res = http.newCall(req).execute()) {
            if (!res.isSuccessful() || res.body() == null)
                throw new IOException("Manifest HTTP " + res.code());
            return parseManifest(res.body().string());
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
            if (body == null) throw new IOException("Empty APK body");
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
            if (!actual.equalsIgnoreCase(release.sha256)) {
                part.delete();
                throw new IOException("APK checksum mismatch");
            }
            if (target.exists() && !target.delete()) throw new IOException("Could not replace old APK");
            if (!part.renameTo(target)) throw new IOException("Could not finalize APK");
        } finally {
            if (part.exists()) part.delete();
        }
    }

    static boolean shouldAutoPrompt(Release release) {
        if (release == null) return false;
        if (autoPromptedVersion == release.versionCode) return false;
        autoPromptedVersion = release.versionCode;
        return true;
    }

    static void install(Activity activity, File apk, Release release) {
        if (apk == null || !apk.isFile() || activity.isFinishing() || activity.isDestroyed()) return;
        if (SecretaryCallService.ongoing() || PhoneService.current() != null) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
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
        launchSystemInstaller(activity, apk);
    }

    static void resumePendingInstall(Activity activity) {
        if (!awaitingInstallPermission) return;
        awaitingInstallPermission = false;
        File apk = readyApk;
        if (apk != null && apk.isFile() && activity.getPackageManager().canRequestPackageInstalls()) {
            launchSystemInstaller(activity, apk);
        }
    }

    static Intent buildInstallIntent(Context context, File apk) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".updates", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private static void launchSystemInstaller(Activity activity, File apk) {
        try {
            activity.startActivity(buildInstallIntent(activity, apk));
        } catch (RuntimeException e) {
            Log.i("SecretaryFlow", "update_install_launch_failed err=" + e.getClass().getSimpleName());
        }
    }

    static File apkFile(Context app, long versionCode) {
        return new File(new File(app.getCacheDir(), "updates"), "Phone-AI-" + versionCode + ".apk");
    }

    static boolean matchesSha256(File file, String expectedHex) throws IOException {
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
        readyRelease = null;
        readyApk = null;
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
