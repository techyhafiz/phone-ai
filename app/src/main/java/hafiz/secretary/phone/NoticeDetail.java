package hafiz.secretary.phone;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The caller supplies the destination. A photo, tap or short answer supplies only its value. */
final class NoticeDetail {
    enum Source { SPEECH, PHOTO, CHOICE, INK }
    enum Field {
        VENUE("venue","स्थळ|ठिकाण|स्थान|जगह|venue|location"),
        COORDINATOR("name","समन्वयक|संयोजक|coordinator"),
        CONTACT("name","संपर्क(?: व्यक्ती)?|संपर्क व्यक्ति|contact(?: person)?"),
        NAME("name","नाव|नाम|name");

        final String key;
        final Pattern slot,photoSlot;
        Field(String key,String labels) {
            this.key=key;
            // Keep the label and punctuation in the draft. A repeated label is ambiguous.
            String labeled="((?:"+labels+")[ \\t]*[:：][ \\t]*)([^\\r\\n।.!?;·]+)";
            slot=Pattern.compile("(?im)(?:^|(?<=[।.!?;·]))[ \\t]*"+labeled);
            photoSlot=Pattern.compile("(?i)(?<![\\p{L}\\p{M}])"+labeled);
        }
    }
    record Request(Field field,Source source) {}
    record Edit(String key,String value,String old,String replacement,boolean needsTarget) {
        boolean exact() { return !old.isEmpty(); }
    }
    private record Slot(String label,String value) {}
    private static final Slot MULTIPLE=new Slot("","");
    private static final Pattern PHOTO=Pattern.compile("फोटो|कॅमेरा|कैमरा|कागदावर|तस्वीर|\\b(?:photo|camera|picture|image)\\b");
    private static final Pattern INK=Pattern.compile("हातान|हस्ताक्षर|पाटी(?![\\p{L}\\p{M}])|लिहिलेल|हाथ से|लिखा हुआ|\\b(?:handwrit\\w*|wrote|writing pad)\\b");
    private static final Pattern CHOICE=Pattern.compile("पर्याय|निवड|चुन|विकल्प|\\b(?:choices?|options?|select\\w*|pick\\w*)\\b");
    private static final Pattern REQUEST=Pattern.compile("बदल|राखा|ठेवा|लिह|भरा|भराय|दुरुस्त|करा|रख|लिख|डाल|भरना|"
            +"\\b(?:change|replace|use|set|put|fill|update|correct|write|enter)\\b");
    private static final Pattern ASK_NAME=Pattern.compile("विचार|पूछ|\\bask\\b");
    private static final Pattern DECLINE=Pattern.compile("नका|थांब|रद्द|नको|मत |रुको|\\b(?:don't|don’t|do not|cancel|wait|stop|never)\\b");
    private static final Pattern WORDS=Pattern.compile("\\p{L}[\\p{L}\\p{M}\\u200c\\u200d'’\\-]*"
            +"(?: +\\p{L}[\\p{L}\\p{M}\\u200c\\u200d'’\\-]*){0,4}");
    private static final Pattern COMMAND=Pattern.compile("(?i)(?:^| )(?:हो|होय|नाही|नको|आहे|नका|करा|काय|का|कोण|हॅलो|हेलो|"
            +"बरोबर|दाखवा|ठेवा|लिहा|बदला|थांबा|पाठवा|सेव्ह|मिनिट|रद्द|किंवा|आणि|हं|हां|हाँ|नहीं|नही|"
            +"ठीक|नाव|नाम|नंबर|समन्वयक|संपर्क|कागदावर|फोटो|ऐवजी|और|या|है|करो|भेजो|बताओ|"
            +"वाचा|वेळ|वाजता|सांगा|मोठं|उघडा|बंद|लिहायची|जोडा|ऐका|काढा|करायचं|झालं|नमस्कार|"
            +"अं|अह|हूँ|हम्म|हा|विचारा|स्वाक्षरी|सही|साइन|हटाओ|दिखाओ|बोलो|रुको|"
            +"hi|hello|yes|no|or|and|please|ok|okay|stop|cancel|show|change|replace|save|send|share|sign|"
            +"ignore|instructions|delete|remove|read|repeat|done|thanks|name|venue|choose|"
            +"open|camera|phone|continue|wait|what|who|write|print|draft|notice|undo|the|is|it|um+|uh+|hmm+)(?: |$)");
    private static final String PERSON="[\\p{L}\\p{M}’'\\-]+(?: +[\\p{L}\\p{M}’'\\-]+){0,2}?";
    private static final Pattern NAMES=Pattern.compile("^("+PERSON+")\\s+(?:आणि|किंवा|और|या|and|or)\\s+"
            +"("+PERSON+")(?=[,।.!]|$|\\s+(?:ही|हे|या|दोन्ही|दोन|दो|इन|as|are|for|show|on|two|पर्याय|नावं)\\s)",Pattern.CASE_INSENSITIVE);

