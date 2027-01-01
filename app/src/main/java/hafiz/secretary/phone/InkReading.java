package hafiz.secretary.phone;

/** Unconfirmed spellings only. The user still chooses what enters the draft. */
record InkReading(String first,String other,boolean corroborated) {
    static final InkReading EMPTY=new InkReading("","",false);
    static InkReading local(String visual,String digital) {
        return local(visual,digital,"","");
    }
    static InkReading local(String visual,String digital,String original,String smaller) {
        String[] views={visual,original,smaller};
        String best="";
        int highest=0;
        for (String word:views) {
            if (word.isEmpty()) continue;
            int votes=word.equalsIgnoreCase(digital)?1:0;
            for (String other:views) if (other.equalsIgnoreCase(word)) votes++;
            if (votes>highest) {
                best=word;
                highest=votes;
            }
        }
        if (best.isEmpty()) return new InkReading(digital,"",false);
        // Two renderings from the same reader never constitute agreement
        // between independent readers. Keep a distinct visual option available.
        String second="";
        for (String word:views) if (!word.isEmpty() && !word.equalsIgnoreCase(best)) {
            second=word;
            break;
        }
        boolean same=best.equalsIgnoreCase(digital);
        if (second.isEmpty() && !same) second=digital;
        return new InkReading(best,second,same);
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
