package hafiz.secretary.phone;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Localized screen copy. All speech comes from the connected Gemini model. */
final class SigningGuide {
    enum Cue {
        INCOMING("फोन आलाय. कॉल झाल्यावर नोटीस पुढे करूया.","आपका फ़ोन आया है। कॉल के बाद नोटिस पूरा करेंगे।",
                "You have a call. We can continue the notice afterwards."),
        TITLE("नोटिशीवर सही करा","नोटिस पर हस्ताक्षर करें","Sign this notice"),
        CHECK("फोनवर बोट लावा किंवा स्क्रीन लॉक वापरा. पिन बोलून सांगू नका.",
                "फ़ोन पर उंगली लगाइए या स्क्रीन लॉक इस्तेमाल कीजिए। पिन बोलकर मत बताइए।",
                "Use your fingerprint or screen lock on the phone. Keep your PIN private."),
        HELP("मी इथेच आहे. पुन्हा बोट लावा किंवा फोनचा स्क्रीन लॉक वापरा.",
                "मैं यहीं हूँ। फिर से उंगली लगाइए या स्क्रीन लॉक इस्तेमाल कीजिए।",
                "I'm here. Try your fingerprint again or use the phone's screen lock."),
        NO_LOCK("फोनच्या सेटिंगमध्ये स्क्रीन लॉक लावा. मसुदा ठेवला आहे.",
                "फ़ोन की सेटिंग में स्क्रीन लॉक लगाइए। मसौदा रखा है।",
                "Set up a screen lock in phone settings. Your draft is safe."),
        UNAVAILABLE("फोनची खात्री करता आली नाही. मसुदा ठेवला आहे.",
                "फ़ोन की जाँच पूरी नहीं हुई। मसौदा रखा है।",
                "Phone verification could not finish. Your draft is safe."),
        STOPPED("सही लावलेली नाही. मसुदा ठेवला आहे. पुन्हा प्रयत्न करायचा का?",
                "हस्ताक्षर नहीं हुए। मसौदा रखा है। फिर से कोशिश करें?",
                "Nothing was signed. Your draft is safe. Would you like to try again?"),
        ASK_SIGN("सही लावायची आहे का?","क्या हस्ताक्षर लगाएँ?","Sign this notice?"),
        NO_SIGN("सही सेव्ह केलेली नाही","हस्ताक्षर सेव नहीं हैं","No signature saved"),
        VERIFY_DETAIL("सहीसाठी फोनची खात्री करा","हस्ताक्षर के लिए फ़ोन की जाँच करें","Verify on your phone to sign"),
        VERIFY_STATUS("सहीसाठी खात्री करा","फ़ोन की जाँच करें","Verify to sign"),
        CANCEL("रद्द करा","रद्द करें","Cancel"),
        VIEW_DRAFT("मसुदा पहा","मसौदा देखें","View draft"),
        SAVED_NOTICE("नोटीस सेव्ह झाली","नोटिस सेव हो गई","Notice saved"),
        OPEN_PDF("PDF उघडा","PDF खोलें","Open PDF"),
        NEW_NOTICE("नवीन नोटीस","नई नोटिस","New notice"),
        DRAFT_SAVED("मसुदा · जतन केला आहे","मसौदा · सेव किया गया","Draft · Saved"),
        PAUSE_CALL("थोडा वेळ थांबूया.","थोड़ी देर रुकते हैं।","Paused for a moment."),
        READING_PHOTO("फोटो वाचत आहे…\nसाधारण एक मिनिट लागेल.","फ़ोटो पढ़ रहे हैं…\nलगभग एक मिनट लगेगा।","Reading photo…\nAbout one minute."),
        PHOTO_DELAYED("फोटो वाचायला थोडा जास्त वेळ लागतोय.\nतुम्ही बोलू शकता.","फ़ोटो पढ़ने में थोड़ा ज़्यादा समय लग रहा है।\nआप बोल सकते हैं।","Reading is taking longer.\nYou can keep talking."),
        PHOTO_FAILED("फोटो वाचता आला नाही","फ़ोटो पढ़ा नहीं जा सका","Could not read photo"),
        MOVE_AWAY("फोन कानापासून दूर करा","फ़ोन कान से दूर करें","Move phone away from ear"),
        CHECKING("तपशील तपासत आहे…","विवरण जाँच रहे हैं…","Checking details…"),
        CHECK_DRAFT("मसुदा तपासा","मसौदा जाँचें","Check draft"),
        CHECK_EDIT("बदल तपासा","बदलाव जाँचें","Check change"),
        CHECK_DETAILS("तपशील तपासा","विवरण जाँचें","Review details"),
        PICK_OPTION("योग्य पर्याय निवडा","सही विकल्प चुनें","Choose the right option"),
        NEITHER("दोन्ही नाहीत","दोनों नहीं","Neither"),
        CANCEL_SHARE("थांबा  ·  Cancel","रुकिए  ·  Cancel","Stop  ·  Cancel");
        final String mr,hi,en;
        Cue(String mr,String hi,String en) { this.mr=mr; this.hi=hi; this.en=en; }
        String text(String language) {
            return "hi".equals(language) ? hi : "en".equals(language) ? en : mr;
        }
    }

