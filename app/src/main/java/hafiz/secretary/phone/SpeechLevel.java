package hafiz.secretary.phone;

/** Mild, bounded gain for distant speech. Both sockets must hear the same samples. */
final class SpeechLevel {
    private double prior=1;

    void reset() { prior=1; }

    byte[] adjust(byte[] frame) {
        int count=frame.length/2;
        if (count<2 || frame.length%2!=0) return frame;
        long energy=0,sum=0;
        int peak=0;
        for (int at=0;at<frame.length;at+=2) {
            int x=(frame[at]&255)|(frame[at+1]<<8);
            sum+=x;
            energy+=(long)x*x;
            peak=Math.max(peak,Math.abs(x));
        }
        double mean=(double)sum/count;
        double rms=Math.sqrt(Math.max(0,(double)energy/count-mean*mean));
        // Leave quiet frames, steady hum and loud speech alone. Ramping over 5 ms
        // avoids an abrupt gain step at the beginning of a word.
        if (rms<550 || peak>=25000 || peak<rms*1.6) {
            reset();
            return frame;
        }
        double ceiling=Math.min(2.5,25000.0/peak);
        double target=Math.min(ceiling,Math.max(1,3000/rms));
        double start=Math.min(prior,ceiling);
        prior=target;
        if (start==1 && target==1) return frame;
        byte[] result=new byte[frame.length];
        for (int i=0;i<count;i++) {
            int at=i*2;
            double gain=start+(target-start)*Math.min(1,(i+1)/80.0);
            int x=(int)Math.round(((frame[at]&255)|(frame[at+1]<<8))*gain);
            result[at]=(byte)x;
            result[at+1]=(byte)(x>>8);
        }
        return result;
    }
}