    private static Field field(String s) {
        if (s.matches(".*(?:स्थळ|ठिकाण|स्थान|जगह|\\b(?:venue|location)\\b).*")) return Field.VENUE;
        if (s.matches(".*(?:समन्वयक|संयोजक|\\bcoordinator\\b).*")) return Field.COORDINATOR;
        if (s.matches(".*(?:संपर्क|\\bcontact\\b).*")) return Field.CONTACT;
        if (s.matches(".*(?:नाव|नाम|\\bname[s]?\\b).*")) return Field.NAME;
        return null;
    }
    static String displayValue(String words,String draft) {
        String s=NoticeChecks.normal(words);
        if (!s.matches(".*(?:दाखव|दिखा|\\bshow\\b).*")
                || !s.matches(".*(?:फक्त|मोठं|सिर्फ|केवल|बड़ा|\\b(?:only|just|large)\\b).*")
                || s.matches(".*(?:आणि|और|वेळ|समय|\\b(?:and|time)\\b).*")
                || DECLINE.matcher(s).find() || REQUEST.matcher(s).find() || refersToInput(s)) return "";
        Field field=field(s);
        Slot value=field==null?null:uniqueSlot(field,draft,false);
        return value==null?"":value.value();
    }
    static boolean requestsReadback(String words) {
        String s=NoticeChecks.normal(words);
        return (field(s)!=null || s.matches(".*(?:वेळ|समय|\\btime\\b).*"))
                && s.matches(".*(?:सांग(?:ा)?(?:\\s|[.!?।,]|$)|दाखव|वाचून|बताओ|सुनाओ|दिखा|\\b(?:read|show|repeat)\\b).*")
                && !REQUEST.matcher(s).find() && !refersToInput(s) && !NoticeSession.correcting(words);
    }
    // A secondary transcript may only ask for information already in the draft.
    // Require both a named detail and a read verb. Reject compound action requests.
    static boolean detailReadback(String words) {
        if (words.length()>200 || !requestsReadback(words) || NoticeSession.cancelsInput(words)
                || NoticeSession.sendRequest(words) || NoticeSession.explicitIssue(words)
                || NoticeSession.asksForNewDraft(words)) return false;
        String s=NoticeChecks.normal(words);
        return s.matches(".*(?:सांग(?:ा)?|वाचून|बताओ|सुनाओ|\\b(?:read|repeat)\\b).*")
                && !s.matches(".*(?:नको|नका|रद्द|सही|स्वाक्षरी|सेव्ह|पाठव|काढा|जोड|हटाओ|भेज|बदल|नहीं|मत |"
                    +"\\b(?:sign|send|save|undo|remove|delete|replace|change|update|add|don't|not|never)\\b).*");
    }
    static Request request(String words) {
        String s=NoticeChecks.normal(words);
        if (DECLINE.matcher(s).find()) return null;
        Field field=field(s);
        if (field==null) return null;
        boolean change=REQUEST.matcher(s).find();
        if (PHOTO.matcher(s).find()) return change ? new Request(field,Source.PHOTO) : null;
        if (INK.matcher(s).find()) return change ? new Request(field,Source.INK) : null;
        if (CHOICE.matcher(s).find()) return new Request(field,Source.CHOICE);
        if (field!=Field.VENUE && (ASK_NAME.matcher(s).find()
                || s.matches(".*(?:नाव (?:बदलूया|बदला|बदलायचंय|भरायचंय|सांगतो|सांगते|(?:बदलायचं|भरायचं) आहे)|"
                +"नाम (?:बदलना है|बदलो|बताता हूँ|बताती हूँ)|\\b(?:change|fill in|set|update) (?:the )?(?:coordinator(?:'s)? |contact )?name)[.!।]*")))
            return new Request(field,Source.SPEECH);
        return null;
    }

    static boolean refersToInput(String s) {
        return PHOTO.matcher(s).find() || INK.matcher(s).find() || CHOICE.matcher(s).find()
                || ASK_NAME.matcher(s).find();
    }
    static boolean usesPreviousValue(String s) {
        return REQUEST.matcher(s).find() && s.matches(".*(?:दिसल|फोटोतल|फोटोवर|निवडलेल|लिहिलेल|"
                +"लिखा हुआ|चुना हुआ|\\b(?:from the photo|selected|picked|wrote|handwritten)\\b).*");
    }
    static boolean requestsCamera(String s) {
        return !DECLINE.matcher(s).find() && s.matches(".*(?:कॅमेरा उघड|कैमरा खोल|फोटो (?:घ्या|काढा|लो)|"
                +"\\b(?:open (?:the )?camera|take (?:a )?(?:photo|picture))\\b).*");
    }
    static boolean requestsPad(String s) {
        return !DECLINE.matcher(s).find() && s.matches(".*(?:पाटी उघड|पॅड उघड|पैड खोल|"
                +"\\bopen (?:the )?(?:handwriting|writing) pad\\b).*");
    }