    private static final Pattern SPEAK_HI=Pattern.compile("(?is)हिंदी\\s*(?:में|मे)\\s*(?:समझा|बोल|बात)|speak\\s+hindi|in\\s+hindi");
    private static final Pattern SPEAK_MR=Pattern.compile("(?is)मराठी(?:त|\\s*में)\\s*(?:सांगा|बोला|समजा)|speak\\s+marathi|in\\s+marathi");
    private static final Pattern SPEAK_EN=Pattern.compile("(?is)speak\\s+english|in\\s+english");
    private static final Pattern HINDI=Pattern.compile(
            "हिंदी|बताइ[एय]|बताओ|मुझे|मेरा|मेरी|मैं|आपका|कीजिए|कीजिये|कर\\s*दो|कर\\s*दीजिए|करो|हैं|है|हूँ|के\\s*लिए|भेजो|भेज\\s*दो|भेज\\s*दीजिए|"
            +"बनाओ|बनाइए|लिखो|लिखिए|दिखाओ|दिखाइए|बदलो|बदल\\s*दो|बदलिए|नहीं|नही|हाँ|हां|क्या|कब|कहाँ|कितने|बजे|सुबह|दोपहर|शाम|मत|बोलो|बोलिए|"
            +"सुनो|सुनिए|ठीक\\s*है|हो\\s*गया|रुकिए|रुको|पढ़ो|पढ़िए|की\\s*जगह|मसौदा|सेव\\s*कर|लगा\\s*दो|लगा\\s*दीजिए|लगाओ|बिना\\s*सही|\\bhindi\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MARATHI=Pattern.compile(
            "मराठी|मराठीत|मला|माझं|माझा|माझी|तुम्ही|तुम्हाला|आपण|आहेत|आहे|होतं|होता|होती|करा|करून|पाठवा|पाठवून|नकोय|नको|नाहीत|नाही|होय|"
            +"झालंय|झालं|झाले|काय|कधी|कुठे|किती|वाजता|सकाळी|दुपारी|सायंकाळी|संध्याकाळी|रात्री|उद्या|परवा|नका|सांगा|बोला|लिहा|दाखवा|वाचा|बदला|"
            +"ऐवजी|च्या\\s*जागी|ठेवा|घ्या|द्या|ठीक\\s*आहे|बरोबर\\s*आहे|थांबा|मसुदा|सेव्ह\\s*कर|लावा|लावून|सहीशिवाय|\\bmarathi\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DEVANAGARI=Pattern.compile("[\\u0900-\\u097F]");
    private static final Pattern ENGLISH_WORDS=Pattern.compile("\\b[a-zA-Z]{2,}\\b");

    private String language="mr";
    void language(String code) { language="en".equals(code) || "hi".equals(code) ? code : "mr"; }
    String language() { return language; }
    String languageName() { return "hi".equals(language) ? "Hindi" : "en".equals(language) ? "English" : "Marathi"; }
    String text(Cue cue) { return cue.text(language); }
    private static int count(Pattern p,String text) {
        int total=0;
        Matcher m=p.matcher(text);
        while (m.find()) total++;
        return total;
    }
    void heard(String words) {
        if (words==null || words.trim().isEmpty()) return;
        if (SPEAK_HI.matcher(words).find()) { language="hi"; return; }
        if (SPEAK_MR.matcher(words).find()) { language="mr"; return; }
        if (SPEAK_EN.matcher(words).find()) { language="en"; return; }
        int hi=count(HINDI,words), mr=count(MARATHI,words);
        if (hi>mr) language="hi";
        else if (mr>hi) language="mr";
        else if (hi==0 && mr==0 && !DEVANAGARI.matcher(words).find() && count(ENGLISH_WORDS,words)>=3) language="en";
    }
}
