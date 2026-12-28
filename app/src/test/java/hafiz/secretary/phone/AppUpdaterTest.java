package hafiz.secretary.phone;

import static org.junit.Assert.*;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import static org.robolectric.Shadows.shadowOf;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Timeout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AppUpdaterTest {
    private final Application app = RuntimeEnvironment.getApplication();

    private static String sha256(byte[] data) throws Exception {
        return AppUpdater.hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static Call.Factory fakeHttp(java.util.Map<String, byte[]> responses) {
        return request -> new Call() {
            private boolean executed;
            @Override public Request request() { return request; }
            @Override public Response execute() throws IOException {
                executed = true;
                byte[] body = responses.get(request.url().toString());
                if (body == null) {
                    return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                            .code(404).message("Not Found")
                            .body(ResponseBody.create(new byte[0], MediaType.get("application/octet-stream"))).build();
                }
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK")
                        .body(ResponseBody.create(body, MediaType.get("application/octet-stream"))).build();
            }
            @Override public void enqueue(okhttp3.Callback cb) { throw new UnsupportedOperationException(); }
            @Override public void cancel() {}
            @Override public boolean isExecuted() { return executed; }
            @Override public boolean isCanceled() { return false; }
            @Override public Timeout timeout() { return Timeout.NONE; }
            @Override public Call clone() { return this; }
        };
    }

    @Test public void parseManifestAcceptsValidGithubReleaseAndRejectsUntrustedOrBadChecksum() throws Exception {
        String validSha = sha256("fake-apk-bytes".getBytes(StandardCharsets.UTF_8));
        String validUrl = AppUpdater.ALLOWED_APK_PREFIX + "v1.1.4.1/Phone-AI.apk";
        String json = "{\"versionCode\":13,\"versionName\":\"1.1.4.1\",\"apkUrl\":\"" + validUrl
                + "\",\"sha256\":\"" + validSha + "\",\"notes\":\"Bug fixes\"}";
        AppUpdater.Release r = AppUpdater.parseManifest(json);
        assertEquals(13L, r.versionCode);
        assertEquals("1.1.4.1", r.versionName);
        assertEquals(validUrl, r.apkUrl);
        assertEquals(validSha, r.sha256);

        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace(AppUpdater.ALLOWED_APK_PREFIX, "https://evil.example.com/")));
        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace("https://", "http://")));
        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace(validSha, "not-a-valid-sha")));
        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace("\"versionCode\":13", "\"versionCode\":0")));
    }

    @Test public void downloadVerifiedSucceedsOnMatchingSha256AndDeletesCorruptPart() throws Exception {
        byte[] apkBytes = "PK\003\004sample-apk-payload".getBytes(StandardCharsets.UTF_8);
        String validSha = sha256(apkBytes);
        String apkUrl = AppUpdater.ALLOWED_APK_PREFIX + "v1.1.4.5/Phone-AI.apk";
        AppUpdater.Release release = new AppUpdater.Release(17L, "1.1.4.5", apkUrl, validSha, "");
        File target = AppUpdater.apkFile(app, 17L);
        if (target.exists()) assertTrue(target.delete());

        AppUpdater.downloadVerified(fakeHttp(java.util.Map.of(apkUrl, apkBytes)), release, target);
        assertTrue(target.isFile());
        assertTrue(AppUpdater.matchesSha256(target, validSha));

        // FileProvider.SimplePathStrategy matches POSIX '/' separators; verified on Linux CI and real Android DeviceTest.
        if (File.separatorChar == '/') {
            Intent install = AppUpdater.buildInstallIntent(app, target);
            assertEquals(Intent.ACTION_VIEW, install.getAction());
            assertEquals("application/vnd.android.package-archive", install.getType());
            assertNotNull(install.getData());
            assertTrue(install.getData().toString().contains(app.getPackageName() + ".updates"));
            assertTrue((install.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        }

        File corruptTarget = AppUpdater.apkFile(app, 18L);
        if (corruptTarget.exists()) assertTrue(corruptTarget.delete());
        AppUpdater.Release badRelease = new AppUpdater.Release(18L, "1.1.4.6", apkUrl, "0".repeat(64), "");
        assertThrows(IOException.class, () -> AppUpdater.downloadVerified(
                fakeHttp(java.util.Map.of(apkUrl, apkBytes)), badRelease, corruptTarget));
        assertFalse(corruptTarget.exists());
        assertFalse(new File(corruptTarget.getParentFile(), corruptTarget.getName() + ".part").exists());
    }

    @Test public void sessionParamsEnableZeroTapSelfUpdateOnApi31Plus() throws Exception {
        PackageInstaller.SessionParams params = AppUpdater.createSessionParams(app, 1024L);
        java.lang.reflect.Field pkgField = PackageInstaller.SessionParams.class.getField("appPackageName");
        assertEquals(app.getPackageName(), pkgField.get(params));
        java.lang.reflect.Field actionField = PackageInstaller.SessionParams.class.getField("requireUserAction");
        assertEquals(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED, actionField.getInt(params));
        int sessionId = app.getPackageManager().getPackageInstaller().createSession(params);
        assertTrue(sessionId > 0);
        app.getPackageManager().getPackageInstaller().abandonSession(sessionId);
    }

    @Test public void updateInstallReceiverLaunchesConfirmationOnlyInForeground() {
        UpdateInstallReceiver receiver = new UpdateInstallReceiver();
        Intent confirm = new Intent("com.example.CONFIRM_INSTALL");

        Intent bg = new Intent();
        bg.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION);
        bg.putExtra(UpdateInstallReceiver.EXTRA_BACKGROUND, true);
        bg.putExtra(Intent.EXTRA_INTENT, confirm);
        receiver.onReceive(app, bg);
        assertNull("Background callback must never launch an activity", shadowOf(app).getNextStartedActivity());

        Intent fg = new Intent();
        fg.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION);
        fg.putExtra(UpdateInstallReceiver.EXTRA_BACKGROUND, false);
        fg.putExtra(Intent.EXTRA_INTENT, confirm);
        receiver.onReceive(app, fg);
        Intent launched = shadowOf(app).getNextStartedActivity();
        assertNotNull("Foreground callback must fall back to confirmation prompt", launched);
        assertEquals("com.example.CONFIRM_INSTALL", launched.getAction());
        assertTrue((launched.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }
}