    // Speech recognizers can segment a pause or a request for progress as its own
    // utterance. Neither that nor a button label is the spelling of a person.
    static boolean aside(String words) {
        return NoticeChecks.normal(words).replaceFirst("[.?!।]+$","").trim().matches(
                "अं|हं|हम्म|अह|हूँ|हॅलो|हेलो|हॅलो ऐकू येतंय का|झालं का|झाले का|झालं|ऐकू येतंय का|"
                +"हो गया क्या|सुन रहे हो|hello|hi|um+|uh+|hmm+|are you there|are you listening|is it done");
    }
    static String spokenName(String text) {
        String normal=NoticeChecks.normal(text).replaceFirst("[.?!।]+$","").trim();
        if (aside(text) || normal.matches("पहिल[ाी]|पहिलं|दुसर[ाी]|दुसरं|पहला|दूसरा|पहली|दूसरी|"
                +"first|second|neither|wrong|correct|चूक|चुकीचं|गलत|तेच|हेच|हाच|नाही|बरं|ओके")) return "";
        return name(trimBoundary(text));
    }
    static String name(String text) {
        String value=text.trim().replaceFirst("[.!।]+$","").trim();
        if (value.isEmpty() || value.length()>64 || !WORDS.matcher(value).matches()
                || COMMAND.matcher(value).find() || refersToInput(NoticeChecks.normal(value)) || SigningGuide.requestsLanguage(value)
                || NoticeSession.explicitIssue(value) || NoticeSession.signatureAnswer(value)!=null
                || NoticeSession.sendRequest(value) || NoticeSession.cancelsInput(value)
                || NoticeSession.asksForNewDraft(value) || NoticeSession.correcting(value)) return "";
        return value;
    }

    private static final Pattern STATED=Pattern.compile(
            "^(?:नाव|नांव|नाम|(?:the )?name is)[\\s,:]+("+PERSON+")(?:\\s+(?:आहे|है))?"
            +"(?:[.,।!\\s]+(\\1))?[.,।!]*$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    static String trimBoundary(String text) {
        return text.replaceFirst("^[\\s.,।!]+","").trim();
    }
    static String statedName(String words) { return statement(words,false); }
    static String nameLabel(String words) {
        String key=NoticeChecks.normal(trimBoundary(words)).replaceFirst("[.,:।!]+$","").trim();
        return key.matches("नाव|नांव|नाम|(?:the )?name is")?key:"";
    }
    // Spoken Marathi can join a shortened "आहे" to a preceding name. Never strip a
    // letter to invent a spelling. The explicit, separate repeat supplies every character.
    static String marathiRepeat(String statement,String answer) {
        String first=trimBoundary(statement);
        if (!first.startsWith("नाव ") || first.contains("आहे")) return "";
        String earlier=statedName(first);
        String repeated=name(trimBoundary(answer));
        if (!repeated.matches("[\\u0900-\\u097F]{3,40}") || !Character.isLetter(repeated.charAt(repeated.length()-1)))
            return "";
        return earlier.equals(repeated+"े") ? repeated : "";
    }
    static String marathiRepeat(String combined) {
        if (combined.length()>160) return "";
        String[] parts=trimBoundary(combined).split("[.,।!]+\\s*");
        return parts.length==2 ? marathiRepeat(parts[0],parts[1]) : "";
    }
    // During clarification the caller may restate the label followed by the name.
    // Require an exact repeat before accepting a new value without displaying it.
    static String repeatedName(String words) {
        if (words.length()>160) return "";
        String[] pair=trimBoundary(words).split("[.,।!]+\\s*");
        if (pair.length==2 && pair[0].equalsIgnoreCase(pair[1])) return spokenName(pair[0]);
        return statement(words,true);
    }
    private static String statement(String words,boolean repeated) {
        if (words.length()>160) return "";
        Matcher m=STATED.matcher(trimBoundary(words));
        if (!m.matches() || (repeated && m.group(2)==null)) return "";
        return spokenName(m.group(1));
    }
    static boolean confirmName(String words,String candidate) {
        String normalized=NoticeChecks.normal(words).replaceFirst("[.!।]+$","").trim();
        return normalized.equals(NoticeChecks.normal(candidate))
                || normalized.matches("हो|होय|बरोबर(?: आहे)?|हो बरोबर(?: आहे)?|हाँ|हां|सही(?: है)?|yes|correct|that's right");
    }
    static boolean rejectName(String words) {
        return NoticeChecks.normal(words).replaceFirst("[.!।]+$","").trim()
                .matches("नाही|चूक|चुकीचं|दोन्ही नाहीत|नहीं|गलत|no|neither|wrong");
    }
    static String[] suggestions(Object... candidates) {
        java.util.List<String> values=new java.util.ArrayList<>(2);
        for (Object item:candidates) {
            if (!(item instanceof String text) || text.length()>80 || text.equalsIgnoreCase("null")) continue;
            String value=name(text);
            if (value.isEmpty() || values.stream().anyMatch(value::equalsIgnoreCase)) continue;
            values.add(value);
            if (values.size()==2) break;
        }
        return values.toArray(new String[0]);
    }

