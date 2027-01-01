package hafiz.secretary.phone;

import java.util.*;

/** Unconfirmed spellings only. The user still chooses what enters the draft. */
record InkReading(String first,String other,boolean corroborated) {
    static final InkReading EMPTY=new InkReading("","",false);
    static InkReading rank(List<String> optical,List<String> strokes) {
        LinkedHashMap<String,Integer> votes=new LinkedHashMap<>();
        for (String word:optical) if (!word.isEmpty()) votes.merge(word,1,Integer::sum);
        String pen=strokes.isEmpty()?"":strokes.get(0);
        if (votes.isEmpty()) return new InkReading(pen,strokes.size()>1?strokes.get(1):"",false);
        List<String> words=new ArrayList<>(votes.keySet());
        // Only return spellings actually read. Different image views help
        // rank alternatives and never authorize saving the proposed word.
        words.sort(Comparator.comparingInt((String word)-> {
            int score=votes.get(word)*4;
            if (word.equalsIgnoreCase(pen)) score+=5;
            else if (strokes.contains(word)) score+=2;
            // A short crop may drop a leading character. Break a tie in
            // favour of a longer spelling only if it was actually detected.
            if (votes.keySet().stream().anyMatch(other->word.length()>other.length()
                    && word.endsWith(other))) score++;
            return score;
        }).reversed());
        String best=words.get(0);
        boolean same=best.equalsIgnoreCase(pen);
        String second=words.size()>1?words.get(1):same?"":pen;
        return new InkReading(best,second,same);
    }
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
        if (corroborated && !online.equalsIgnoreCase(first))
            return new InkReading(first,online,true);
        boolean agrees=online.equalsIgnoreCase(first) || online.equalsIgnoreCase(other);
        if (!alternative.isEmpty() && !agrees && alternative.equalsIgnoreCase(first))
            return new InkReading(alternative,online,true);
        if (!alternative.isEmpty()) return new InkReading(online,alternative,agrees);
        // Do not turn a random stroke-order guess into a second option when
        // image and cloud recognition have already agreed.
        return new InkReading(online,agrees?"":first,agrees);
    }
}
