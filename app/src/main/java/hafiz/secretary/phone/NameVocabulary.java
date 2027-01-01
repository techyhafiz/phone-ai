package hafiz.secretary.phone;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONException;

/** Optional device-only index. No microphone recordings or unconfirmed candidates are saved. */
final class NameVocabulary {
    private static final String ENABLED="nameHintsOn",RECORD="nameHintsV1";
    private static final int LIMIT=96;
    private static long generation;
    private static SharedPreferences owner;
    private static List<String> cache;
    private static boolean loading;
    static boolean enabled(Context c) { return SecretaryStore.prefs(c).getBoolean(ENABLED,false); }

    static synchronized void setEnabled(Context c,boolean enabled) {
        generation++;
        cache=null;
        loading=false;
        owner=null;
        SharedPreferences.Editor editor=SecretaryStore.prefs(c).edit().putBoolean(ENABLED,enabled);
        if (!enabled) editor.remove(RECORD);
        editor.apply();
    }
    static synchronized List<String> loaded(Context c) {
        return cache!=null && owner==SecretaryStore.prefs(c) && enabled(c) ? cache : Collections.emptyList();
    }
    private static List<String> read(SharedPreferences preferences) throws IOException,JSONException {
        String sealed=preferences.getString(RECORD,"");
        List<String> list=new ArrayList<>();
        if (sealed.isEmpty()) return list;
        JSONArray items=new JSONArray(NoticeVault.read(RECORD,sealed));
        for (int i=0;i<items.length() && i<LIMIT;i++) {
            String name=items.getString(i);
            if (!name.isEmpty() && name.equals(NoticeDetail.spokenName(name))) list.add(name);
        }
        return list;
    }
    static synchronized void prepare(Context c) {
        SharedPreferences p=SecretaryStore.prefs(c);
        if (!enabled(c) || loading || owner==p && cache!=null) return;
        long epoch=generation;
        loading=true;
        SecretaryStore.STORAGE_IO.execute(() -> {
            try {
                List<String> names=read(p);
                synchronized (NameVocabulary.class) {
                    if (epoch==generation && p.getBoolean(ENABLED,false)) {
                        owner=p;
                        cache=Collections.unmodifiableList(names);
                    }
                }
            } catch (IOException | JSONException unavailable) {
                android.util.Log.i("SecretaryFlow","name_vocabulary_unavailable");
            } finally {
                synchronized (NameVocabulary.class) {
                    if (epoch==generation) loading=false;
                }
            }
        });
    }
    static synchronized void remember(Context c,String name) {
        if (!enabled(c) || name==null || name.isEmpty() || !name.equals(NoticeDetail.spokenName(name))) return;
        SharedPreferences p=SecretaryStore.prefs(c);
        long epoch=generation;
        SecretaryStore.STORAGE_IO.execute(() -> {
            try {
                synchronized (NameVocabulary.class) {
                    if (epoch!=generation || !p.getBoolean(ENABLED,false)) return;
                }
                List<String> values=read(p);
                values.removeIf(name::equalsIgnoreCase);
                values.add(0,name);
                if (values.size()>LIMIT) values.remove(values.size()-1);
                String sealed=NoticeVault.seal(RECORD,new JSONArray(values).toString());
                synchronized (NameVocabulary.class) {
                    if (epoch!=generation || !p.getBoolean(ENABLED,false)) return;
                    p.edit().putString(RECORD,sealed).apply();
                    owner=p;
                    cache=Collections.unmodifiableList(values);
                }
            } catch (IOException | JSONException unavailable) {
                android.util.Log.i("SecretaryFlow","name_vocabulary_unavailable");
            }
        });
    }
}
