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
    @Test public void handwritingDownloadsCannotReplaceTheUpdateJob() {
        Application application=RuntimeEnvironment.getApplication();
        assertTrue(application instanceof androidx.work.Configuration.Provider);
        var config=((androidx.work.Configuration.Provider)application).getWorkManagerConfiguration();
        assertTrue(config.getMinJobSchedulerId()>UpdateJobService.JOB_ID);
        assertTrue(config.getMaxJobSchedulerId()-config.getMinJobSchedulerId()>=1000);
    }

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
        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace("\"versionCode\":13", "\"versionCode\":13.5")));
        assertThrows(IOException.class, () -> AppUpdater.parseManifest(
                json.replace("v1.1.4.1/", "v1.1.4.1/../")));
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
        // Verify merged manifest declares permissions required for silent updates & JobScheduler connectivity constraint.
        android.content.pm.PackageInfo info = app.getPackageManager().getPackageInfo(
                app.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS);
        java.util.List<String> perms = info.requestedPermissions == null
                ? java.util.Collections.emptyList()
                : java.util.Arrays.asList(info.requestedPermissions);
        assertTrue("Missing ACCESS_NETWORK_STATE", perms.contains(android.Manifest.permission.ACCESS_NETWORK_STATE));
        assertTrue("Missing REQUEST_INSTALL_PACKAGES", perms.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES));
        assertTrue("Missing UPDATE_PACKAGES_WITHOUT_USER_ACTION", perms.contains(android.Manifest.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION));
    }

    @Test public void backgroundConfirmationIsDeferredAndStaleSessionCannotClearIt() throws Exception {
        UpdateInstallReceiver receiver = new UpdateInstallReceiver();
        var installer=app.getPackageManager().getPackageInstaller();
        int session=installer.createSession(AppUpdater.createSessionParams(app,1024));
        var prefs=app.getSharedPreferences("app_updates",android.content.Context.MODE_PRIVATE);
        prefs.edit().putInt("session",session).putLong("version",21L).commit();
        Intent stale=new Intent(UpdateInstallReceiver.COMPLETE)
                .putExtra(UpdateInstallReceiver.EXPECTED_SESSION,session)
                .putExtra(PackageInstaller.EXTRA_SESSION_ID,session+1)
                .putExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_SUCCESS);
        receiver.onReceive(app,stale);
        assertTrue(AppUpdater.ownsInstall(app,session));
        receiver.onReceive(app,new Intent(UpdateInstallReceiver.COMPLETE)
                .putExtra(UpdateInstallReceiver.EXPECTED_SESSION,session)
                .putExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_PENDING_USER_ACTION)
                .putExtra(Intent.EXTRA_INTENT,new Intent("test.CONFIRM_INSTALL")));
        assertNull("Background callback must never launch an activity", shadowOf(app).getNextStartedActivity());
        assertEquals(21L,prefs.getLong("interactive",-1));
        assertFalse(AppUpdater.ownsInstall(app,session));
        assertNull(installer.getSessionInfo(session));
    }

    @Test public void realHttpDownloadKeepsOriginalAfterTruncatedResponse() throws Exception {
        byte[] payload="APK-shaped fixture".getBytes(StandardCharsets.UTF_8);
        var server=new java.net.ServerSocket(0,4,java.net.InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(6000);
        var workers=java.util.concurrent.Executors.newSingleThreadExecutor();
        var served=workers.submit(() -> {
            for (int i=0;i<3;i++) {
                try (var socket=server.accept()) {
                    socket.setSoTimeout(4000);
                    var input=new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                    String request=input.readLine();
                    for (String line=input.readLine();line!=null && !line.isEmpty();line=input.readLine()) { }
                    var out=socket.getOutputStream();
                    String prefix="HTTP/1.1 200 OK\r\nConnection: close\r\n";
                    if (request.startsWith("GET /large-manifest ")) {
                        byte[] large=new byte[33000];
                        out.write((prefix+"Transfer-Encoding: chunked\r\n\r\n"+Integer.toHexString(large.length)+"\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                        out.write(large);
                        out.write("\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    } else {
                        int length=request.startsWith("GET /short ")?payload.length+100:payload.length;
                        out.write((prefix+"Content-Length: "+length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.write(payload);
                    }
                }
            }
            return null;
        });
        var client=new okhttp3.OkHttpClient.Builder().callTimeout(4,java.util.concurrent.TimeUnit.SECONDS).build();
        File target=AppUpdater.apkFile(app,21);
        try {
            String base="http://127.0.0.1:"+server.getLocalPort();
            String expected=sha256(payload);
            AppUpdater.downloadVerified(client,new AppUpdater.Release(21,"fixture",base+"/good",expected,""),target);
            assertArrayEquals(payload,java.nio.file.Files.readAllBytes(target.toPath()));
            assertThrows(IOException.class,() -> AppUpdater.downloadVerified(client,
                    new AppUpdater.Release(21,"fixture",base+"/short",expected,""),target));
            assertArrayEquals(payload,java.nio.file.Files.readAllBytes(target.toPath()));
            assertFalse(new File(target.getParentFile(),target.getName()+".part").exists());
            assertThrows(IOException.class,() -> AppUpdater.fetchManifest(client,base+"/large-manifest"));
            assertFalse(AppUpdater.matchesInstallIdentity(app,target,21));
            served.get(5,java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            server.close();
            workers.shutdownNow();
            client.connectionPool().evictAll();
        }
    }

    @Test public void manualCheckJoinsAnActiveCheckAndBothGetOneTerminalResult() throws Exception {
        var requests=new java.util.concurrent.atomic.AtomicInteger();
        var started=new java.util.concurrent.CountDownLatch(1);
        var complete=new java.util.concurrent.CountDownLatch(1);
        var client=new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            started.countDown();
            try { complete.await(8,java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(503).message("Fixture error").body(ResponseBody.create("",MediaType.get("application/json"))).build();
        }).build();
        try (var foreground=org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup();
             var background=org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup()) {
            String manifest="https://local.invalid/update.json";
            var first=new java.util.ArrayList<AppUpdater.State>();
            var manual=new java.util.ArrayList<AppUpdater.State>();
            AppUpdater.check(background.get(),false,(state,r,f,m,pressed) -> first.add(state),client,manifest);
            assertTrue(started.await(4,java.util.concurrent.TimeUnit.SECONDS));
            AppUpdater.check(foreground.get(),true,(state,r,f,m,pressed) -> { assertTrue(pressed); manual.add(state); },client,manifest);
            complete.countDown();
            for (int i=0;i<200 && manual.size()<2;i++) {
                Thread.sleep(10);
                shadowOf(android.os.Looper.getMainLooper()).idle();
            }
            assertEquals(java.util.List.of(AppUpdater.State.ERROR),first);
            assertEquals(java.util.List.of(AppUpdater.State.CHECKING,AppUpdater.State.ERROR),manual);
            assertEquals(1,requests.get());
        } finally { complete.countDown(); }
    }
}
