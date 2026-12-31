package hafiz.secretary.phone;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Localized screen copy. All speech comes from the connected Gemini model. */
final class SigningGuide {
    enum Cue {
        INCOMING("फोन आलाय. कॉल झाल्यावर नोटीस पुढे करूया.","आपका फ़ोन आया है। कॉल के बाद नोटिस पूरा करेंगे।",
                "You have a call. We can continue the notice afterwards."),
        ASK_SIGN("सही लावायची आहे का?","क्या हस्ताक्षर लगाएँ?","Sign this notice?"),
        NO_SIGN("सही सेव्ह केलेली नाही","हस्ताक्षर सेव नहीं हैं","No signature saved"),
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
        EDIT_APPLIED("बदल केला","बदलाव कर दिया","Change applied"),
        CHECK_DETAILS("तपशील तपासा","विवरण जाँचें","Review details"),
        PICK_OPTION("योग्य पर्याय निवडा","सही विकल्प चुनें","Choose the right option"),
        CHECK_NAME("हे नाव बरोबर आहे का?","क्या ये नाम सही है?","Is this name correct?"),
        WRONG_NAME("वेगळं नाव","दूसरा नाम","Different name"),
        NEITHER("दोन्ही नाहीत","दोनों नहीं","Neither"),
        CANCEL_SHARE("थांबा  ·  Cancel","रुकिए  ·  Cancel","Stop  ·  Cancel");
        final String mr,hi,en;
        Cue(String mr,String hi,String en) { this.mr=mr; this.hi=hi; this.en=en; }
        String text(String language) {
            return "hi".equals(language) ? hi : "en".equals(language) ? en : mr;
        }
    }

    private static final Pattern SPEAK_HI=speechRequest("हिंदी|हिन्दी|hindi");
    private static final Pattern SPEAK_MR=speechRequest("मराठीत|मराठी|marathi");
    private static final Pattern SPEAK_EN=speechRequest("इंग्रजीत|इंग्रजी|इंग्लिश|english");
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
    private boolean explicit;
    String language() { return language; }
    boolean explicit() { return explicit; }
    String languageName() { return "hi".equals(language) ? "Hindi" : "en".equals(language) ? "English" : "Marathi"; }
    String text(Cue cue) { return cue.text(language); }
    private static int count(Pattern p,String text) {
        int total=0;
        Matcher m=p.matcher(text);
        while (m.find()) total++;
        return total;
    }
    private record LanguageRequest(String language, int start, int end) {}
    private static Pattern speechRequest(String aliases) {
        String language="(?:"+aliases+")";
        String englishAction="(?:(?:speak|talk|reply|respond|answer|explain)(?:\\s+to me)?(?:\\s+in)?|switch to|tell me in)";
        String localAction="(?:बोलिए|बोलिये|बोलो|बोला|बोल|सांगा|समझाइए|समझाओ|समझा|बताओ|बताइए|बात करें|बात करो|bolo|boliye)";
        return Pattern.compile("(?<![\\p{L}\\p{M}])(?:"+englishAction+"\\s+"+language
                +"|"+language+"(?:\\s*(?:मध्ये|मधे|में|मे|mein|me|madhe))?\\s+"+localAction
                +")(?![\\p{L}\\p{M}])",Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
    private static LanguageRequest request(Pattern pattern,String language,String words,LanguageRequest previous) {
        Matcher matcher=pattern.matcher(words);
        while (matcher.find()) {
            if (previous!=null && matcher.start()<previous.start()) continue;
            if (words.substring(0,matcher.start()).matches("(?is).*(?:\\bdon't|\\bdont|\\bdo not|\\bnever|मत)\\s*$")
                    || words.substring(matcher.end()).matches("(?is)^\\s*(?:नका|मत|नको)(?:\\b|[.!।]).*")) continue;
            previous=new LanguageRequest(language,matcher.start(),matcher.end());
        }
        return previous;
    }
    private static LanguageRequest request(String words) {
        if (words==null || words.trim().isEmpty() || SpokenEdit.from(words)!=null) return null;
        LanguageRequest found=request(SPEAK_HI,"hi",words,null);
        found=request(SPEAK_MR,"mr",words,found);
        return request(SPEAK_EN,"en",words,found);
    }
    static boolean requestsLanguage(String words) { return request(words)!=null; }
    static boolean languageOnly(String words) {
        LanguageRequest found=request(words);
        if (found==null) return false;
        return words.substring(0,found.start()).matches("(?is)[\\s,.!?।]*(?:(?:please|can you|could you|can we|आता|अब|कृपया|मला|मुझसे)\\s+)*")
                && words.substring(found.end()).matches("(?is)(?:\\s+(?:please|now|only|from now on|आता|अब|फक्त|साहेब|जी|ना))*[\\s,.!?।]*");
    }
    boolean heard(String words) {
        if (words==null || words.trim().isEmpty()) return false;
        LanguageRequest selected=request(words);
        if (selected!=null) {
            language=selected.language();
            explicit=true;
            return true;
        }
        if (explicit) return false;
        String before=language;
        int hi=count(HINDI,words), mr=count(MARATHI,words);
        if (hi>mr) language="hi";
        else if (mr>hi) language="mr";
        else if (hi==0 && mr==0 && !DEVANAGARI.matcher(words).find() && count(ENGLISH_WORDS,words)>=3) language="en";
        return !before.equals(language);
    }
}
