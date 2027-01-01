package hafiz.secretary.phone;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;

/** Process-wide backoff for the configured account. No credentials, PCM or text are retained. */
final class ReaderAvailability {
    private static volatile ReaderAvailability current=new ReaderAvailability();
    static ReaderAvailability current() { return current; }
    static void keyChanged() { current=new ReaderAvailability(); }

    private record Backoff(long until,int attempts) {}
    private final HashMap<String,Backoff> models=new HashMap<>();
    synchronized boolean available(String model,long now) {
        Backoff b=models.get(model);
        return b==null || now>=b.until;
    }
    static long retryMs(String retry,long wallTime) {
        if (retry==null) return 0;
        try { return Math.min(86400,Math.max(0,Long.parseLong(retry.trim())))*1000; }
        catch (NumberFormatException ignored) {
            try {
                long when=ZonedDateTime.parse(retry.trim(),DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli();
                return Math.min(86400000,Math.max(0,when-wallTime));
            } catch (RuntimeException malformed) { return 0; }
        }
    }
    synchronized void response(String model,int code,String retry,long now,long wallTime) {
        Backoff old=models.get(model);
        if (code>=200 && code<300) {
            if (available(model,now)) models.remove(model);
            return;
        }
        if (code!=429 && code!=503) return;
        int count=old==null || now>old.until+900000 ? 0 : Math.min(4,old.attempts+1);
        long delay=retryMs(retry,wallTime);
        if (delay==0) delay=(code==429?60000L:15000L)<<count;
        models.put(model,new Backoff(Math.max(old==null?0:old.until,now+delay),count));
    }
}