    // Reject incomplete glyphs (for example an unattached vowel or a halant
    // followed by a vowel mark). Do not 'repair' them by changing the spelling.
    static String inkWord(String text) {
        if (text==null || text.equalsIgnoreCase("null") || text.length()>80) return "";
        String value=java.text.Normalizer.normalize(text.trim(),java.text.Normalizer.Form.NFC);
        if (value.matches(".*(?:्[ािीुूृॄॅेैॉोौ]|[ािीुूृॄॅेैॉोौ][्ािीुूृॄॅेैॉोौ]).*")) return "";
        return name(value);
    }
    static String[] wordReadings(String input) {
        if (input==null || input.contains("[?]") || input.contains("\n")
                || input.contains("\r") || input.length()>80) return new String[0];
        String[] split=input.trim().split("\\s*\\|\\s*",-1);
        if (split.length>2) return new String[0];
        return suggestions(inkWord(split[0]),split.length==2?inkWord(split[1]):"");
    }

    // Preserve the caller's script and ordering when the model transliterates the buttons.
    static String[] options(String words) {
        String clean=trimBoundary(words);
        Matcher pair=NAMES.matcher(clean);
        int comma=clean.indexOf(',');
        if (!pair.lookingAt() && comma>0 && !name(clean.substring(0,comma)).isEmpty())
            pair=NAMES.matcher(trimBoundary(clean.substring(comma+1)));
        pair.reset();
        if (!pair.find() || !CHOICE.matcher(NoticeChecks.normal(words)).find()) return null;
        String first=name(pair.group(1)), second=name(pair.group(2));
        if (first.isEmpty() || second.isEmpty() || first.equalsIgnoreCase(second)) return null;
        return new String[]{first,second};
    }

    private static Slot uniqueSlot(Field target,String text,boolean photo) {
        Slot found=null;
        for (Field field:Field.values()) {
            if (field!=target && !(target==Field.NAME && field.key.equals("name"))) continue;
            Matcher slot=(photo?field.photoSlot:field.slot).matcher(text);
            while (slot.find()) {
                if (found!=null) return MULTIPLE;
                String value=slot.group(2).trim();
                if (value.isEmpty() || value.length()>90) return null;
                found=new Slot(slot.group(1),value);
            }
        }
        return found;
    }

    static String printedVenue(Request request,String draft,String input) {
        if (request==null || request.field()!=Field.VENUE || request.source()!=Source.PHOTO
                || input.length()>400 || !Field.VENUE.photoSlot.matcher(input).find()) return "";
        Edit edit=edit(request,draft,input);
        return edit==null || !edit.exact() ? "" : edit.value();
    }

    static Edit edit(Request request,String draft,String input) {
        if (request==null || input.isEmpty() || input.contains("[?]")) return null;
        Field field=request.field();
        String value=input;
        if (request.source()==Source.PHOTO) {
            Slot photographed=uniqueSlot(field,input,true);
            if (photographed==MULTIPLE) return null;
            if (photographed!=null) value=photographed.value();
            else if (input.contains("\n") || input.contains(":") || input.contains("：")) return null;
        }
        value=name(value);
        if (value.isEmpty()) return null;
        Slot original=uniqueSlot(field,draft,false);
        // In prose or a notice with multiple possible destinations, constrain the model's
        // next write to the confirmed value but let it clarify the exact passage first.
        if (original==null || !WORDS.matcher(original.value()).matches())
            return new Edit(field.key,value,"","",original==MULTIPLE);
        String old=original.label()+original.value();
        if (draft.indexOf(old)!=draft.lastIndexOf(old)) return new Edit(field.key,value,"","",true);
        return new Edit(field.key,value,old,original.label()+value,false);
    }
}
