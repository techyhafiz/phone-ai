package hafiz.secretary.phone;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Only final, independent readings may agree. Fuzzy matches are suggestions for a human. */
final class NameResolver {
    record Decision(String accepted,String[] choices) {}

    static Decision resolve(String primary,String live,String[] clip,List<String> known) {
        String a=clean(primary),b=clean(live);
        String c=clip!=null && clip.length>0?clean(clip[0]):"";
        String d=clip!=null && clip.length>1?clean(clip[1]):"";
        // One clip may have two alternatives. They never count as two votes.
        // A conflicting primary candidate cannot be silently outvoted.
        boolean agreed=!a.isEmpty() && (a.equalsIgnoreCase(b)
                && (c.isEmpty() || a.equalsIgnoreCase(c))
                || b.isEmpty() && a.equalsIgnoreCase(c) && (d.isEmpty() || d.equalsIgnoreCase(a)));
        if (agreed) return new Decision(a,new String[0]);
        ArrayList<String> suggestions=new ArrayList<>(2);
        add(suggestions,a);
        // Keep both final transcripts when they disagree. With room for one
        // more spelling, prefer a clip alternate that agrees phonetically with
        // the final answer or exactly with a previously confirmed spelling.
        add(suggestions,b);
        String anchor=suggestions.isEmpty()?"":suggestions.get(0);
        int mainRank=rank(c,anchor,known),altRank=rank(d,anchor,known);
        add(suggestions,altRank>mainRank?d:c);
        add(suggestions,altRank>mainRank?c:d);
        if (suggestions.size()==1) add(suggestions,hint(suggestions.get(0),known));
        return new Decision("",suggestions.toArray(new String[0]));
    }
    private static int rank(String candidate,String anchor,List<String> known) {
        if (candidate.isEmpty() || candidate.equalsIgnoreCase(anchor)) return -1;
        int rank=anchor.isEmpty() || !sounds(candidate).equals(sounds(anchor))?0:1;
        return known!=null && known.stream().anyMatch(candidate::equalsIgnoreCase)?rank+2:rank;
    }
    private static String clean(String text) {
        if (text==null || text.length()>80) return "";
        String value=Normalizer.normalize(text.trim(),Normalizer.Form.NFC);
        return NoticeDetail.spokenName(value);
    }
    private static void add(List<String> names,String value) {
        if (!value.isEmpty() && names.size()<2 && names.stream().noneMatch(value::equalsIgnoreCase))
            names.add(value);
    }

    /** Marathi spelling variants for retrieval only. Never normalize the printed value. */
    private static String sounds(String name) {
        return name.toLowerCase(Locale.ROOT).replace('ी','ि').replace('ू','ु').replace('ई','इ')
                .replace('ऊ','उ').replace('ँ','ं').replace('ष','श').replace('ण','न')
                .replace('ळ','ल').replace('ड़','ड').replace("़","")
                .replace("्‍","्").replace("्‌","्");
    }
    private static int distance(String a,String b) {
        if (Math.abs(a.length()-b.length())>1) return 2;
        if (a.equals(b)) return 0;
        if (a.length()>b.length()) return distance(b,a);
        int left=0;
        while (left<a.length() && a.charAt(left)==b.charAt(left)) left++;
        int skip=a.length()==b.length()?1:0;
        return a.regionMatches(left+skip,b,left+1,a.length()-left-skip)?1:2;
    }
    static String hint(String reading,List<String> confirmed) {
        if (confirmed==null || confirmed.isEmpty()) return "";
        String candidate=clean(reading);
        if (candidate.isEmpty()) return "";
        String query=sounds(candidate),winner="";
        int best=2;
        boolean tied=false;
        for (String raw:confirmed) {
            if (raw==null || raw.length()>64 || raw.isEmpty()) continue;
            if (raw.equalsIgnoreCase(candidate)) return candidate;
            String key=sounds(raw);
            // Preserve the number of name parts. Avoid free substitutions in short words.
            if (query.chars().filter(v -> v==' ').count()!=key.chars().filter(v -> v==' ').count()) continue;
            int cost=distance(query,key);
            if (cost>best || cost==2 || cost==1 && Math.min(query.length(),key.length())<4) continue;
            if (cost<best) { best=cost; winner=raw; tied=false; }
            else if (!winner.equalsIgnoreCase(raw)) tied=true;
        }
        return tied?"":clean(winner);
    }
}
