package hafiz.secretary.phone;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A literal replacement dictated by the caller, independent of the model's draft edits. */
record SpokenEdit(String old, String replacement, boolean all) {
    private static final String LOCAL_ACTION="(?:करा|कर|ठेवा|ठेव|लिहा|लिही|लावा|बदला|करून\\s+टाका"
            +"|करो|कर\\s+दो|कर\\s+दीजिए|लिखो|लिखिए|रखो|रखिए|बदल\\s+दो)";
    private static final Pattern REPLACE=Pattern.compile(
            "^(?:please\\s+)?replace\\s+(?<all>all\\s+(?:(?:occurrences|instances)\\s+of\\s+)?)?"
            +"(?<old>.+?)\\s+with\\s+(?<new>.+?)(?<everywhere>\\s+everywhere)?(?:\\s+please)?[.!।]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHANGE=Pattern.compile(
            "^(?:please\\s+)?change\\s+(?:(?:the\\s+)?(?:venue|location|place|(?:meeting\\s+)?(?:time|date)|name|title|amount)\\s+)?from\\s+"
            +"(?<old>.+?)\\s+to\\s+(?<new>.+?)(?:\\s+please)?[.!।]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INDIC=Pattern.compile(
            "^(?<old>.+?)(?:\\s+(?:ऐवजी|की\\s+जगह|के\\s+बदले)|\\s*च्या\\s+जागी)\\s+(?<new>.+?)"
            +"(?:\\s+"+LOCAL_ACTION+"(?:\\s+(?:ना|जी))?)?[.!।]*$");
    private static final Pattern CONTRAST=Pattern.compile(
            "^(?<old>.+?)\\s+(?:नको|नाही|नहीं|नही)\\s*,\\s*(?<new>.+?)"
            +"\\s+"+LOCAL_ACTION+"(?:\\s+(?:ना|जी))?[.!।]*$");
    private static final Pattern INSTEAD=Pattern.compile(
            "^instead of (?<old>.+?),\\s*(?:write|use|put)\\s+(?<new>.+?)[.!।]*$",Pattern.CASE_INSENSITIVE);
    private static final Pattern VENUE_REQUEST=Pattern.compile("^(?:इस |उस |कल की )?(?:बैठक|मीटिंग|सभा|कार्यक्रम)\\s+की\\s+जगह\\s+");
    private static final Pattern COMPOUND=Pattern.compile(
            "\\s+(?:or|किंवा|या)\\s+|\\s+(?:and|आणि|और)\\s+(?:replace|change|remove|add|बदल|काढ|जोड|हटा|लिख)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CLOCK_UNIT=Pattern.compile("\\s+(?:वाजता|वाजले|बजे)$");
    private static final String WORD="[\\p{L}\\p{M}\\p{N}]";
    private static final Pattern APPEND=Pattern.compile("^(?:शेवटी (?:एक )?ओळ (?:घाला|जोडा|लिहा)"
            +"|नोटीस\\s*मध्ये (?:आणखी |अजून )?(?:लिहा|जोडा)"
            +"|अंत में (?:एक )?(?:लाइन |पंक्ति )?(?:लिखो|जोड़ो|लिखिए)"
            +"|(?:please )?add (?:a |one )?line at the end)[,.:। ]+(.+)$",Pattern.CASE_INSENSITIVE);

    record Match(String exactOld, String updated, boolean ambiguous) {}

    static String dictatedLine(String speech) {
        Matcher append=APPEND.matcher(speech.trim());
        if (!append.matches()) return "";
        String line=clean(append.group(1));
        if (line.length()<2 || line.length()>320 || line.contains("?") || COMPOUND.matcher(line).find()
                || NoticeDetail.refersToInput(NoticeChecks.normal(line)) || NoticeSession.explicitIssue(line)
                || NoticeSession.cancelsInput(line) || NoticeSession.sendRequest(line)) return "";
        return line;
    }

    static SpokenEdit from(String speech) {
        String text=speech.trim().replaceFirst("(?i)^(?:actually|no|नाही|नहीं|नही)\\s*,\\s*","");
        if (text.length()>320 || text.contains("?") || COMPOUND.matcher(text).find()
                || VENUE_REQUEST.matcher(text).find()
                || text.matches("(?is).*(?:करू नका|मत बदल|मत लिख|do not replace|don't replace).*")) return null;
        Matcher match=REPLACE.matcher(text);
        if (match.matches()) return values(match,match.group("all")!=null || match.group("everywhere")!=null);
        match=CHANGE.matcher(text);
        if (match.matches()) return values(match,false);
        match=INDIC.matcher(text);
        if (match.matches()) return values(match,false);
        match=CONTRAST.matcher(text);
        if (match.matches()) return values(match,false);
        match=INSTEAD.matcher(text);
        return match.matches() ? values(match,false) : null;
    }

    private static SpokenEdit values(Matcher match, boolean all) {
        String old=clean(match.group("old"));
        String replacement=clean(match.group("new"));
        if (old.length()<2 || replacement.isEmpty() || old.length()>130 || replacement.length()>130
                || replacement.contains("[?]") || old.equals(replacement)) return null;
        // Leave corrections such as “चार ऐवजी पाच वाजता” to the time parser.
        if (CLOCK_UNIT.matcher(replacement).find() && !CLOCK_UNIT.matcher(old).find()) return null;
        return new SpokenEdit(old,replacement,all);
    }

    private static String clean(String value) {
        String text=value.trim();
        if (text.length()>1 && ((text.startsWith("\"") && text.endsWith("\""))
                || (text.startsWith("“") && text.endsWith("”"))
                || (text.startsWith("'") && text.endsWith("'"))
                || (text.startsWith("‘") && text.endsWith("’")))) return text.substring(1,text.length()-1).trim();
        return text;
    }

    Match in(String draft) {
        Matcher occurrences=Pattern.compile("(?<!"+WORD+")"+Pattern.quote(old)+"(?!"+WORD+")",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(draft);
        if (!occurrences.find()) return null;
        String exact=occurrences.group();
        if (all) return new Match(exact,occurrences.replaceAll(Matcher.quoteReplacement(replacement)),false);
        int start=occurrences.start(), end=occurrences.end();
        if (occurrences.find()) return new Match(exact,draft,true);
        return new Match(exact,draft.substring(0,start)+replacement+draft.substring(end),false);
    }
}
