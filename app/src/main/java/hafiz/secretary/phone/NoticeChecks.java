package hafiz.secretary.phone;

import org.json.*;
import java.util.*;
import java.util.regex.*;
import static hafiz.secretary.phone.SecretaryPrompt.*;

/** Local checks run on finalized speech. A clock time never matches a date or flat number. */
final class NoticeChecks {
    private static final String[] HOURS={
            "", "एक|एकला|one","दोन|दो|two","तीन|three","चार|four","पाच|पाँच|पांच|five",
            "सहा|छह|छः|six","सात|seven","आठ|eight","नऊ|नौ|nine","दहा|दस|ten","अकरा|ग्यारह|eleven","बारा|बारह|twelve"};
    private static final String HOUR="(?:[01]?\\d|2[0-3]|"+String.join("|",Arrays.copyOfRange(HOURS,1,HOURS.length))+")";
    private static final String LEFT="(?<![\\p{L}\\p{M}\\d/:])",RIGHT="(?![\\p{L}\\p{M}\\d/])";
    private static final String PERIOD="सकाळी|सकाळ|दुपारी|सायंकाळी|संध्याकाळी|रात्री|सुबह|दोपहर|शाम|रात|morning|evening|afternoon";
    private static final String CLOCK_END="वाजता|वाजेपर्यंत|वाजेपासून|वाजे|बजे|बजकर|ला|o'clock|o’clock";
    private static final Pattern TIME=Pattern.compile(LEFT+"(?:("+PERIOD+")\\s*)?(?:(साडे|साढ़े|सव्वा|सवा|पावणे|पौने)\\s*)?("+HOUR+")"
            +"(?::([0-5]\\d))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?\\s*("+CLOCK_END+")?"+RIGHT);
    private static final Pattern DATE=Pattern.compile("(?<!\\d)(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4}|\\d{2})(?!\\d)");
    private static final Pattern FLAT=Pattern.compile("(?:फ्लॅट|फ्लैट|flat|सदनिका|unit)\\s*(?:no\\.?|number|क्रमांक|नंबर|क्र\\.?)?\\s*[:#-]?\\s*([a-z]?\\s*[-/]?\\s*\\d+[a-z]?)");
    private static final Pattern MONEY=Pattern.compile("(?:(?:₹|(?<![\\p{L}\\p{M}\\d])(?:rs\\.?|inr|रुपये|रु\\.?))\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)|"
            +"(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*(?:rupees|रुपये|रुपयां|रु\\.|/-))");
    private static final Pattern LABEL=Pattern.compile(LEFT+"(नाव|नाम|name|venue|स्थळ|ठिकाण|जगह)"
            +"(?:\\s*[:：]\\s*|\\s+(?:(?:is|to|हे|है)\\s+)?)(\\p{L}[\\p{L}\\p{M}]*(?: +[\\p{L}\\p{M}]+){0,4})");
    private static final Pattern TO=Pattern.compile("\\s+(?:नाही|नहीं|नही|नको|ऐवजी|च्या जागी|की जगह|to|instead use|rather)[,،.!।]?\\s+");
    private static final Pattern TIME_POSSESSIVE=Pattern.compile(LEFT+"("+HOUR+")\\s*ची\\s+वेळ"+RIGHT);
    private static final Pattern CLOCK_TOKEN=Pattern.compile("(?<![\\p{Nd}:])[0-9०-९]{1,2}:[0-9०-९]{2}(?![\\p{Nd}:])");
    private static final Pattern CONTEXT=Pattern.compile("वेळ|समय|वाज|बजे|मीटिंग|बैठक|\\b(?:time|at|meeting|pm|am|o'clock)\\b");
    private static final Pattern ASK=Pattern.compile("\\?|दाखव|दिखाओ|किती|कधी|कब|कौन|क्या|\\b(?:show|when|what|which|read|history)\\b");
    private static final Pattern EDIT=Pattern.compile("करा|कर दीजिए|कर दो|ठेवा|बदला|ऐवजी|की जगह|\\b(?:make|change|replace|instead|correct|move|shift|update)\\b");
    private static final Pattern BARE_TIME=Pattern.compile("^(?:(?:make it|it is|at)\\s+)?"+HOUR+"(?:\\s+(?:करा|ठेवा|कर दीजिए|कर दो|please))?[.!।]?$");
    private static final Pattern OR=Pattern.compile("\\s+(?:की(?!\\s+जगह(?![\\p{L}\\p{M}]))|किंवा|या|or)\\s+");
    private static final Pattern TARGETED=Pattern.compile("पहिल[ीाे]|दुसर[ीाे]|तिसर[ीाे]|चौथ[ीाे]|ओळ|लाइन|पंक्ति|फक्त\\s+इथ|सिर्फ\\s+यहाँ|\\b(first|second|third|line|paragraph|only\\s+(?:the|in|that))\\b");
    static boolean proposesEdit(String text) { return EDIT.matcher(normal(text)).find(); }
    private static String timeSpeech(String s) {
        return TIME_POSSESSIVE.matcher(s).replaceAll("$1 वाजता");
    }
    private String supersededTime;
    boolean isExplicitClockChange(String draft,String words) {
        String s=timeSpeech(normal(words));
        String[] halves=TO.split(s);
        if (halves.length!=2 || !TIME.matcher(halves[0]).find() || !TIME.matcher(halves[1]).find()
                || !CONTEXT.matcher(s).find() || !EDIT.matcher(s).find()) return false;
        // Check a copy. A late, conflicting or unclear voice transcript must not
        // change the real pending corrections or grant any edit permission.
        NoticeChecks trial=restore(json().toString());
        return trial.listen(words,draft,true) && trial.exactTimeEdit(draft,words)!=null;
    }
    // Partials may veto a conflicting recovery but never supply an edit themselves.
    boolean disagreesWithClock(String draft,String finalWords,String partial) {
        if (!isExplicitClockChange(draft,finalWords)) return false;
        String[] request=TO.split(timeSpeech(normal(finalWords)));
        String[] heard=TO.split(timeSpeech(normal(partial)));
        if (heard.length>2) return true;
        Matcher from=TIME.matcher(request[0]),to=TIME.matcher(request[1]);
        if (!from.find() || !to.find()) return true;
        String old=clock(from),wanted=clock(to);
        for (int part=0;part<heard.length;part++) {
            Matcher m=TIME.matcher(heard[part]);
            while (m.find()) {
                String at=clock(m);
                boolean sameOld=matches(at,old) || matches(old,at);
                boolean sameNew=matches(at,wanted) || matches(wanted,at);
                if (heard.length==2 ? (part==0?!sameOld:!sameNew) : !sameOld && !sameNew) return true;
            }
        }
        return false;
    }
    // Only edit a single unambiguous meeting time. A stated old time must match the draft.
    String[] exactTimeEdit(String draft,String words) {
        if (!unresolved || alternatives!=null || pending.size()!=1 || !pending.containsKey("time")
                || !issue.isEmpty() || !words.equals(instruction)) return null;
        String s=timeSpeech(normal(words));
        if (ASK.matcher(s).find() || OR.matcher(s).find() || TARGETED.matcher(s).find()
                || s.matches(".*(?:नका|रद्द|थांब|मत |stop|wait|don't|cancel| and | आणि | और ).*")) return null;
        String[] halves=TO.split(s);
        if (halves.length>2) return null;
        List<String> times=facts(draft).get("time");
        if (times==null || times.isEmpty()) return null;
        Matcher to=TIME.matcher(halves[halves.length-1]);
        String target=pending.get("time"),old=times.get(0);
        for (String t:times) if (!matches(t,old) && !matches(old,t)) return null;
        if (halves.length==2) {
            Matcher from=TIME.matcher(halves[0]);
            if (from.find()) {
                String stated=clock(from);
                if (!matches(stated,old) && (supersededTime==null || !matches(stated,supersededTime))) return null;
                if (from.find()) return null;
            } else if (!CONTEXT.matcher(halves[0]).find()) return null;
        } else if (!EDIT.matcher(s).find() || !CONTEXT.matcher(s).find()) return null;
        if (!to.find() || !matches(clock(to),target) || to.find()) return null;
        if (old.contains(" ") && !target.endsWith(old.substring(old.indexOf(' ')))) return null;
        Matcher token=CLOCK_TOKEN.matcher(draft);
        String original=null;
        int count=0;
        while (token.find()) {
            String found=token.group();
            if (!matches(normal(found).replaceFirst("^0",""),old)) return null;
            if (original==null) original=found;
            else if (!original.equals(found)) return null;
            count++;
        }
        if (original==null) {
            // A clock can also be written in words. Keep its period and suffix in place.
            Matcher spelled=TIME.matcher(draft.toLowerCase(Locale.ROOT));
            while (spelled.find()) {
                if (spelled.group(1)==null && spelled.group(2)==null && spelled.group(5)==null && spelled.group(6)==null) continue;
                if (!matches(clock(spelled),old) || spelled.group(4)!=null) return null;
                int start=spelled.group(2)==null ? spelled.start(3) : spelled.start(2);
                String found=draft.substring(start,spelled.end(3));
                if (original!=null && !original.equals(found)) return null;
                original=found;
                count++;
            }
        }
        if (original==null || count!=times.size() || draft.split(Pattern.quote(original),-1).length!=count+1) return null;
        String replacement=target.split(" ")[0];
        if (original.charAt(0)>='\u0900' && original.charAt(0)<='\u097f') {
            StringBuilder local=new StringBuilder();
            for (char ch:replacement.toCharArray()) local.append(Character.isDigit(ch)?(char)('०'+ch-'0'):ch);
            replacement=local.toString();
        }
        String updated=draft.replace(original,replacement);
        if (!check(updated,false,draft).isEmpty()) return null;
        return count>1 ? new String[]{original,replacement,"all"} : new String[]{original,replacement};
    }
    private static final Pattern PM=Pattern.compile("दुपारी|सायंकाळी|संध्याकाळी|रात्री|दोपहर|शाम|रात|evening|afternoon|p\\.?m\\.?");
    private final LinkedHashMap<String,String> expected=new LinkedHashMap<>();
    private final LinkedHashMap<String,String> pending=new LinkedHashMap<>();
    private final LinkedHashMap<String,String> replaced=new LinkedHashMap<>();
    String instruction="", previous="", issue="";
    boolean unresolved, targeted;
    String[] alternatives;
    String field="";
    static String normal(String text) {
        StringBuilder result=new StringBuilder();
        for (char c:text.toLowerCase(Locale.ROOT).toCharArray()) {
            int d=Character.digit(c,10);
            result.append(d<0?c:(char)('0'+d));
        }
        return result.toString().replaceAll("\\s+"," ").trim();
    }
    static String clock(Matcher m) {
        String h=m.group(3);
        int hour=0,minute=m.group(4)==null?0:Integer.parseInt(m.group(4));
        if (Character.isDigit(h.charAt(0))) hour=Integer.parseInt(h);
        else for (int i=1;i<HOURS.length;i++) if (h.matches(HOURS[i])) { hour=i; break; }
        if (m.group(2)!=null) {
            if (m.group(2).startsWith("पा") || m.group(2).startsWith("पौ")) { hour=hour==1?12:hour-1; minute=45; }
            else minute=m.group(2).startsWith("सव")?15:30;
        }
        boolean period=m.group(1)!=null || m.group(5)!=null;
        String suffix=hour>12||hour==0 ? (hour==0?" AM":" PM") : !period?"":PM.matcher(m.group()).find()?" PM":" AM";
        return (hour%12==0?12:hour%12)+":"+String.format(Locale.ROOT,"%02d",minute)+suffix;
    }
    static Map<String,List<String>> facts(String text) {
        String s=normal(text);
        Map<String,List<String>> out=new LinkedHashMap<>();
        Matcher m=TIME.matcher(s);
        while (m.find()) {
            if (m.group(1)==null && m.group(2)==null && m.group(4)==null && m.group(5)==null && m.group(6)==null) continue;
            add(out,"time",clock(m));
        }
        m=DATE.matcher(s);
        while (m.find()) add(out,"date",Integer.parseInt(m.group(1))+"/"+Integer.parseInt(m.group(2))+"/"+(m.group(3).length()==2?"20":"")+m.group(3));
        m=FLAT.matcher(s);
        while (m.find()) add(out,"flat",m.group(1).replaceAll("[ -]",""));
        m=MONEY.matcher(s);
        while (m.find()) add(out,"amount",(m.group(1)==null?m.group(2):m.group(1)).replace(",","").replaceFirst("\\.00$",""));
        return out;
    }
    private static void add(Map<String,List<String>> out,String kind,String value) {
        out.computeIfAbsent(kind,k->new ArrayList<>()).add(value);
    }
    private static boolean matches(String expected,String actual) {
        return expected.equals(actual) || !expected.contains(" ") && actual.startsWith(expected+" ");
    }
    private static String single(Map<String,List<String>> map,String key) {
        List<String> values=map.get(key);
        return values==null || values.isEmpty()?null:values.get(values.size()-1);
    }
    private static boolean contains(String kind,String target,String text,Map<String,List<String>> parsed) {
        if (kind.equals("name") || kind.equals("venue") || kind.equals("choice"))
            return Pattern.compile("(?<![\\p{L}\\p{M}\\d])"+Pattern.quote(normal(target))+"(?![\\p{L}\\p{M}\\d])").matcher(normal(text)).find();
        List<String> values=parsed.get(kind);
        if (values!=null) for (String value:values) if (matches(target,value)) return true;
        return false;
    }
    private static String timeWithPeriod(String time,String old) {
        return old!=null && old.contains(" ") && !time.contains(" ")?time+old.substring(old.indexOf(' ')):time;
    }
    private void conflict(String kind,String first,String second) {
        field=kind;
        alternatives=new String[]{first,second};
    }
    boolean mayKeep() { return issue.isEmpty() && alternatives==null && !pending.isEmpty(); }
    boolean hasPendingChange() { return unresolved && !pending.isEmpty(); }
    void requireDetail(NoticeDetail.Edit edit) {
        pending.put(edit.key(),normal(edit.value()));
        replaced.remove(edit.key());
        if (pending.size()==1) instruction="Caller confirmed "+edit.key()+" = "+edit.value();
        unresolved=true;
    }
    boolean protectsValue(String kind,String proposed,String draft) {
        String locked=expected.get(kind);
        if (locked==null || proposed.trim().isEmpty() || !contains(kind,locked,draft,facts(draft))) return false;
        if (kind.equals("time") && !facts(proposed).getOrDefault("time",Collections.emptyList()).isEmpty())
            proposed=single(facts(proposed),"time");
        return !matches(normal(proposed),normal(locked)) && !matches(normal(locked),normal(proposed));
    }
    // Record only caller-supplied values. Never treat assistant output as confirmation.
    boolean listen(String words,String draft,boolean explicit) {
        String s=timeSpeech(normal(words));
        if (s.isEmpty()) return false;
        Map<String,List<String>> existing=facts(draft), spoken=facts(s);
        if (alternatives!=null) {
            String value=answer(words);
            if (!value.isEmpty()) { select(value,draft); return true; }
        }
        if (ASK.matcher(s).find() && !explicit) return false;
        boolean editing=explicit || EDIT.matcher(s).find();
        boolean negation=s.matches(".*(?:नहीं|नाही|instead).*");
        if (!editing && !draft.isEmpty() && !unresolved && !negation) return false;
        String[] halves=TO.split(s);
        editing|=negation && halves.length>1;
        String tail=halves[halves.length-1];
        if (editing && !spoken.containsKey("time") && (CONTEXT.matcher(s).find() ||
                existing.containsKey("time") && spoken.isEmpty() && BARE_TIME.matcher(tail).matches())) {
            Matcher t=TIME.matcher(tail);
            String last="";
            while (t.find()) last=clock(t);
            if (!last.isEmpty()) add(spoken,"time",last);
        }
        if (editing && halves.length>1) {
            Matcher numeric=Pattern.compile("^(?:₹\\s*)?([a-z]?-?\\d[\\d,]*)\\b").matcher(tail);
            if (numeric.find()) for (String kind:new String[]{"amount","flat"}) if (spoken.containsKey(kind))
                add(spoken,kind,numeric.group(1).replaceAll("[,-]",""));
        }
        SpokenEdit substitution=editing?SpokenEdit.from(words):null;
        if (editing && !NoticeDetail.refersToInput(s)) {
            Matcher label=LABEL.matcher(substitution==null?s:normal(substitution.old()));
            if (label.find()) {
                String kind=label.group(1).matches("नाव|नाम|name")?"name":"venue";
                String candidate=substitution!=null?normal(substitution.replacement()):halves.length>1?tail:label.group(2);
                String value=candidate.split(" (?:करा|बदला|ठेवा|कर |कीजिए|लिहा|लिखिए|लिखो|करें|रखो|रखिए|आहे|and |और |आणि )|[.!।,]")[0].trim();
                if (!value.isEmpty() && value.length()<65 && !value.matches("बदल.*|change|दुरुस्त|करा|ठेवा|लिहा|स्क्रीनवर.*|म्हणून.*|आता.*"))
                    add(spoken,kind,value);
            }
        }
        if (OR.matcher(s).find() && spoken.getOrDefault("time",Collections.emptyList()).size()==2) {
            List<String> times=spoken.get("time");
            conflict("time",times.get(0),times.get(1));
            unresolved=true;
            instruction=words;
            return true;
        }
        boolean changed=false;
        boolean localTarget=TARGETED.matcher(s).find();
        for (var e:spoken.entrySet()) {
            String kind=e.getKey(), value=single(spoken,kind);
            if (e.getValue().size()>1 && !editing) continue;
            if (kind.equals("time")) value=timeWithPeriod(value,single(existing,kind));
            if (contains(kind,value,draft,existing)) {
                if (editing && pending.containsKey(kind)) {
                    pending.remove(kind);
                    replaced.remove(kind);
                    expected.put(kind,value);
                    changed=true;
                }
                continue;
            }
            if (kind.equals("time")) supersededTime=pending.get("time");
            pending.put(kind,value);
            replaced.remove(kind);
            if (!localTarget) {
                String oldValue=null;
                if (e.getValue().size()>=2) {
                    oldValue=e.getValue().get(0);
                    if (kind.equals("time")) oldValue=timeWithPeriod(oldValue,single(existing,kind));
                } else if (halves.length>1 && (kind.equals("name") || kind.equals("venue"))) {
                    Matcher m=LABEL.matcher(halves[0]);
                    if (m.find()) oldValue=m.group(2).trim();
                } else if (existing.containsKey(kind) && !existing.get(kind).isEmpty()) {
                    List<String> orig=existing.get(kind);
                    boolean uniform=true;
                    for (String item:orig) if (!matches(item,orig.get(0)) && !matches(orig.get(0),item)) { uniform=false; break; }
                    if (uniform) oldValue=orig.get(0);
                }
                if (oldValue!=null && !oldValue.isEmpty() && !matches(oldValue,value) && !matches(value,oldValue))
                    replaced.put(kind,oldValue);
            } else replaced.remove(kind);
            if (alternatives!=null && field.equals(kind)) alternatives=null;
            changed=true;
        }
        SpokenEdit.Match literal=substitution==null?null:substitution.in(draft);
        if (literal!=null && !literal.ambiguous()) {
            for (String kind:new String[]{"name","venue"}) {
                String confirmed=expected.get(kind);
                if (confirmed==null) continue;
                SpokenEdit.Match update=substitution.in(confirmed);
                if (update==null || update.ambiguous()) continue;
                pending.put(kind,normal(update.updated()));
                replaced.put(kind,confirmed);
                changed=true;
            }
        }
        if (changed || explicit && spoken.isEmpty()) {
            instruction=words;
            targeted=localTarget;
            unresolved=!draft.isEmpty() && (!pending.isEmpty() || explicit && spoken.isEmpty());
            return true;
        }
        return false;
    }
    String answer(String words) {
        if (alternatives==null) return "";
        String s=normal(words).replaceAll("[.!।]$","");
        if (s.contains("?") || OR.matcher(s).find() || NoticeSession.cancelsInput(s)
                || s.matches(".*(?:नको|नाही|नका|नहीं|नही|मत |\\b(?:no|not|neither|don't|don’t)\\b).*")) return "";
        if (s.matches("(?:पहिला|पहिलं|पहिली|पहली|पहले वाला|पहला|first|the first one)(?: पर्याय| option| वाला)?|option 1|पर्याय 1")) return alternatives[0];
        if (s.matches("(?:दुसरा|दुसरं|दूसरा|दूसरी|दुसरी|second|the second one)(?: पर्याय| option| वाला)?|option 2|पर्याय 2")) return alternatives[1];
        var parsed=facts(s);
        if (field.equals("time") && !parsed.containsKey("time")) {
            Matcher t=TIME.matcher(s);
            if (t.find()) add(parsed,"time",clock(t));
        }
        boolean a=contains(field,alternatives[0],s,parsed),b=contains(field,alternatives[1],s,parsed);
        if (field.equals("time") && !a && !b && parsed.containsKey("time")) {
            String v=single(parsed,"time");
            a=matches(v,alternatives[0]); b=matches(v,alternatives[1]);
        }
        return a==b?"":alternatives[a?0:1];
    }
    static String spokenChoice(String words,String first,String second) {
        // Mentioning the old choice while correcting or asking about it is not
        // a selection. Leave the complete utterance for the edit/display path.
        if (NoticeSession.correcting(words) || NoticeSession.explicitIssue(words)
                || NoticeSession.sendRequest(words) || NoticeDetail.requestsReadback(words)
                || normal(words).matches(".*(?:दाखवा|दिखाओ|बद्दल|हटवा|काढा|काढून|च्या ऐवजी|के बजाय|"
                +"\\b(?:instead|remove|delete|display|show|about|without|except|read)\\b).*")) return "";
        NoticeChecks c=new NoticeChecks();
        c.conflict("choice",first,second);
        String selected=c.answer(words);
        if (!selected.isEmpty()) return selected;
        for (String key:new String[]{"time","date","amount","flat"}) {
            String a=single(facts(first),key), b=single(facts(second),key);
            if (a==null || b==null || a.equals(b)) continue;
            c.conflict(key,a,b);
            String answer=c.answer(words);
            if (!answer.isEmpty()) return answer.equals(a)?first:second;
        }
        return "";
    }
    void select(String option,String draft) {
        if (alternatives==null) return;
        alternatives=null;
        unresolved=true;
        if (option.isEmpty()) { pending.remove(field); issue="Ask for the correct "+field+" only."; return; }
        pending.put(field,option);
        instruction="Confirmed "+field+" = "+option;
        if (contains(field,option,draft,facts(draft))) {
            expected.put(field,option);
            pending.remove(field);
            unresolved=!pending.isEmpty();
        }
        issue="";
    }
    void keep() { unresolved=false; targeted=false; pending.clear(); replaced.clear(); supersededTime=null; alternatives=null; issue=""; instruction="Keep current draft"; }
    String check(String proposed,boolean offer) { return check(proposed,offer,""); }
    String check(String proposed,boolean offer,String before) {
        return check(proposed,offer,before,null);
    }
    String check(String proposed,boolean offer,String before,String changedField) {
        if (alternatives!=null) return "Resolve the displayed alternatives first.";
        Map<String,List<String>> actual=facts(proposed);
        Map<String,String> all=new LinkedHashMap<>(expected);
        all.putAll(pending);
        for (var entry:all.entrySet()) {
            String kind=entry.getKey(),value=entry.getValue();
            // A constrained one-field edit cannot satisfy a separate pending correction.
            // Keep that correction outstanding and continue enforcing it at approval.
            if (changedField!=null && !changedField.equals(kind) && pending.containsKey(kind)) continue;
            String candidate=single(actual,kind);
            boolean matches=contains(kind,value,proposed,actual);
            if (matches && pending.containsKey(kind) && !targeted) {
                String oldVal=replaced.get(kind);
                if (actual.containsKey(kind)) {
                    List<String> original=new ArrayList<>(facts(before).getOrDefault(kind,Collections.emptyList()));
                    boolean uniformOriginal=!original.isEmpty();
                    for (String item:original)
                        if (!matches(item,original.get(0)) && !matches(original.get(0),item)) { uniformOriginal=false; break; }
                    boolean multiple=!uniformOriginal && original.size()>1 && original.size()==actual.get(kind).size();
                    for (String other:actual.get(kind)) {
                        if (oldVal!=null && (matches(oldVal,other) || matches(other,oldVal)) && !matches(value,other))
                            return "Update ALL occurrences of "+kind+" to "+value+" across the entire notice (remaining "+oldVal+"). Use all='true' or replace every occurrence.";
                        if (!matches(value,other) && (!multiple || !original.remove(other))) matches=false;
                    }
                } else if (oldVal!=null && !oldVal.isEmpty() && !normal(value).contains(normal(oldVal))
                        && contains(kind,oldVal,proposed,actual)) {
                    return "Update ALL occurrences of "+kind+" to "+value+" across the entire notice (remaining "+oldVal+"). Use all='true' or replace every occurrence.";
                }
            }
            if (!matches) {
                if (offer && !unresolved && candidate!=null && !candidate.equals(value) && pending.containsKey(kind))
                    conflict(kind,value,candidate);
                return "Draft conflicts with the caller's "+kind+". Expected "+value+". Check the latest transcript.";
            }
        }
        return "";
    }
    NoticeChecks applied(String before,String next,String latest) {
        return applied(before,next,latest,null);
    }
    NoticeChecks applied(String before,String next,String latest,String changedField) {
        NoticeChecks result=restore(json().toString());
        if (changedField!=null && result.pending.size()>1) {
            result.expected.put(changedField,result.pending.remove(changedField));
            result.replaced.remove(changedField);
            result.previous=before;
            result.unresolved=true;
            return result;
        }
        result.expected.putAll(pending);
        result.pending.clear();
        result.replaced.clear();
        result.previous=before;
        result.instruction=instruction.isEmpty() || !unresolved && pending.isEmpty()?latest:instruction;
        result.unresolved=false;
        result.targeted=false;
        result.issue="";
        if (next.isEmpty()) return new NoticeChecks();
        return result;
    }
    JSONObject json() {
        return obj("confirmed",new JSONObject(expected),"pending",new JSONObject(pending),"replaced",new JSONObject(replaced),
                "instruction",instruction,"previous",previous,"unresolved",unresolved,"targeted",targeted,"issue",issue,"field",field,
                "options",alternatives==null?array():array(alternatives[0],alternatives[1]));
    }
    static NoticeChecks restore(String encoded) {
        NoticeChecks c=new NoticeChecks();
        if (encoded.isEmpty()) return c;
        try {
            JSONObject o=new JSONObject(encoded);
            for (String key:new String[]{"confirmed","pending","replaced"}) {
                JSONObject map=o.optJSONObject(key);
                if (map==null) continue;
                Iterator<String> keys=map.keys();
                while (keys.hasNext()) {
                    String k=keys.next();
                    (key.equals("confirmed")?c.expected:key.equals("pending")?c.pending:c.replaced).put(k,map.getString(k));
                }
            }
            c.instruction=o.optString("instruction");
            c.previous=o.optString("previous");
            c.unresolved=o.optBoolean("unresolved");
            c.targeted=o.optBoolean("targeted");
            c.issue=o.optString("issue");
            c.field=o.optString("field");
            JSONArray options=o.optJSONArray("options");
            if (options!=null && options.length()==2) c.alternatives=new String[]{options.getString(0),options.getString(1)};
            // Older drafts could treat an inflection or an instruction as a required name or venue.
            for (String kind:new String[]{"name","venue"}) {
                String value=c.pending.get(kind);
                if (value==null || !value.matches("\\p{M}.*|(?:दिसलं|म्हणून|स्क्रीनवर|समन्वयक म्हणून|कागदावर|बदलूया)(?: .*|$)")) continue;
                c.pending.remove(kind);
                c.replaced.remove(kind);
                if (c.pending.isEmpty() && c.issue.isEmpty() && c.alternatives==null) c.unresolved=false;
            }
        } catch (JSONException e) { c.unresolved=true; c.issue="Could not read draft checks. Review the details again."; }
        return c;
    }
}
