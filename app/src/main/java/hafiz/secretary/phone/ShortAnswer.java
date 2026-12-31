package hafiz.secretary.phone;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Only armed while waiting for a name. Keep a short lead-in so quiet initial vowels survive. */
final class ShortAnswer {
    private static final int RATE=16000, LEAD=RATE/5, MAX=RATE*3;
    private final short[] audio=new short[MAX];
    private int length, speech, quiet;
    private boolean overflow;

    void clear() {
        Arrays.fill(audio,(short)0);
        length=speech=quiet=0;
        overflow=false;
    }
    boolean append(byte[] pcm) {
        int count=pcm.length/2;
        if (count==0) return false;
        long energy=0;
        for (int i=0;i<count;i++) {
            short value=(short)((pcm[i*2]&255)|(pcm[i*2+1]<<8));
            energy+=(long)value*value;
            if (length<MAX) audio[length++]=value;
            else overflow=true;
        }
        if (energy/count>650L*650) {
            speech+=count;
            quiet=0;
        } else if (speech<RATE/10) {
            speech=0;
            if (length>LEAD) {
                System.arraycopy(audio,length-LEAD,audio,0,LEAD);
                length=LEAD;
            }
        } else quiet+=count;
        return quiet>=RATE/2;
    }

    byte[] wav() {
        if (overflow || speech<RATE/6 || speech>RATE*2 || quiet<RATE/2) return null;
        int end=length-quiet+RATE/5, samples=end+RATE/10;
        int peak=1;
        for (int i=0;i<end;i++) peak=Math.max(peak,Math.abs((int)audio[i]));
        double gain=Math.max(1,Math.min(4,26000.0/peak));
        ByteBuffer out=ByteBuffer.allocate(44+samples*2).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x46464952).putInt(36+samples*2).putInt(0x45564157).putInt(0x20746d66);
        out.putInt(16).putShort((short)1).putShort((short)1).putInt(RATE).putInt(RATE*2)
                .putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(samples*2);
        out.position(44+2*(samples-end));
        for (int i=0;i<end;i++) out.putShort((short)Math.round(audio[i]*gain));
        return out.array();
    }
}
