package hafiz.secretary.phone;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.os.Build;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DeviceTest {
    @Test public void encryptedNoticeOpensThroughTheWhatsappShareUri() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();
        var prefs=SecretaryStore.prefs(app);
        int last=SecretaryStore.last(app), next=prefs.getInt("next",0);
        String draft=prefs.getString("privateDraft",null), legacy=prefs.getString("draft",null);
        String checks=prefs.getString("draftChecks",null);
        int saved=SecretaryStore.save(app,"नमुना सूचना\nही PDF चाचणी आहे.",false,() -> true);
        try {
            Intent share=SecretaryStore.pdfIntent(app,saved,true);
            Uri uri=share.getClipData().getItemAt(0).getUri();
            try (var original=new android.graphics.pdf.PdfRenderer(
                    app.getContentResolver().openFileDescriptor(uri,"r"))) {
                assertEquals(1,original.getPageCount());
            }
            try (java.io.InputStream pdf=app.getContentResolver().openInputStream(uri)) {
                assertEquals(saved,SecretaryStore.verify(app,pdf));
            }
            try (java.io.DataInputStream disk=new java.io.DataInputStream(new java.io.FileInputStream(SecretaryStore.pdf(app,saved)))) {
                byte[] header=new byte[4];
                disk.readFully(header);
                assertFalse(java.util.Arrays.equals(new byte[]{37,80,68,70},header));
            }
        } finally {
            SecretaryStore.pdf(app,saved).delete();
            var restore=prefs.edit().remove("notice"+saved).putInt("last",last)
                    .putString("privateDraft",draft).putString("draft",legacy).putString("draftChecks",checks);
            if (next==0) restore.remove("next"); else restore.putInt("next",next);
            restore.commit();
        }
    }
    @Test public void exportedNoticeCanBeOpenedByAndroid() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();
        java.io.File sample=java.io.File.createTempFile("notice-test-", ".pdf",app.getCacheDir());
        try {
            StringBuilder body=new StringBuilder("सूचना\n");
            for (int i=0;i<45;i++) body.append("पुनर्विकासाबाबत बैठक\n");
            Letterhead pages=new Letterhead(app,1,"01/01/2027",body.toString(),false);
            pages.write(sample);
            try (var pdf=new android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(
                    sample,android.os.ParcelFileDescriptor.MODE_READ_ONLY))) {
                assertEquals(pages.pages.size(),pdf.getPageCount());
                assertTrue(pdf.getPageCount()>1);
                try (var first=pdf.openPage(0)) {
                    assertEquals(612,first.getWidth());
                    assertEquals(792,first.getHeight());
                }
            }
        } finally { sample.delete(); }
    }
    @Test public void letterheadPdfUsesStandardDeviceRgbWithoutBrokenType3Fonts() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();
        java.io.File pdfFile=java.io.File.createTempFile("letterhead-check-",".pdf",app.getCacheDir());
        android.graphics.Bitmap ink=android.graphics.Bitmap.createBitmap(240,90,android.graphics.Bitmap.Config.ARGB_8888);
        ink.eraseColor(android.graphics.Color.TRANSPARENT);
        android.graphics.Paint p=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xff182f67); p.setStrokeWidth(6); p.setStyle(android.graphics.Paint.Style.STROKE);
        new android.graphics.Canvas(ink).drawLine(20,55,220,35,p);
        android.graphics.Bitmap savedInk=SecretaryStore.loadInk(app);
        boolean hadInk=savedInk!=null;
        if (!hadInk) SecretaryStore.saveInk(app,ink);
        try {
            String body="सूचना\n\nसर्व सभासदांना कळविण्यात येते की, उद्या संध्याकाळी ५:०० वाजता सोसायटीच्या ऑफिसमध्ये बैठक आहे.";
            Letterhead l=new Letterhead(app,99,"28/12/2026",body,true);
            l.write(pdfFile);
            String raw=new String(java.nio.file.Files.readAllBytes(pdfFile.toPath()),java.nio.charset.StandardCharsets.ISO_8859_1);
            assertTrue("Must start with PDF 1.4 header",raw.startsWith("%PDF-1.4"));
            assertTrue("Must embed standard DeviceRGB DCTDecode images",raw.contains("/ColorSpace /DeviceRGB") && raw.contains("/Filter /DCTDecode"));
            assertFalse("Must not emit Skia Type3 variable fonts",raw.contains("/Subtype /Type3"));
            assertFalse("Must not emit ICCBased/SMask streams",raw.contains("/ICCBased") || raw.contains("/SMask"));
            try (var r=new android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(
                    pdfFile,android.os.ParcelFileDescriptor.MODE_READ_ONLY));
                 var page=r.openPage(0)) {
                assertEquals(612,page.getWidth());
                assertEquals(792,page.getHeight());
                android.graphics.Bitmap out=android.graphics.Bitmap.createBitmap(612,792,android.graphics.Bitmap.Config.ARGB_8888);
                out.eraseColor(android.graphics.Color.WHITE);
                page.render(out,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                int redLogo=0, darkText=0, pureBlackLogo=0;
                for (int x=90;x<154;x++) for (int y=72;y<136;y++) {
                    int px=out.getPixel(x,y);
                    if (android.graphics.Color.red(px)-android.graphics.Color.blue(px)>50) redLogo++;
                    if (android.graphics.Color.red(px)<15 && android.graphics.Color.green(px)<15 && android.graphics.Color.blue(px)<15) pureBlackLogo++;
                }
                for (int x=90;x<500;x++) for (int y=180;y<260;y++) {
                    int px=out.getPixel(x,y);
                    if (android.graphics.Color.red(px)<80 && android.graphics.Color.green(px)<80 && android.graphics.Color.blue(px)<80) darkText++;
                }
                assertTrue("Ganesha logo should have red pixels",redLogo>200);
                assertTrue("Ganesha logo must not be a black box",pureBlackLogo<50);
                assertTrue("Body text must render visibly",darkText>100);
                out.recycle();
            }
        } finally {
            pdfFile.delete();
            if (!hadInk) SecretaryStore.deleteInk(app);
            if (savedInk!=null) savedInk.recycle();
            ink.recycle();
        }
    }
    private static View find(View v, String text) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (text.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())
                || v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) v;
            for (int i = 0; i < children.getChildCount(); i++) {
                View result = find(children.getChildAt(i), text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static View require(MainActivity activity, String label) {
        View v = find(activity.getWindow().getDecorView(), label);
        assertNotNull("Expected visible view " + label, v);
        return v;
    }

    static void tapCall(MainActivity activity) {
        View call = require(activity, "Call");
        while (!call.isClickable()) call = (View) call.getParent();
        assertTrue(call.performClick());
    }

    @Test public void launcherIdentityAndIcon() throws Exception {
        Context app = ApplicationProvider.getApplicationContext();
        var pm = app.getPackageManager();
        boolean preview=app.getPackageName().equals("hafiz.secretary.phone.preview");
        assertEquals(preview?"hafiz.secretary.phone.preview":"hafiz.secretary.phone", app.getPackageName());
        Intent launcher = pm.getLaunchIntentForPackage(app.getPackageName());
        assertNotNull(launcher);
        assertEquals(MainActivity.class.getName(), launcher.getComponent().getClassName());
        var entry = pm.getActivityInfo(launcher.getComponent(), 0);
        assertEquals(preview?"Phone AI":"Phone", entry.loadLabel(pm).toString());
        AdaptiveIconDrawable icon = (AdaptiveIconDrawable) app.getDrawable(entry.getIconResource());
        assertNotNull(icon.getBackground());
        assertNotNull(icon.getForeground());
        if (Build.VERSION.SDK_INT >= 33) assertNotNull(icon.getMonochrome());
    }

    @Test public void deepLinkCanBeEditedWithoutCalling() {
        Intent dial = new Intent(ApplicationProvider.getApplicationContext(), MainActivity.class)
                .setAction(Intent.ACTION_DIAL).setData(Uri.fromParts("tel", "+1 415 555 0101", null));
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(dial)) {
            screen.onActivity(a -> {
                require(a, "+14155550101");
                require(a, "Delete digit").performClick();
                require(a, "2 ABC").performClick();
                require(a, "+14155550102");
                require(a, "Delete digit").performLongClick();
                require(a, "0 +").performLongClick();
                require(a, "3 DEF").performClick();
                require(a, "+3");
                require(a, "Hide keypad").performClick();
                require(a, "Keypad");
            });
        }
    }

    @Test public void tabsAndKeypadRemainReachable() {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(a -> {
                for (String label : new String[]{"Contacts", "Recents", "Keypad"}) {
                    View tab = (View) require(a, label).getParent();
                    tab.performClick();
                    assertTrue(tab.isSelected());
                    if (label.equals("Recents")) {
                        require(a, "Open favorites and frequently dialed").performClick();
                        require(a, "Close favorites").performClick();
                    } else {
                        assertNull(find(a.getWindow().getDecorView(), "Open favorites and frequently dialed"));
                    }
                }
                require(a, "Call");
                require(a, "Hide keypad").performClick();
                require(a, "Open favorites and frequently dialed");
            });
        }
    }

    @Test public void updateApkUsesFileProviderContentUri() throws Exception {
        Context app = ApplicationProvider.getApplicationContext();
        java.io.File apk = AppUpdater.apkFile(app, 99999L);
        apk.getParentFile().mkdirs();
        java.nio.file.Files.write(apk.toPath(), "test-apk".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            Intent install = AppUpdater.buildInstallIntent(app, apk);
            assertEquals(Intent.ACTION_VIEW, install.getAction());
            assertEquals("application/vnd.android.package-archive", install.getType());
            assertNotNull(install.getData());
            assertEquals("content", install.getData().getScheme());
            assertEquals(app.getPackageName() + ".updates", install.getData().getAuthority());
            assertTrue((install.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        } finally {
            apk.delete();
        }
    }
}
