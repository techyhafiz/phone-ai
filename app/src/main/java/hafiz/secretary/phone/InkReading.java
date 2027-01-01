package hafiz.secretary.phone;

/** Unconfirmed spellings only. The user still chooses what enters the draft. */
record InkReading(String first,String other,boolean corroborated) {
    static final InkReading EMPTY=new InkReading("","",false);
    static InkReading local(String visual,String digital) {
        boolean same=!visual.isEmpty() && visual.equalsIgnoreCase(digital);
        return new InkReading(visual.isEmpty()?digital:visual,same || visual.isEmpty()?"":digital,same);
    }
    InkReading withOnline(String online,String alternative) {
        if (online.isEmpty()) return this;
        boolean agrees=online.equalsIgnoreCase(first) || online.equalsIgnoreCase(other);
        if (!alternative.isEmpty() && !agrees && alternative.equalsIgnoreCase(first))
            return new InkReading(alternative,online,true);
        if (!alternative.isEmpty()) return new InkReading(online,alternative,agrees);
        // Do not turn a random stroke-order guess into a second option when
        // image and cloud recognition have already agreed.
        return new InkReading(online,agrees?"":first,agrees);
    }
}
