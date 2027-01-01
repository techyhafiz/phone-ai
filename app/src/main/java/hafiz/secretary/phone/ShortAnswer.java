package hafiz.secretary.phone;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Only armed while waiting for a name. Keep a short lead-in so quiet initial vowels survive. */
final class ShortAnswer {
    private static final int RATE=16000, LEAD=RATE/5, MAX=RATE*7/2;
    private final short[] audio=new short[MAX];
    private int length, speech, quiet, extra;
    private boolean overflow;

    void clear() {
        Arrays.fill(audio,(short)0);
        length=speech=quiet=extra=0;
        overflow=false;
    }
    boolean append(byte[] pcm) {
        return append(pcm,500);
    }
    boolean append(byte[] pcm,int pauseMs) {
        int count=pcm.length/2;
        if (count==0 || pcm.length%2!=0) return false;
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
        return quiet>=RATE*Math.max(500,Math.min(1000,pauseMs))/1000;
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

    // One short answer may be below the minimum speech duration of both listeners.
    // Extend voiced frames in place, once, without replaying a word or holding the
    // microphone open. Preserve the boundaries, the original clip and every pause.
    byte[] forListeners(byte[] pcm) {
        int samples=pcm.length/2;
        if (samples<RATE*8/100 || samples>RATE/8 || pcm.length%2!=0 || extra>=RATE/4) return pcm;
        long sum=0,power=0;
        for (int i=0;i<pcm.length;i+=2) {
            int s=(pcm[i]&255)|(pcm[i+1]<<8);
            sum+=s;
            power+=(long)s*s;
        }
        double mean=(double)sum/samples;
        if ((double)power/samples-mean*mean<=650L*650) return pcm;
        byte[] longer=stretch(pcm,0);
        int added=(longer.length-pcm.length)/2;
        if (added<=0 || extra+added>RATE/4) return pcm;
        extra+=added;
        return longer;
    }

    // A second view of a sub-second answer for the same, single recognition
    // request. Overlap adjacent periods instead of lowering the speaker's pitch.
    // This is NOT a separate vote. The original is always sent unchanged.
    static byte[] slowerView(byte[] original) {
        if (original==null || original.length<44+RATE/2 || original.length>44+RATE*5/2
                || original.length%2!=0) return null;
        // The first reading always sees the unmodified clip. The slowed view
        // suppresses stationary room noise measured in the trailing quiet period.
        // Keep the attack and coda intact via a 30 ms lookahead and release.
        byte[] filtered=original.clone();
        softenBackground(filtered);
        byte[] view=stretch(filtered,44);
        Arrays.fill(filtered,(byte)0);
        return view;
    }
    private static void softenBackground(byte[] wav) {
        var samples=ByteBuffer.wrap(wav,44,wav.length-44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        final int step=RATE/100;
        int n=samples.remaining(),count=(n+step-1)/step;
        double[] levels=new double[count];
        for (int i=0;i<count;i++) {
            int start=i*step,end=Math.min(n,start+step);
            double total=0;
            for (int j=start;j<end;j++) {
                int v=samples.get(j);
                total+=(long)v*v;
            }
            levels[i]=Math.sqrt(total/(end-start));
        }
        double[] tail=Arrays.copyOfRange(levels,count-10,count);
        Arrays.sort(tail);
        double floor=tail[4];
        if (floor<8) return;
        double gain=1;
        for (int i=0;i<count;i++) {
            double local=0;
            for (int j=Math.max(0,i-3);j<=Math.min(i+3,count-1);j++)
                local=Math.max(local,levels[j]);
            double target=Math.max(.24,Math.min(1,(local/floor-1)*.7));
            int start=i*step,end=Math.min(n,start+step);
            for (int j=start;j<end;j++) {
                double g=gain+(target-gain)*(j-start+1)/(end-start);
                samples.put(j,(short)Math.round(samples.get(j)*g));
            }
            gain=target;
        }
    }
    private static byte[] stretch(byte[] original,int offset) {
        int samples=(original.length-offset)/2;
        short[] in=new short[samples];
        ByteBuffer.wrap(original,offset,original.length-offset).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(in);
        final int hop=240, radius=88;
        short[] out=new short[samples*3/2+2*hop];
        System.arraycopy(in,0,out,0,hop*2);
        int dst=hop,last=0;
        for (;dst*2/3+hop*2+radius<samples;dst+=hop) {
            int target=dst*2/3, best=target;
            double high=0;
            for (int pos=Math.max(last+1,target-radius);pos<=target+radius;pos+=2) {
                double sum=0,a=1,b=1;
                for (int j=0;j<hop;j+=2) {
                    double x=in[pos+j],y=out[dst+j];
                    sum+=x*y;
                    a+=x*x;
                    b+=y*y;
                }
                double correlation=sum/Math.sqrt(a*b);
                if (correlation>high) { high=correlation; best=pos; }
            }
            for (int j=0;j<hop;j++)
                out[dst+j]=(short)((out[dst+j]*(hop-j)+in[best+j]*j)/hop);
            System.arraycopy(in,best+hop,out,dst+hop,hop);
            last=best;
        }
        int tail=samples-last-hop*2, count=dst+hop+tail;
        System.arraycopy(in,last+hop*2,out,dst+hop,tail);
        ByteBuffer copy=ByteBuffer.allocate(offset+count*2).order(ByteOrder.LITTLE_ENDIAN);
        if (offset!=0) {
            copy.put(original,0,44);
            copy.putInt(4,36+count*2).putInt(40,count*2);
        }
        copy.asShortBuffer().put(out,0,count);
        Arrays.fill(in,(short)0);
        Arrays.fill(out,(short)0);
        return copy.array();
    }
}
