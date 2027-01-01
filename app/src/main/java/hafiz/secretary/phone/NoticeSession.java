package hafiz.secretary.phone;

import static hafiz.secretary.phone.SecretaryPrompt.*;
import android.content.Context;
import android.os.SystemClock;
import org.json.*;
import java.util.*;
import java.util.regex.Pattern;

// All state changes run on the activity thread. A ticket identifies both the speech
// and the current draft. Each new final utterance, tap or edit invalidates it.
final class NoticeSession {
    private final Context context;
    private final Deque<String> previous = new ArrayDeque<>();
    private final Deque<String> speech = new ArrayDeque<>();
    private int retrievedNumber, retrievedAt=-1;
    String draft, words="", choice="", photo="", reference="";
    long processing;
    boolean listening, waitingChoice, waitingCamera, share;
    private int approvedAt=-1, speechId, editedAt=-1, pickedAt=-1, photoAt=-1;
    private int reviewAt=-1;
    private int offlineReviewRevision=-1, offlineReviewAfter=-1;
    private int reviewedByVoice=-1;
    private long editPermit, consumedEditPermit=-1;
    // A secondary transcript may span multiple packets. It belongs only to the
    // caller turn and draft in which its first packet arrived.
    private Object voiceWindow=new Object();
    private NoticeDetail.Request detailRequest;
    private NoticeDetail.Edit detailEdit;
    private NoticeDetail.Source lastDetailSource;
    private NoticeDetail.Source appliedSource;
    private NoticeDetail.Field detailField,appliedField;
    private long appliedUntil;
    private String displayOnly="";
    private long detailUntil;
    private static final long NAME_ANSWER_MS=30_000;
    private static final Pattern CANCEL_INPUT=Pattern.compile(
            "थांब|रुक|ठहर|रद्द|बंद करा|बंद करो|(?:फोटो|कॅमेरा|पर्याय) नको|\\b(?:cancel|stop|never mind|close it)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern REVIEWED=Pattern.compile(
            "^(?:(?:हो|होय|हा|हाँ|हां|yes|ok(?:ay)?|ठीक आहे|ठीक है)[ ,.!।]+)?(?:(?:मी )?(?:मसुदा )?(?:तपासल[ाे]|बरोबर आहे)|(?:मैंने )?(?:मसौदा )?(?:देख लिया|सही है)|(?:i (?:have )?)?(?:checked|reviewed) (?:the draft|it))",
            Pattern.CASE_INSENSITIVE);
    NoticeChecks checks;
    private final Deque<NoticeChecks> priorChecks=new ArrayDeque<>();
    private boolean storageFailed;
    int revision;
    private static final Pattern CORRECTION=Pattern.compile(
            "ऐवजी|च्या जागी|बदला|बदलून|दुरुस्त करा|बदल दो|बदल दीजिए|की जगह|"
            +"(?:नाही|नहीं|नही).{0,35}(?:बजे|वाज|कर दीजिए|कर दो|रुपये)|"
            +"\\b(?:change (?:it|the|that)|replace|instead of|make it|correct the)\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern KEEP=Pattern.compile(
            "^(?:आधीचं बरोबर(?: आहे)?|बदल नको|जैसा है वैसा|पहले वाला सही|keep (?:it as is|the original)|no changes)[.!।]*$",Pattern.CASE_INSENSITIVE);
    private static final Pattern UNDO=Pattern.compile(
            "^(?:undo(?: the (?:last )?(?:edit|change))?|revert (?:the )?last (?:edit|change)|"
            +"आधीचं बरोबर(?: होतं)?|मागचा बदल (?:रद्द करा|मागे घ्या)|शेवटचा बदल मागे घ्या|"
            +"पिछला बदलाव (?:वापस लो|हटा दो)|पहले जैसा कर दो)[.!।]*$",Pattern.CASE_INSENSITIVE);
    private static final Pattern ISSUE_LEAD=Pattern.compile(
            "^(?:(?:नाही|नहीं|नही|no)(?:[ ,.!।]+(?:काही\\s+बदल\\s+नाही(?:त)?|बदल\\s+नाही(?:त)?|आणखी\\s+काही\\s+नाही|और\\s+कुछ\\s+नहीं|कोई\\s+बदलाव\\s+नहीं|nothing(?:\\s+else)?|(?:no\\s+)?(?:more\\s+)?changes?))?"
            +"|(?:हो|होय|हा|हं|झालं|झाले|ठीक आहे|बरोबर(?: आहे)?|चालेल|ओके|हाँ|हां|हो गया|ठीक है|ok(?:ay)?|yes|sure|done|all good|looks good|please))"
            +"[ ,.!।]+",Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_NO_CHANGES=Pattern.compile(
            "^(?:नाही|नहीं|नही|no)(?:[ ,.!।]+(?:काही\\s+बदल\\s+नाही(?:त)?|बदल\\s+नाही(?:त)?|आणखी\\s+काही\\s+नाही|और\\s+कुछ\\s+नहीं|कोई\\s+बदलाव\\s+नहीं|nothing(?:\\s+else)?|(?:no\\s+)?(?:more\\s+)?changes?))?[ ,.!।]+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WITHOUT_SIGNATURE=Pattern.compile(
            "\\bwithout\\s+(?:a\\s+)?signature\\b|सही\\s*शिवाय|बिना\\s+सही(?:\\s+के)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIRECT_ISSUE=Pattern.compile("(?i)"
            +"^(?:(?:आता|अब|बस|फक्त|just|now|please)\\s+)*"
            +"(?:(?:ही\\s+नोटीस|ही\\s+सूचना|ही|ती|नोटीस|सूचना|पीडीएफ|pdf|इसे|ये\\s+नोटिस|इस\\s+नोटिस\\s+को|नोटिस|the\\s+notice|this\\s+notice|the\\s+pdf|notice|it)\\s+)?"
            +"(?:(?:फक्त\\s+)?(?:सेव्ह|सेव|जतन)\\s*(?:करा|कर|करून|करो|कर\\s+दो|कर\\s+दीजिए)(?:\\s+(?:आणि|और))?\\s*"
            +"|(?:सही|स्वाक्षरी|हस्ताक्षर|साइन)\\s*(?:करून|लावून|लाव|लावा|करा|करके|लगाकर)\\s*(?:आणि|और)?\\s*"
            +"|(?:please\\s+)?(?:save|sign)(?:\\s+(?:it|the\\s+notice|the\\s+pdf|this(?:\\s+notice)?))?(?:\\s+and)?\\s*)?"
            +"(?:(?:फक्त\\s+)?(?:सेव्ह|सेव|जतन)\\s*(?:करा|कर|करो|कर\\s+दो|कर\\s+दीजिए)|save(?:\\s+(?:it|the\\s+notice|the\\s+pdf|this(?:\\s+notice)?))?"
            +"|(?:(?:व्हॉट्स\\s*[ॲअएऐ]?प|वॉट्स\\s*[ॲअएऐ]?प|व्हाट्स\\s*[ऐएअ]?प|वाट्स\\s*[ऐएअ]?प|whats?\\s*'?s?\\s*app)\\s*(?:वर|पर|पे|में)\\s*)?"
            +"(?:पाठवा|पाठव|पाठवून\\s*(?:द्या|दे|टाका|टाक)|सेंड\\s*करा|शेअर\\s*करा|शेयर\\s*कर(?:ो|\\s*दो|\\s*दीजिए)|भेज(?:ो|\\s*दो|\\s*दीजिए)"
            +"|(?:send|share)(?:\\s+(?:it|the\\s+notice|the\\s+pdf|this))?(?:\\s+(?:on|via|to)\\s+whats?\\s*'?s?\\s*app)?))"
            +"(?:\\s+(?:सही\\s*शिवाय|बिना\\s+(?:सही|साइन|हस्ताक्षर)(?:\\s+के)?|without\\s+(?:a\\s+)?sign(?:ature)?))?"
            +"(?:\\s+(?:आता|अब|now|right\\s+now|please|साहेब|जी))?[.!।]*$");
    private static final Pattern NON_EDIT=Pattern.compile("(?i)^(?:हॅलो|हेलो|hello|hi|हो|हं|हाँ|हां|yes|no|नाही|नहीं|ठीक आहे|"
            +"ठीक है|ok(?:ay)?|बरोबर(?: आहे)?|done|झालं|झाले|धन्यवाद|thank(?:s| you)|"
            +"दाखवा|वाचा|नोटीस दाखवा|मसुदा दाखवा|show (?:it|the draft)|read (?:it|the draft))[.!?।]*$");
    private static final Pattern READ_OR_STATUS=Pattern.compile("(?i)^(?:please\\s+|कृपया\\s+)?"
            +"(?:(?:मसुदा|नोटीस|सूचना|वेळ|नाव|मसौदा|नोटिस|समय|नाम)\\s+)?"
            +"(?:झालं का|झालंय का|हो गया क्या|दाखवा|दाखव|वाचून दाखवा|वाचून सांगा|"
            +"पुन्हा सांगा|दिखाओ|दिखाइए|पढ़कर सुनाओ|पढ़कर सुनाइए|किती वाजता|काय लिहिलं|"
            +"(?:show|read) (?:me )?(?:it|(?:the )?(?:draft|notice))(?: back)?|repeat that|is it done)[.!?।]*$");
    private static final Pattern NO_EDIT=Pattern.compile("(?is)^(?:please\\s+)?(?:"
            +"(?:don't|don’t|do not)\\s+(?:edit|change|replace|remove|add|rewrite)\\b.*"
            +"|(?:बदलू|बदल|लिहू|काढू|जोडू)\\s+नका|.*\\s+(?:बदलू|लिहू|काढू|जोडू)\\s+नका[.!।]*"
            +"|(?:.*\\s+)?मत\\s+(?:बदलो|बदलना|लिखो|हटाओ|जोड़ो)[.!।]*)$");
    private static final Pattern DETAILS=Pattern.compile(
            "[\\p{Nd}₹]|वाज|बजे|सकाळ|संध्याकाळ|दुपार|तारीख|दिनांक|रुपय|रक्कम|फ्लॅट|श्री[. ]|नाव[: ]|बैठक|मीटिंग|"
            +"\\b(time|meeting|flat|date|amount|rupees|venue|name|am|pm)\\b",Pattern.CASE_INSENSITIVE);
    private final ConversationTurn turn=new ConversationTurn();
    private SecretaryStore.DraftVersion stored;
    private NoticeDocument document;
    NoticeDocument document() {
        if (document==null || document.revision!=revision || !document.text.equals(draft))
            document=new NoticeDocument(draft,revision);
        return document;
    }
    ConversationTurn.State state() {
        return new ConversationTurn.State(speechId,revision,
                listening?ConversationTurn.Phase.LISTENING:
                processing!=0?ConversationTurn.Phase.READING:
                waitingCamera?ConversationTurn.Phase.CAMERA:
                waitingChoice?ConversationTurn.Phase.CHOICE:
                approved()?ConversationTurn.Phase.SIGNATURE:
                expectsName()?ConversationTurn.Phase.NAME:
                reviewAt==speechId?ConversationTurn.Phase.REVIEW:ConversationTurn.Phase.EDIT);
    }
    private static final Pattern STOP = Pattern.compile("थांब|रुक|बदल|ठहर|रद्द|मत भेज|पाठवू न|cancel|stop|wait|don't|don’t|do not|change|hold on",Pattern.CASE_INSENSITIVE);
    private static final Pattern SEND = Pattern.compile("पाठव|शेअर|शेयर|वॉट्स|व्हॉट्स|वाट्स|व्हाट्स|भेज|सेंड|\\b(resend|send|share|whatsapp|whats\\s*app|what'?s\\s*app)\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern SEND_COMMAND = Pattern.compile(
            "पाठवा|पाठव(?=\\s|[.!।]|$)|पाठवून\\s*(?:द्या|दे|टाका|टाक)|शेअर\\s*करा|शेयर\\s*कर(?:ो|\\s*दो|\\s*दीजिए)|भेज(?:ो|\\s*दो|\\s*दीजिए)|सेंड\\s*करा"
                    +"|\\b(?:resend|send|share)\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern LATEST_DOCUMENT=Pattern.compile(
            "(?:शेवटची\\s+(?:नोटीस|सूचना)|मागची\\s+(?:नोटीस|सूचना)|पिछल[ाी]\\s+(?:नोटिस|सूचना)|"
                    +"आखिरी\\s+(?:नोटिस|सूचना)|(?:last|latest|previous)\\s+(?:notice|pdf))",Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGITAL_SERIAL=Pattern.compile(
            "(?i)(?<![\\p{L}\\p{N}])(?:digital|डिजिटल)\\s*[/ -]?\\s*([1-9][0-9]{0,7})(?![\\p{L}\\p{N}])");
    private static final Pattern FINAL = Pattern.compile("झालं|झालंय|झाले|मंजूर|सेव्ह|सेव\\s*(?:कर|किया)|जतन\\s*कर|जमा करा|फायनल|फाइनल|हो गया|\\b(done|save|approve|finali[sz]e)\\b",Pattern.CASE_INSENSITIVE);
    private static final Pattern QUESTION_OR_REFUSAL = Pattern.compile(
            "\\?|नको|नका|नाही|नहीं|नही|मत\\b|don't|don’t|\\b(dont|never|no|not|without|did you|have you|is it|are you)\\b"
            +"|झालंय? का|झाले का|हो गया क्या|पाठवल[ीेऽं]? का|पाठवू का|सेव्ह केल[ीें]? का|भेज दिया क्या|भेज दूं",
            Pattern.CASE_INSENSITIVE);
    static boolean asksForNewDraft(String speech) {
        if (speech==null || STOP.matcher(speech).find() || questionOrRefusal(speech)) return false;
        String noun="(?:नवीन (?:नोटीस|मसुदा)|दुसरी (?:नोटीस|सूचना)|नई (?:नोटिस|सूचना)|नया मसौदा|\\b(?:new|another) (?:draft|notice)\\b)";
        if (speech.trim().matches("(?is)"+noun+"[.!।]?")) return true;
        if (speech.matches("(?is).*(दाखव|दिखा|वाचा|पाठव|भेज|\\b(?:show|open|read|share|send)\\b).*")) return false;
        return speech.matches("(?is).*"+noun+".*")
                && speech.matches("(?is).*(बनवा|करा|सुरू|तयार|बनाओ|लिहा|लिखो|चालू|\\b(?:start|make|write|draft|create|begin)\\b).*");
    }
    private static final Pattern NO = Pattern.compile("नको|नाही|नकोय|बिना|शिवाय|नहीं|नही|मत|without|no|don't|do not",Pattern.CASE_INSENSITIVE);
    private static final Pattern YES = Pattern.compile("हो|होय|हा|हं|हां|हाँ|जी|करा|करो|लावा|लाव|लावून|लगाओ|लगा\\s*दो|लगा\\s*दीजिए|कर\\s*दो|कर\\s*दीजिए|ओके|ठीक\\s*आहे|ठीक\\s*है|बरोबर|चालेल|\\b(yes|yeah|yep|sure|ok|okay|sign|please\\s+sign|go\\s+ahead|do\\s+it|with\\s+signature)\\b",Pattern.CASE_INSENSITIVE);

    NoticeSession(Context c) {
        context=c;
        synchronized (SecretaryStore.class) {
            draft=SecretaryStore.draft(c);
            reference=SecretaryStore.draftReference(c);
            checks=NoticeChecks.restore(SecretaryStore.draftChecks(c));
            stored=SecretaryStore.draftVersion(c);
        }
    }
    private static String stripNoChangesLead(String value) {
        if (value==null) return "";
        String cleaned=WITHOUT_SIGNATURE.matcher(value.trim()).replaceAll(" ").trim();
        var leadingNo=LEADING_NO_CHANGES.matcher(cleaned);
        if (leadingNo.matches()) {
            String tail=leadingNo.group(1).trim();
            if (!tail.isEmpty() && (SEND.matcher(tail).find() || FINAL.matcher(tail).find()))
                return tail;
        }
        return cleaned;
    }
    static boolean correcting(String value) { return CORRECTION.matcher(value).find() || SpokenEdit.from(value)!=null; }
    boolean callerRequestedUndo() { return UNDO.matcher(words.trim()).matches(); }
    static boolean explicitIssue(String value) {
        if (value==null || questionOrRefusal(value) || correcting(value)
                || asksForNewDraft(value) || shareLatest(value)) return false;
        String effective=stripNoChangesLead(value);
        if (STOP.matcher(effective).find()) return false;
        String trimmed=effective.trim();
        if (trimmed.isEmpty() || UNDO.matcher(trimmed).matches()) return false;
        if (trimmed.matches("(?i)(?:झालं|झाले|झालंय|done|हो गया|फायनल करा|फाइनल करो|मंजूर करा|approve|finalize)[.!।]*")) return true;
        String stripped=trimmed;
        for (int i=0;i<2;i++) {
            var lead=ISSUE_LEAD.matcher(stripped);
            if (!lead.find()) break;
            String rest=stripped.substring(lead.end()).trim();
            if (rest.isEmpty()) break;
            stripped=rest;
        }
        return DIRECT_ISSUE.matcher(stripped).matches();
    }
    static boolean shareLatest(String text) {
        if (!sendRequest(text)) return false;
        String effective=stripNoChangesLead(text);
        var document=LATEST_DOCUMENT.matcher(effective);
        if (!document.find()) return false;
        return directDelivery(effective.substring(0,document.start())+effective.substring(document.end()));
    }
    private static boolean directDelivery(String phrase) {
        String command=phrase.trim().replaceAll("\\s+"," ").replaceFirst("(?i)\\bthe(?:\\s+(?=on\\b|via\\b|to\\b)|$)","").trim();
        command=command.replaceFirst("(?i)\\b(send|resend)\\s+me\\b","$1")
                .replaceFirst("^(?:पुन्हा|फिर से)\\s+","");
        return sendRequest(command) && (DIRECT_ISSUE.matcher(command).matches() || command.matches("(?i)^(?:please\\s+)?resend[.!।]*$"));
    }
    static boolean saveOnlyRequest(String text) {
        return text!=null && !sendRequest(text) && FINAL.matcher(text).find()
                && text.matches("(?is).*(फक्त|केवळ|सिर्फ|केवल|\\b(?:just|only)\\b).*");
    }
    int speechNumber() { return speechId; }
    Object voiceWindow() { return voiceWindow; }
    boolean canRecoverClock(String value) {
        if (draft.isEmpty() || approved() || correctionPending() || detailRequest!=null || detailEdit!=null
                || value.length()>160 || !correcting(value) || cancelsInput(value) || sendRequest(value)
                || NoticeDetail.refersToInput(NoticeChecks.normal(value))) return false;
        return checks.isExplicitClockChange(draft,value);
    }
    boolean canRecoverReadback(String value) {
        return !draft.isEmpty() && !approved() && !correctionPending() && detailRequest==null
                && detailEdit==null && NoticeDetail.detailReadback(value);
    }
    private void checkpoint() {
        revision++;
        invalidate();
        if (!draft.isEmpty()) storageFailed=!persist(draft,checks);
    }
    private boolean persist(String value,NoticeChecks pending) {
        synchronized (SecretaryStore.class) {
            if (!stored.equals(SecretaryStore.draftVersion(context))
                    || !SecretaryStore.draft(context,value,pending.json().toString())) return false;
            stored=SecretaryStore.draftVersion(context);
            return true;
        }
    }
    SecretaryStore.DraftVersion storedVersion() { return stored; }
    void invalidate() { turn.revoke(); }
    void gap() {
        revoke();
        clearDetail();
        appliedSource=null;
        appliedField=null;
        words="";
        displayOnly="";
        reviewAt=-1;
        offlineReviewRevision=reviewedByVoice=-1;
        retrievedNumber=0;
        retrievedAt=-1;
        listening=true;
        // A reconnect drops authorization, including a previously completed photo or choice.
        consumedEditPermit=editPermit;
    }
    void interim() { listening=true; invalidate(); }
    void clearListening() { listening=false; }
    void ignoreTranscript() { listening=false; }
    void clearDetail() {
        detailRequest=null;
        detailEdit=null;
        detailField=null;
        lastDetailSource=null;
        detailUntil=0;
    }
    boolean expectsName() {
        return detailRequest!=null && detailRequest.source()==NoticeDetail.Source.SPEECH
                && SystemClock.elapsedRealtime()<detailUntil && !waitingChoice && !waitingCamera && processing==0;
    }
    boolean expectsOptions() {
        return detailRequest!=null && detailRequest.source()==NoticeDetail.Source.CHOICE;
    }
    boolean personInput() {
        return detailRequest!=null && detailRequest.field().key.equals("name");
    }
    boolean differentTarget(NoticeDetail.Request next) {
        return detailRequest!=null && next.field()!=detailRequest.field()
                && !(personInput() && next.field()==NoticeDetail.Field.NAME);
    }
    boolean holdsDetail(String text) {
        return detailRequest!=null && !cancelsInput(text) && (NoticeDetail.aside(text)
                || SigningGuide.languageOnly(text));
    }
    boolean expectsPhoto() {
        return detailRequest!=null && detailRequest.source()==NoticeDetail.Source.PHOTO;
    }
    NoticeDetail.Request photoRequest() { return expectsPhoto() ? detailRequest : null; }
    boolean beginNameChoice() {
        if (!expectsName()) return false;
        detailRequest=new NoticeDetail.Request(detailRequest.field(),NoticeDetail.Source.CHOICE);
        waitingChoice=true;
        clearListening();
        revoke();
        return true;
    }
    boolean retryNameChoice() {
        if (!waitingChoice || !expectsOptions() || !detailRequest.field().key.equals("name")) return false;
        detailRequest=new NoticeDetail.Request(detailRequest.field(),NoticeDetail.Source.SPEECH);
        detailUntil=SystemClock.elapsedRealtime()+NAME_ANSWER_MS;
        waitingChoice=false;
        reviewAt=-1;
        consumedEditPermit=editPermit;
        clearListening();
        revoke();
        return true;
    }
    NoticeDetail.Edit detailEdit() { return detailEdit; }
    String displayOnly() { return displayOnly; }
    private boolean needsDetailClarification() {
        return detailEdit!=null && detailEdit.needsTarget()
                || photoAt==speechId && photo.contains("[?]") && pickedAt!=speechId;
    }
    boolean editedForInput() { return editPermit==consumedEditPermit && editedAt==speechId; }
    boolean alreadyApplied(String tool) {
        if (!editedForInput() || appliedSource==null) return false;
        return switch (appliedSource) {
            case PHOTO -> "photo".equals(tool);
            case CHOICE -> "choose".equals(tool);
            case INK -> "write_word".equals(tool);
            case SPEECH -> false;
        };
    }
    static boolean cancelsInput(String text) { return CANCEL_INPUT.matcher(text).find(); }

    private void acceptDetail(NoticeDetail.Source source,String value) {
        NoticeDetail.Request request=detailRequest;
        clearDetail();
        if (value.isEmpty()) return;
        lastDetailSource=source;
        detailUntil=SystemClock.elapsedRealtime()+NAME_ANSWER_MS;
        if (request==null) return;
        if (request.source()!=source && !(source==NoticeDetail.Source.INK
                && (request.source()==NoticeDetail.Source.CHOICE || request.source()==NoticeDetail.Source.SPEECH))) return;
        if (checks.alternatives!=null || !checks.issue.isEmpty()) return;
        detailEdit=NoticeDetail.edit(request,draft,value);
        if (detailEdit!=null) {
            if (detailEdit.exact() && detailEdit.old().equals(detailEdit.replacement())) {
                // Picking the existing spelling confirms that field. It must not
                // leave a fresh edit permit for a delayed model response.
                consumedEditPermit=editPermit;
                editedAt=speechId;
                appliedSource=source;
                appliedField=request.field();
                clearDetail();
                invalidate();
                return;
            }
            detailField=request.field();
            checks.requireDetail(detailEdit);
            reviewAt=-1;
            checkpoint();
        }
    }
    void photoRead(String text) {
        voiceWindow=new Object();
        displayOnly="";
        photo=text;
        photoAt=text.isEmpty()?-1:speechId;
        if (!text.isEmpty()) editPermit++;
        else consumedEditPermit=editPermit;
        invalidate();
        acceptDetail(NoticeDetail.Source.PHOTO,text);
    }
    boolean heard(String value) {
        return heard(value,false);
    }
    void heardSelection(String value) { heard(value,true); }
    private boolean heard(String value,boolean selection) {
        boolean justApplied=editedForInput();
        voiceWindow=new Object();
        words=value;
        speechId++;
        editPermit++;
        invalidate();
        listening=false;
        speech.add(value);
        while (speech.size()>24) speech.removeFirst();
        boolean stop=STOP.matcher(stripNoChangesLead(value)).find();
        displayOnly="";
        if (selection) { revoke(); return false; }
        if (NoticeDetail.detailReadback(value)) {
            // Asking to hear the confirmed details cannot authorize any edits,
            // approval, signature or sharing, even if the audio was recovered.
            consumedEditPermit=editPermit;
            revoke();
            return false;
        }
        NoticeDetail.Request next=NoticeDetail.request(value);
        displayOnly=NoticeDetail.displayValue(value,draft);
        if (!displayOnly.isEmpty()) {
            clearDetail();
            revoke();
            return false;
        }
        if (holdsDetail(value)) {
            consumedEditPermit=editPermit;
            revoke();
            return false;
        }
        if (next==null && expectsName() && !NoticeDetail.spokenName(value).isEmpty()) {
            choice="";
            revoke();
            acceptDetail(NoticeDetail.Source.SPEECH,value);
            return false;
        }
        boolean status=NON_EDIT.matcher(value.trim()).matches() || READ_OR_STATUS.matcher(value.trim()).matches();
        if (next!=null) {
            if (detailRequest!=null && next.field()==NoticeDetail.Field.NAME
                    && detailRequest.field().key.equals("name") && SystemClock.elapsedRealtime()<detailUntil)
                next=new NoticeDetail.Request(detailRequest.field(),next.source());
            // A caller can say "use the one I selected" just after the tap was applied.
            // Acknowledge that edit without reopening the input or granting another write.
            if (justApplied && next.source()==appliedSource && next.field()==appliedField
                    && SystemClock.elapsedRealtime()<appliedUntil && NoticeDetail.usesPreviousValue(NoticeChecks.normal(value))) {
                revoke();
                consumedEditPermit=editPermit;
                editedAt=speechId;
                return stop;
            }
            boolean usePrevious=next.source()==lastDetailSource && SystemClock.elapsedRealtime()<detailUntil
                    && NoticeDetail.usesPreviousValue(NoticeChecks.normal(value));
            clearDetail();
            detailRequest=next;
            detailUntil=SystemClock.elapsedRealtime()+NAME_ANSWER_MS;
            revoke();
            if (usePrevious) acceptDetail(next.source(),next.source()==NoticeDetail.Source.PHOTO ? photo : choice);
            else if (next.source()==NoticeDetail.Source.PHOTO) photo="";
            else choice="";
            return stop;
        }
        boolean continuation=detailRequest!=null && NoticeDetail.refersToInput(NoticeChecks.normal(value))
                && !explicitIssue(value) && !cancelsInput(value);
        if (continuation) return stop;
        if (!status || cancelsInput(value)) clearDetail();
        if (KEEP.matcher(value.trim()).matches() && checks.mayKeep()) { checks.keep(); checkpoint(); }
        else if (!NO_EDIT.matcher(value.trim()).matches() && !SigningGuide.languageOnly(value)
                && !explicitIssue(value) && (signatureAnswer(value)==null || !approved())
                && checks.listen(value,draft,correcting(value))) checkpoint();
        boolean correction=correctionPending();
        if (correction) reviewAt=-1;
        if (stop || correction || (approved() && (speechId!=approvedAt+1 || signatureAnswer(value)==null))) approvedAt=-1;
        return stop;
    }
    void picked(String option) {
        picked(option,false);
    }
    void picked(String option,boolean written) {
        displayOnly="";
        waitingChoice=false; choice=option; pickedAt=option.isEmpty()?-1:speechId; reviewAt=-1; revoke();
        if (!option.isEmpty()) editPermit++;
        else consumedEditPermit=editPermit;
        if (checks.alternatives!=null) { clearDetail(); checks.select(option,draft); checkpoint(); }
        else acceptDetail(written?NoticeDetail.Source.INK:NoticeDetail.Source.CHOICE,option);
    }
    void approve(boolean whatsapp) { voiceWindow=new Object(); approvedAt=speechId; share=whatsapp; invalidate(); }
    boolean approved() { return approvedAt>=0; }
    void offerVoiceReview() {
        offlineReviewRevision=revision;
        offlineReviewAfter=speechId;
    }
    boolean offeredVoiceReview() { return offlineReviewRevision==revision && REVIEWED.matcher(words.trim()).find(); }
    boolean acceptVoiceReview(JSONObject args) {
        if (offlineReviewRevision!=revision || speechId<=offlineReviewAfter || !approvalError(args).isEmpty()
                || !REVIEWED.matcher(words.trim()).find() || (!sendRequest(words) && !FINAL.matcher(words).find())) return false;
        reviewedByVoice=revision;
        offlineReviewRevision=-1;
        return true;
    }
    boolean reviewedByVoice() { return reviewedByVoice==revision; }
    void acceptOfflineClean() {
        if (!draft.isEmpty() && finalCheck().isEmpty()) {
            reviewedByVoice=revision;
            offlineReviewRevision=-1;
        }
    }
    void acknowledgeVisibleDraft() {
        if (!draft.isEmpty() && finalCheck().isEmpty() && reviewAt<0) {
            reviewAt=Math.max(0,speechId-1);
        }
    }
    void revoke() { voiceWindow=new Object(); approvedAt=-1; invalidate(); }
    void consumeApproval() {
        revoke();
        consumedEditPermit=editPermit;
        editedAt=speechId;
    }
    static boolean cancelsExport(String words) {
        return STOP.matcher(words).find() || words.matches("(?is).*(नको|रद्द|मत करो|मत लग|बंद कर|सही करू नका|सही लावू नका|\\b(no|abort|edit|discard)\\b).*")
                || words.trim().matches("(नहीं|नाही|नका|ना)[.!।]*");
    }
    private String numbered() {
        StringBuilder b=new StringBuilder();
        int i=0;
        for (String line : draft.split("\n")) if (!line.trim().isEmpty()) b.append(++i).append("  ").append(line).append('\n');
        return b.toString();
    }
    String photoStatus() {
        if (processing==0) return waitingCamera ? "Awaiting capture" : "Idle";
        long seconds=(SystemClock.elapsedRealtime()-processing)/1000;
        return seconds<60 ? "Processing, about one minute. Elapsed seconds " + seconds
                : "Still processing after " + seconds + " seconds. Say it is taking longer. Do not restart or promise a time.";
    }
    JSONObject snapshot() {
        return obj("latest",words,"final_transcript",new JSONArray(speech),"draft",draft,"reading_lines",numbered(),
                "detail_target",detailRequest==null?"":detailRequest.field().name(),
                "detail_source",detailRequest==null?"":detailRequest.source().name(),
                "draft_revision",revision,"document",document().context(),"input_phase",state().phase().name(),
                "awaiting_name",expectsName(),"edit_already_applied",editedForInput(),
                "selected_detail",choice,"waiting_for_detail",waitingChoice,"needs_readback",needsReview(),
                "unresolved_correction",correctionPending(),"draft_is_issued",false,
                "required_values",checks.json().optJSONObject("pending"),"confirmed_values",checks.json().optJSONObject("confirmed"),
                "correction_instruction",checks.instruction,"review_issue",checks.issue,
                "signature_available",SecretaryStore.ink(context).isFile() && !SecretaryStore.legacyInk(context).exists(),
                "waiting_for_signature_answer",approved(),"photo_state",photoStatus(),
                "photo_text",photo,"reference_number",reference,"pending_speech",listening,"latest_saved_number",SecretaryStore.last(context));
    }
    JSONObject read() {
        boolean visualInput=editPermit!=consumedEditPermit
                && (photoAt==speechId && !photo.isEmpty() || pickedAt==speechId && !choice.isEmpty());
        String ticket=turn.issue(state(),!words.isEmpty() || visualInput);
        String instruction;
        if (listening) instruction="Speech is unfinished. Wait for the caller.";
        else if (processing!=0) instruction="Reading is in progress. If asked give progress only. Do not start again.";
        else if (waitingCamera) instruction="Wait for the photo already requested. Do not open a second camera.";
        else if (waitingChoice) instruction="Use the current screen. Wait for one selection or a new request. Never guess or write.";
        else if (NoticeDetail.detailReadback(words)) instruction="Read only the requested details aloud now from the current draft, in the caller's language. Preserve the actual names and time. Do not edit or ask for approval.";
        else if (ticket.isEmpty()) instruction="No finalized words available. Wait or ask the caller to repeat.";
        else if (approved()) instruction=speechId>approvedAt && signatureAnswer(words)!=null
                ? "The caller answered the signature question. Call finish now."
                : "The draft is already approved. Ask whether to sign and wait for a separate spoken yes or no.";
        else if (editedForInput()) instruction="This edit is already applied. Use the displayed draft. Wait for the next request.";
        else if (needsDetailClarification()) instruction="Ask which field or unclear text the caller means before writing.";
        else if (!displayOnly.isEmpty()) instruction="The requested detail is already on screen. Do not change the draft.";
        else if (expectsName()) instruction="Ask only for the name. Wait for the caller's answer.";
        else instruction="Check details against the caller's speech.";
        return obj("ticket",ticket,"context",snapshot(),"instruction",instruction);
    }
    String check(JSONObject args) {
        if (!turn.accepts(args.optString("ticket"),state()))
            return "Read current finalized transcript again before acting.";
        if (!stored.equals(SecretaryStore.draftVersion(context)))
            return "The stored draft changed. Reopen it before editing or issuing.";
        if (waitingChoice || waitingCamera || processing!=0) return "Wait for the outstanding choice or photo.";
        return "";
    }
    String change(JSONObject args, boolean undo) {
        String error=check(args);
        if (!error.isEmpty()) return error;
        if (approved()) return "The current draft was approved. Wait for a new correction before editing.";
        if (needsDetailClarification()) return "Clarify the uncertain text or repeated field before editing.";
        if (pickedAt!=speechId && photoAt!=speechId && (!displayOnly.isEmpty() || NoticeDetail.requestsReadback(words)))
            return "The caller only requested a display or readback. Do not edit.";
        if (detailRequest!=null && !explicitIssue(words))
            return "Wait for the requested detail. Do not guess a value from the request.";
        if (editPermit==consumedEditPermit || (speechId<=editedAt && pickedAt!=speechId && photoAt!=speechId))
            return "Already edited for this instruction. Wait for the caller's next request.";
        if (undo && !UNDO.matcher(words.trim()).matches()) return "Undo requires a direct request to undo the last change.";
        boolean finishingAfterCorrection=explicitIssue(words) && checks.hasPendingChange();
        boolean nonEditUtterance=photoAt!=speechId && (!finishingAfterCorrection && explicitIssue(words)
                || NON_EDIT.matcher(words.trim()).matches() || READ_OR_STATUS.matcher(words.trim()).matches()
                || KEEP.matcher(words.trim()).matches() || NO_EDIT.matcher(words.trim()).matches()
                || SigningGuide.languageOnly(words));
        if (!undo && (nonEditUtterance || asksForNewDraft(words) || UNDO.matcher(words.trim()).matches()) && pickedAt!=speechId)
            return "This utterance does not request an edit.";
        String next;
        if (undo) {
            if (previous.isEmpty()) return "No earlier draft in this call.";
            next=previous.getLast();
        } else {
            String old=args.optString("old"), replacement=args.optString("replacement");
            boolean replaceAll=args.optBoolean("all") || "true".equalsIgnoreCase(args.optString("all"));
            String[] clockEdit=detailEdit==null ? checks.exactTimeEdit(draft,words) : null;
            SpokenEdit spoken=detailEdit==null && clockEdit==null ? SpokenEdit.from(words) : null;
            SpokenEdit.Match literal=spoken==null ? null : spoken.in(draft);
            if (literal!=null && literal.ambiguous())
                return "That wording occurs more than once. Ask which occurrence to replace.";
            if (old.length()>24000 || replacement.length()>24000) return "The edit is too long. Use a shorter passage.";
            if (replaceAll && !words.matches("(?is).*(सगळ|सर्व|सार्वत्रिक|प्रत्येक|सभी|हर जगह|\\ball\\b|\\bevery\\b|everywhere).*")) {
                if (clockEdit==null || clockEdit.length<3 || !clockEdit[0].equals(old) || !clockEdit[1].equals(replacement))
                    return "Use an exact passage or confirm which occurrences should change.";
            }
            boolean rewrite=words.matches("(?is).*(rewrite|पूर्ण बदल|नव्याने लिहा|पुन्हा लिहा|फिर से लिखो).*");
            if (draft.isEmpty()) {
                if (!old.isEmpty()) return "Read the current draft.";
                next=replacement;
            } else if (old.isEmpty()) {
                if (!rewrite) return "For an edit, copy the exact current passage. Rewrite only when requested.";
                next=replacement;
            } else if (replaceAll && literal!=null && spoken.all() && old.equals(literal.exactOld())
                    && replacement.equals(spoken.replacement())) {
                next=literal.updated();
            } else if (replaceAll && draft.contains(old)) {
                next=draft.replace(old,replacement);
            } else if (draft.contains(old)) {
                if (old.equals(draft) && old.contains("\n") && !rewrite)
                    return "Edit the relevant passage. A complete rewrite requires a direct request.";
                if (draft.indexOf(old)!=draft.lastIndexOf(old))
                    return "Provide one unique exact old passage including enough surrounding text, or pass all='true' to replace every occurrence.";
                NoticeDocument current=document();
                var patch=current.unique(old,replacement);
                if (patch==null || (next=patch.apply(current))==null) return "Read the current draft again.";
            } else {
                // Fallback for minor whitespace/newline drift between model memory and draft.
                String fuzzy=replaceIgnoringWhitespace(draft,old,replacement,replaceAll);
                if (fuzzy==null)
                    return "Old passage did not match. Copy the exact passage from the current draft.";
                next=fuzzy;
            }
            next=next.trim().replaceAll("\n{3,}","\n\n");
            if (next.length()>24000) return "The draft is too long. Use a separate notice.";
            if (next.isEmpty() || next.equals(draft)) return "Empty or unchanged draft.";
            if (next.contains("[?]")) return "Clarify unclear text first.";
            String protection=document().validateFields(new NoticeDocument(next,revision+1),words,detailField,rewrite);
            if (!protection.isEmpty()) return protection;
            if (detailEdit!=null && detailEdit.exact() && !draft.replace(detailEdit.old(),detailEdit.replacement()).equals(next))
                return "Change only the confirmed detail in its original field.";
            if (clockEdit!=null && words.matches("(?is).*(?:फक्त वेळ|सिर्फ समय|only (?:the )?time).*")
                    && !draft.replace(clockEdit[0],clockEdit[1]).equals(next))
                return "Change only the requested time. Preserve every other word.";
            if (literal!=null && !next.equals(literal.updated().trim().replaceAll("\\n{3,}","\\n\\n")))
                return "Make only the replacement in the caller's latest words. Keep the rest of the draft.";
            if (literal==null && previous.contains(next) && !checks.hasPendingChange())
                return "That would restore an earlier draft. Wait for an explicit undo or a new correction.";
        }
        NoticeChecks updated;
        if (undo) {
            if (correctionPending() && !words.matches("(?is).*(undo|मागे|आधीचं|पूर्वीचं|वापस).*")) return "Resolve the current correction before undo.";
            updated=priorChecks.getLast();
        } else {
            String changedField=detailEdit!=null && detailEdit.exact() ? detailEdit.key() : null;
            String conflict=checks.check(next,true,draft,changedField);
            if (!conflict.isEmpty()) {
                if (checks.alternatives!=null) { revoke(); checkpoint(); }
                return conflict;
            }
            updated=checks.applied(draft,next,words,changedField);
        }
        if (!persist(next,updated)) return "Unable to protect this edit. Keep the previous draft and explain.";
        if (undo) { previous.removeLast(); priorChecks.removeLast(); }
        else {
            previous.addLast(draft);
            NoticeChecks prior=NoticeChecks.restore(checks.json().toString());
            prior.keep();
            priorChecks.addLast(prior);
            if (previous.size()>30) { previous.removeFirst(); priorChecks.removeFirst(); }
        }
        revoke();
        consumedEditPermit=editPermit;
        editedAt=speechId;
        appliedSource=detailEdit==null ? null : lastDetailSource;
        appliedField=detailField;
        appliedUntil=detailUntil;
        clearDetail();
        draft=next;
        checks=updated;
        revision++;
        storageFailed=false;
        reviewAt=-1;
        return "";
    }
    private static String replaceIgnoringWhitespace(String text,String old,String replacement,boolean all) {
        String trimmed=old.trim();
        if (trimmed.isEmpty()) return null;
        String[] parts=trimmed.split("\\s+");
        StringBuilder rx=new StringBuilder();
        for (int i=0;i<parts.length;i++) {
            if (i>0) rx.append("\\s+");
            rx.append(Pattern.quote(parts[i]));
        }
        var m=Pattern.compile(rx.toString()).matcher(text);
        if (!m.find()) return null;
        if (all) return m.replaceAll(java.util.regex.Matcher.quoteReplacement(replacement));
        int start=m.start(), end=m.end();
        if (m.find()) return null; // ambiguous
        return text.substring(0,start)+replacement+text.substring(end);
    }

    boolean correctionPending() { return checks.unresolved || checks.alternatives!=null || !checks.issue.isEmpty(); }
    boolean displayed() {
        if (!needsReview() || draft.isEmpty() || !finalCheck().isEmpty()) return false;
        reviewAt=speechId;
        return true;
    }
    String finalCheck() {
        if (storageFailed) return "Could not protect this edit. Try again.";
        if (correctionPending()) return "Resolve the pending correction before approving this draft.";
        return checks.check(draft,false);
    }
    void flagReview(String issue,String first,String second,String kind) {
        revoke();
        reviewAt=-1;
        checks.issue=issue;
        checks.unresolved=true;
        if (!first.isEmpty() && !second.isEmpty() && !first.equals(second)) {
            checks.alternatives=new String[]{first,second};
            checks.field=kind;
        }
        checkpoint();
    }
    boolean needsReview() { return reviewAt<0 && DETAILS.matcher(draft).find(); }
    String review(JSONObject args) {
        String error=check(args);
        if (!error.isEmpty()) return error;
        if (!finalCheck().isEmpty()) return finalCheck();
        if (draft.isEmpty() || approved()) return "Review the current draft before approval.";
        reviewAt=speechId;
        invalidate();
        return "";
    }

    private static boolean questionOrRefusal(String words) {
        if (words==null) return true;
        return QUESTION_OR_REFUSAL.matcher(stripNoChangesLead(words)).find();
    }
    static boolean sendRequest(String words) {
        if (words==null) return false;
        String effective=stripNoChangesLead(words);
        return SEND_COMMAND.matcher(effective).find() && !STOP.matcher(effective).find() && !questionOrRefusal(words);
    }
    static boolean signatureSendRequest(String words) {
        return words!=null && signatureAnswer(words)!=null && SEND_COMMAND.matcher(words).find();
    }
    static Boolean signatureAnswer(String words) {
        if (words==null || words.contains("?")) return null;
        String w=words.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}।]"," ").trim().replaceAll("\\s+"," ");
        if (w.isEmpty()) return null;
        if (w.matches("(?:(?:नको|नकोय|नाही|नहीं|नही|ना|no|no thanks)\\s+)?(?:सही\\s*शिवाय|बिना (?:सही|साइन|हस्ताक्षर)(?: के)?|without (?:a )?sign(?:ature)?|skip sign(?:ature)?|no sign(?:ature)?|don ?t sign(?: it)?|do not sign(?: it)?)"
                +"(?: (?:फक्त |बस |just )?(?:सेव्ह करा|सेव्ह कर|सेव करा|सेव करो|सेव कर दो|सेव कर दीजिए|पाठवा|पाठव|पाठवून द्या|पाठवून दे|व्हॉट्स ?[ॲअएऐ]?प ?वर पाठवा|व्हाट्स ?[ऐएअ]?प पर भेज दो|भेज दो|भेजो|भेज दीजिए|save(?: it)?|send(?: it)?(?: on whatsapp)?))?"
                +"|(?:(?:सही|स्वाक्षरी|हस्ताक्षर|साइन|sign)\\s+)?(?:नको|नकोय|नाही|नाही नको|नको साहेब|नहीं|नही|ना|no|no thanks|मत लगा(?:ना|ओ|इए)|मत कर(?:ो|ना))"
                +"(?: (?:फक्त |बस |just )?(?:सेव्ह करा|सेव्ह कर|सेव करा|सेव करो|सेव कर दो|सेव कर दीजिए|पाठवा|पाठव|पाठवून द्या|पाठवून दे|व्हॉट्स ?[ॲअएऐ]?प ?वर पाठवा|व्हाट्स ?[ऐएअ]?प पर भेज दो|भेज दो|भेजो|भेज दीजिए|save(?: it)?|send(?: it)?(?: on whatsapp)?))?"
                +"|(?:save|send|share)(?: it)? without (?:a )?sign(?:ature)?(?: on whatsapp)?")) return false;
        if (STOP.matcher(w).find() || NO.matcher(w).find()) return null;
        if (w.matches("(?:हो|होय|हा|हं|हां|हाँ|जी|ओके|ठीक आहे|ठीक है|बरोबर(?: आहे)?|चालेल|yes|yeah|yep|sure|ok|okay|go ahead|do it|with signature)"
                +"(?: (?:ना|please|साहेब|जी|करा|कर|करो|लाव|लावा|लावून द्या|लावून टाका|लगा दो|लगाओ|लगा दीजिए|कर दो|कर दीजिए|करून टाका|पाठवा|पाठवून द्या|पाठवून दे|व्हॉट्स ?[ॲअएऐ]?प ?वर पाठवा|सेव्ह करा|भेज दो|भेज दीजिए|save it|send it|do it|go ahead|sign|sign it|with signature))?")) return true;
        if (w.matches("(?:(?:हो|होय|हा|हां|हाँ|जी|ओके|ठीक आहे|ठीक है|yes|ok|okay|please|put|add)\\s+)?"
                +"(?:(?:माझी|मेरी|मेरा|my)\\s+)?"
                +"(?:(?:सही|स्वाक्षरी|हस्ताक्षर|साइन|sign|signature)\\s+)?"
                +"(?:लाव|लावा|लावून द्या|लावून टाका|लावून|करा|करो|करून|कर दो|कर दीजिए|करके|लगा दो|लगाओ|लगा दीजिए|please sign|sign it|sign|signature)"
                +"(?:\\s+(?:आणि|और|and))?"
                +"(?:\\s+(?:सेव्ह करा|सेव करो|सेव कर दो|पाठव|पाठवा|पाठवून द्या|पाठवून दे|व्हॉट्स ?[ॲअएऐ]?प ?वर पाठवा|व्हाट्स ?[ऐएअ]?प पर भेज दो|भेज दो|भेज दीजिए|save(?: it)?|send(?: it)?(?: on whatsapp)?|share(?: it)?(?: on whatsapp)?))?")
                && YES.matcher(w).find()) return true;
        return null;
    }
    String approvalError(JSONObject args) {
        String error=check(args);
        if (!error.isEmpty()) return error;
        if (approved()) return "This draft is already approved. Wait for the spoken signature decision.";
        if (!finalCheck().isEmpty()) return finalCheck();
        if (needsReview() || (reviewAt>=0 && speechId<=reviewAt))
            return "Use review_details and read back the exact critical details. Wait for fresh approval of this version.";
        String effective=stripNoChangesLead(words);
        var reviewed=REVIEWED.matcher(words.trim());
        boolean reviewedCommand=reviewed.find() && explicitIssue(words.trim().substring(reviewed.end()).replaceFirst("^[ ,.!।]+",""));
        if (draft.isEmpty() || speechId<=Math.max(editedAt,pickedAt) || STOP.matcher(effective).find() || questionOrRefusal(words)
                || (!explicitIssue(words) && !reviewedCommand))
            return "Ask for explicit approval of this version. Say final, done, save or send.";
        return "";
    }
    String requestApproval(JSONObject args) {
        String error=approvalError(args);
        if (!error.isEmpty()) return error;
        approve(sendRequest(words));
        return "";
    }
    String authorizeSignature(JSONObject args) {
        String error=check(args);
        if (!error.isEmpty()) return error;
        if (!approved() || approvedAt>=speechId) return "Ask for a separate answer to the signature question.";
        Boolean answer=signatureAnswer(words);
        if (answer==null || !(answer?"yes":"no").equals(args.optString("sign")))
            return "Signature choice unclear. Ask for a spoken yes or no, or 'save without a signature'.";
        return "";
    }
    private static final Pattern REFERENCE_WORDS=Pattern.compile(
            "संदर्भ|क्रमांक|जावक|रेफरन्स|रेफ़रेंस|नंबर|\\b(ref(?:erence)?|outward|serial|number)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CLEAR_REFERENCE=Pattern.compile(
            "काढा|काढून|हटा|हटाओ|हटा दो|नको|नाही|नहीं|\\b(remove|clear|delete|omit|none|no)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SET_REFERENCE=Pattern.compile(
            "लिहा|लावा|टाका|ठेवा|करा|द्या|लिखो|लगाओ|रखो|कर दो|\\b(set|add|use|put|change|make|write)\\b",
            Pattern.CASE_INSENSITIVE);
    static boolean explicitReferenceRequest(String words) {
        if (words==null || words.trim().isEmpty() || !REFERENCE_WORDS.matcher(words).find()) return false;
        if (words.contains("?") || words.matches("(?i).*(काय|किती|क्या|\\b(what|which|is it|was it)\\b).*$")) return false;
        return CLEAR_REFERENCE.matcher(words).find() || SET_REFERENCE.matcher(words).find() && !questionOrRefusal(words);
    }
    String setReference(JSONObject args) {
        String error=check(args);
        if (!error.isEmpty()) return error;
        if (approved()) return "The current draft was approved. Wait for a new correction before changing the reference number.";
        if (!explicitReferenceRequest(words))
            return "Only set a reference number when the caller explicitly asks for one and specifies its exact value.";
        String clean=args.optString("value","").trim()
                .replaceFirst("(?i)^(?:संदर्भ\\s*क्रमांक|संदर्भ|जावक\\s*क्रमांक|जावक|ref(?:erence)?\\s*(?:no\\.?|number)?)\\s*[:：\\-]?\\s*","")
                .trim();
        if (clean.length()>60 || clean.matches("(?s).*\\p{Cntrl}.*"))
            return "Reference number must be a single short line (up to 60 characters).";
        if (clean.matches("(?i)^digital\\s*/?\\s*\\d+$") && !words.matches("(?is).*(digital|डिजिटल).*"))
            return "Do not add Digital/N by default. Only set the exact reference value requested by the caller.";
        if (clean.isEmpty() && !CLEAR_REFERENCE.matcher(words).find()) return "The caller did not ask to clear the reference.";
        if (!clean.isEmpty() && !Pattern.compile("(?<![\\p{L}\\p{N}])"+Pattern.quote(NoticeChecks.normal(clean))
                        +"(?![\\p{L}\\p{N}])").matcher(NoticeChecks.normal(words)).find())
            return "The exact reference value is not clear in the caller's speech. Ask them to repeat it.";
        synchronized (SecretaryStore.class) {
            if (!stored.equals(SecretaryStore.draftVersion(context)) || !SecretaryStore.draftReference(context,clean))
                return "Could not save reference number.";
            stored=SecretaryStore.draftVersion(context);
        }
        reference=clean;
        revision++;
        revoke();
        return "";
    }
    void saved() {
        stored=SecretaryStore.draftVersion(context);
        revoke();
        consumedEditPermit=editPermit;
        offlineReviewRevision=reviewedByVoice=-1;
        previous.clear();
        checks=new NoticeChecks();
        priorChecks.clear();
        revision++;
        reviewAt=-1;
        photoAt=-1;
        editedAt=speechId;
        draft=""; choice=""; photo=""; reference="";
    }
    JSONObject history(String query) {
        String q=query.trim().toLowerCase(Locale.ROOT);
        var serial=DIGITAL_SERIAL.matcher(NoticeChecks.normal(q));
        if (serial.matches()) q="digital/"+serial.group(1);
        int last=SecretaryStore.last(context);
        if (q.equals("latest") && last>0) q="digital/"+last;
        if (q.matches("digital/\\d{1,8}")) {
            int n=Integer.parseInt(q.substring(8));
            if (SecretaryStore.exists(context,n)) {
                JSONObject record=SecretaryStore.record(context,n);
                if (!record.has("text")) return obj("error","Protected notice unavailable");
                if (retrievedNumber!=n || retrievedAt<speechId-1) {
                    retrievedNumber=n;
                    retrievedAt=speechId;
                }
                return obj("number",n,"date",record.optString("date"),"signed",record.optBoolean("signed"),
                        "text",record.optString("text"),"reference",record.optString("reference"));
            }
        }
        JSONArray found=new JSONArray();
        for (int n:SecretaryStore.numbers(context)) {
            if (found.length()>=20) break;
            JSONObject record=SecretaryStore.record(context,n);
            if (!record.has("text")) continue;
            String body=record.optString("text"),date=record.optString("date"),ref=record.optString("reference");
            if (q.isEmpty() || body.toLowerCase(Locale.ROOT).contains(q) || date.contains(q)
                    || !ref.isEmpty() && NoticeChecks.normal(ref).contains(NoticeChecks.normal(q)))
                found.put(obj("number",n,"date",date,"signed",record.optBoolean("signed"),"reference",ref,
                        "excerpt",body.substring(0,Math.min(140,body.length()))));
        }
        return obj("matches",found,"instruction","Read the chosen Digital/N for the full document.");
    }
    boolean canResend(int n) {
        if (speechId<=pickedAt || n!=retrievedNumber || !sendRequest(words) || !SecretaryStore.pdf(context,n).isFile()) return false;
        if (shareLatest(words)) return n==SecretaryStore.last(context);
        String command=NoticeChecks.normal(stripNoChangesLead(words));
        var serial=DIGITAL_SERIAL.matcher(command);
        if (serial.find()) return Integer.parseInt(serial.group(1))==n
                && directDelivery(command.substring(0,serial.start())+command.substring(serial.end()));
        boolean selectingSaved=command.matches("(?is).*(ती जुनी (?:नोटीस|सूचना)|वह पुरानी (?:नोटिस|सूचना)|that (?:saved|old) (?:notice|pdf)).*");
        if (selectingSaved) command=command.replaceFirst("(?i)ती जुनी (?:नोटीस|सूचना)|वह पुरानी (?:नोटिस|सूचना)|that (?:saved|old) (?:notice|pdf)","");
        return speechId==retrievedAt+1 && (draft.isEmpty() || selectingSaved) && directDelivery(command);
    }
}
