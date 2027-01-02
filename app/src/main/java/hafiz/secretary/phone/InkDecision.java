package hafiz.secretary.phone;

/**
 * One handwriting scan. All callbacks are on the UI thread and can be delivered
 * in either order. The conversation has heard other names. It may help rank
 * evidence from this pad, but is never a source of new spellings.
 */
final class InkDecision {
    static final long SOFT_MS=3200;
    private InkReading local;
    private String[] independent;
    private String conversational="";
    private boolean elapsed, offered;

    InkReading device(InkReading result) {
        if (local!=null) return null;
        local=result;
        return evaluate();
    }
    InkReading remote(String text,boolean inCall) {
        if (independent!=null) return null;
        String[] parsed=NoticeDetail.wordReadings(text);
        if (inCall) {
            if (parsed.length==1) conversational=parsed[0];
            independent=new String[0];
        } else independent=parsed;
        return evaluate();
    }
    InkReading softDeadline() {
        elapsed=true;
        return evaluate();
    }
    boolean complete() { return local!=null && independent!=null; }
    boolean offered() { return offered; }
    boolean hasRemoteEvidence() { return independent!=null && independent.length>0; }

    private InkReading evaluate() {
        if (offered) return null;
        // A slow independent reader must not strand a useful result. An empty
        // answer, or a guess drawn only from the call, must wait for the other
        // reader's own bounded timeout.
        if (!complete() && !(elapsed && (hasRemoteEvidence() ||
                (local!=null && !local.first().isEmpty())))) return null;
        offered=true;
        InkReading read=local==null ? InkReading.EMPTY : local;
        if (hasRemoteEvidence())
            return read.withOnline(independent[0],independent.length>1?independent[1]:"");
        if (!read.corroborated() && !conversational.isEmpty() && conversational.equalsIgnoreCase(read.other()))
            return new InkReading(read.other(),read.first(),false);
        return read;
    }
    // A late independent answer may fill an unused second button. Never
    // replace or swap a visible button under the user's finger.
    void alternatives(java.util.function.Consumer<String> offer) {
        if (!complete() || !offered) return;
        for (String value:independent) offer.accept(value);
        if (!local.first().isEmpty()) offer.accept(local.first());
        if (!local.other().isEmpty()) offer.accept(local.other());
    }
}
