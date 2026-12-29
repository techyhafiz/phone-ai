package hafiz.secretary.phone;

import java.util.ArrayDeque;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Holds the start of a reply until its transcript can support an explicit English choice. */
final class EnglishReply {
    enum State { WAITING, ACCEPTED, REJECTED }

    private static final Pattern ENGLISH=Pattern.compile("[a-zA-Z]{2,}");
    private static final Pattern DEVANAGARI=Pattern.compile("[\\p{IsDevanagari}&&[\\p{L}\\p{M}]]+");
    private static final int AUDIO_LIMIT=96_000;
    private final StringBuilder text=new StringBuilder();
    private final ArrayDeque<byte[]> audio=new ArrayDeque<>();
    private int bytes;
    private State state=State.WAITING;

    State state() { return state; }
    boolean hasAudio() { return !audio.isEmpty(); }
    void reset() {
        state=State.WAITING;
        text.setLength(0);
        audio.clear();
        bytes=0;
    }

    private static int words(Pattern pattern,CharSequence text) {
        int count=0;
        var matcher=pattern.matcher(text);
        while (matcher.find()) count++;
        return count;
    }

    State heard(String delta) {
        if (state!=State.WAITING) return state;
        text.append(delta,0,Math.min(delta.length(),Math.max(0,320-text.length())));
        int latin=words(ENGLISH,text), nativeWords=words(DEVANAGARI,text);
        if (nativeWords>=2 && nativeWords>=latin) reject();
        else if (latin>=3 && latin>nativeWords) state=State.ACCEPTED;
        return state;
    }

    State finishShortReply() {
        if (state==State.WAITING) {
            int latin=words(ENGLISH,text);
            if (latin>0 && latin>words(DEVANAGARI,text)) state=State.ACCEPTED;
            else reject();
        }
        return state;
    }

    void buffer(byte[] pcm) {
        if (state!=State.WAITING || bytes+pcm.length>AUDIO_LIMIT) return;
        audio.addLast(pcm);
        bytes+=pcm.length;
    }

    void drain(Consumer<byte[]> play) {
        while (!audio.isEmpty()) play.accept(audio.removeFirst());
        bytes=0;
    }

    private void reject() {
        state=State.REJECTED;
        audio.clear();
        bytes=0;
    }
}
