package hafiz.secretary.phone;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class Numbers {
    private Numbers() {}
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

    static final String[] KEYS = {"1","2","3","4","5","6","7","8","9","*","0","#"};
    static final String[] LETTERS = {"","ABC","DEF","GHI","JKL","MNO","PQRS","TUV","WXYZ","","+",""};

    // Never silently dial a truncated number or coerce arbitrary intent text to a number.
    static String clean(String input) {
        if (input == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            int digit = Character.digit(c, 10);
            if (digit >= 0) out.append(digit);
            else if (c == '+' && out.length() == 0 || "*#".indexOf(c) >= 0) out.append(c);
            else if ((c == ',' || c == ';') && out.length() > 0) out.append(c);
            else if ("()-.\u2010\u2011".indexOf(c) < 0 && !Character.isSpaceChar(c)) return "";
        }
        return out.length() <= 128 ? out.toString() : "";
    }

    static boolean callable(String number) {
        if (number == null || number.isEmpty() || !number.equals(clean(number))) return false;
        for (int i = 0; i < number.length(); i++) {
            char c = number.charAt(i);
            if (c == ',' || c == ';') return false;
            if ((c >= '0' && c <= '9') || c == '*' || c == '#') return true;
        }
        return false;
    }

    static String fold(String s) {
        if (s == null || s.isEmpty()) return "";
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 128) { ascii = false; break; }
        }
        if (ascii) return s.toLowerCase(Locale.ROOT);
        return COMBINING_MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("")
                .toLowerCase(Locale.ROOT);
    }

    static String t9(String name) {
        return t9FromFolded(fold(name));
    }

    static String t9FromFolded(String folded) {
        if (folded == null || folded.isEmpty()) return "";
        StringBuilder out = new StringBuilder(folded.length());
        for (int i = 0; i < folded.length(); i++) {
            char c = folded.charAt(i);
            if (c >= 'a' && c <= 'z') out.append("22233344455566677778889999".charAt(c - 'a'));
            else if (c >= 'A' && c <= 'Z') out.append("22233344455566677778889999".charAt(c - 'A'));
        }
        return out.toString();
    }

    static boolean match(String foldedName, String t9, String number, String query, String digits) {
        return foldedName.contains(query) || !digits.isEmpty() &&
                (number.contains(digits) || t9.startsWith(digits));
    }
}
