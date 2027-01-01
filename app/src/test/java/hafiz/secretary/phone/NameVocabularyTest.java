package hafiz.secretary.phone;

import android.app.Application;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(shadows=SecretaryTest.LocalKey.class,sdk=35)
public class NameVocabularyTest {
    private static void flush() throws Exception {
        SecretaryStore.STORAGE_IO.submit(() -> {}).get(5,TimeUnit.SECONDS);
    }
    @Test public void disabledByDefaultAndErasingAlsoInvalidatesQueuedWrites() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        SecretaryStore.prefs(app).edit().clear().commit();
        assertFalse(NameVocabulary.enabled(app));
        NameVocabulary.remember(app,"माधुरी");
        assertTrue(NameVocabulary.loaded(app).isEmpty());
        NameVocabulary.setEnabled(app,true);
        NameVocabulary.remember(app,"माधुरी");
        NameVocabulary.remember(app,"माधुरी");
        NameVocabulary.remember(app,"पाठवा");
        flush();
        assertEquals(java.util.Collections.singletonList("माधुरी"),NameVocabulary.loaded(app));
        assertFalse(SecretaryStore.prefs(app).getAll().toString().contains("माधुरी"));
        NameVocabulary.setEnabled(app,true);
        NameVocabulary.prepare(app);
        flush();
        assertEquals("माधुरी",NameVocabulary.loaded(app).get(0));
        NameVocabulary.remember(app,"गीतांजली");
        NameVocabulary.setEnabled(app,false);
        flush();
        assertFalse(SecretaryStore.prefs(app).contains("nameHintsV1"));
        assertTrue(NameVocabulary.loaded(app).isEmpty());
    }
}
