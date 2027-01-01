package hafiz.secretary.phone;

/** Local boundaries for missing transcript recovery only. Never removes PCM from either socket. */
final class SpeechBoundary {
    enum Event { NONE, START, IDLE }
    private static final int RATE=16_000;
    private int voiced,quiet;
    private boolean inSpeech;

    void reset() { voiced=quiet=0; inSpeech=false; }
    Event observe(byte[] pcm) {
        int samples=pcm.length/2;
        if (samples==0) return Event.NONE;
        long sum=0,power=0;
        for (int i=0;i<samples;i++) {
            int v=(pcm[i*2]&255)|(pcm[i*2+1]<<8);
            sum+=v;
            power+=(long)v*v;
        }
        double mean=(double)sum/samples;
        if ((double)power/samples-mean*mean>650L*650) {
            quiet=0;
            voiced=Math.min(RATE,voiced+samples);
            if (!inSpeech && voiced>=RATE/10) {
                inSpeech=true;
                return Event.START;
            }
        } else if (!inSpeech) voiced=0;
        else {
            quiet+=samples;
            // Let server endpointing finish before asking Transcribe to drain a stalled turn.
            if (quiet>=RATE*9/10) {
                boolean complete=voiced>=RATE/5;
                reset();
                if (complete) return Event.IDLE;
            }
        }
        return Event.NONE;
    }
}
