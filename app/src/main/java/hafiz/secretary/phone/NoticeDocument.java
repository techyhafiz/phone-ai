package hafiz.secretary.phone;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.*;

/** Immutable view of the exact printable text. Offsets always belong to one revision. */
final class NoticeDocument {
    record Paragraph(int number,int start,int end) {}
    record Slot(NoticeDetail.Field field,int start,int end,String value) {}
    private static final Pattern SUBJECT=Pattern.compile("(?im)^\\s*(?:विषय|subject)\\s*[:：-]\\s*([^\\n]+)");
    final String text,subject;
    final int revision;
    final List<Paragraph> paragraphs;
    final List<Slot> slots;
    final Map<String,List<String>> facts;

    NoticeDocument(String text,int revision) {
        this.text=text;
        this.revision=revision;
        List<Paragraph> lines=new ArrayList<>();
        for (int pos=0;pos<text.length();) {
            int end=text.indexOf('\n',pos);
            if (end<0) end=text.length();
            lines.add(new Paragraph(lines.size()+1,pos,end));
            pos=end+1;
        }
        paragraphs=Collections.unmodifiableList(lines);
        Matcher heading=SUBJECT.matcher(text);
        subject=heading.find()?heading.group(1).trim():"";
        List<Slot> fields=new ArrayList<>();
        for (var field:NoticeDetail.Field.values()) {
            Matcher m=field.slot.matcher(text);
            while (m.find()) fields.add(new Slot(field,m.start(2),m.end(2),m.group(2).trim()));
        }
        slots=Collections.unmodifiableList(fields);
        Map<String,List<String>> values=NoticeChecks.facts(text);
        values.replaceAll((k,v)->Collections.unmodifiableList(v));
        facts=Collections.unmodifiableMap(values);
    }
    JSONObject context() {
        JSONArray fields=new JSONArray();
        for (Slot s:slots) if (fields.length()<24)
            fields.put(SecretaryPrompt.obj("role",s.field.name(),"value",s.value));
        return SecretaryPrompt.obj("subject",subject,"paragraph_count",paragraphs.size(),
                "fields",fields,"dates",new JSONArray(facts.getOrDefault("date",Collections.emptyList())),
                "times",new JSONArray(facts.getOrDefault("time",Collections.emptyList())));
    }
    record Patch(int revision,int start,String old,String replacement) {
        String apply(NoticeDocument current) {
            if (revision!=current.revision || start<0 || !current.text.startsWith(old,start)) return null;
            return current.text.substring(0,start)+replacement+current.text.substring(start+old.length());
        }
    }
    Patch unique(String old,String replacement) {
        int pos=text.indexOf(old);
        if (old.isEmpty() || pos<0 || text.lastIndexOf(old)!=pos) return null;
        return new Patch(revision,pos,old,replacement);
    }
    // An unrelated edit cannot remove a role, move its value to a different
    // role or restore an earlier value even if it appears elsewhere on the page.
    String validateFields(NoticeDocument after,String words,NoticeDetail.Field requested,boolean rewrite) {
        if (slots.isEmpty() || text.equals(after.text)) return "";
        String spoken=NoticeChecks.normal(words);
        for (NoticeDetail.Field field:NoticeDetail.Field.values()) {
            List<String> was=values(field),now=after.values(field);
            if (was.isEmpty() || was.equals(now)) continue;
            if (requested==field || requested==NoticeDetail.Field.NAME && field.key.equals("name")
                    && slots.stream().filter(s->s.field.key.equals("name")).count()==1) continue;
            boolean mentioned=switch(field) {
                case CONTACT -> spoken.matches("(?s).*(संपर्क|contact).*");
                case COORDINATOR -> spoken.matches("(?s).*(समन्वयक|संयोजक|coordinator).*");
                case VENUE -> spoken.matches("(?s).*(स्थळ|ठिकाण|स्थान|जगह|venue|location).*");
                case NAME -> spoken.matches("(?s).*(नाव|नाम|name).*");
            };
            List<String> missing=new ArrayList<>(was),added=new ArrayList<>(now);
            for (String value:was) if (added.remove(value)) missing.remove(value);
            if (missing.isEmpty() && added.isEmpty() && rewrite) continue;
            if (missing.isEmpty() && !added.isEmpty() && !mentioned && requested==null)
                return "Do not add a second "+field+" without a specific request.";
            if (missing.isEmpty()) continue;
            if (!mentioned && missing.stream().anyMatch(v->!spoken.contains(NoticeChecks.normal(v))))
                return "Preserve the existing "+field+" field. Change only the caller's requested passage.";
            if (!added.isEmpty() && added.stream().anyMatch(v->!spoken.contains(NoticeChecks.normal(v))))
                return "Ask for the new "+field+" value before replacing it.";
        }
        return "";
    }
    private List<String> values(NoticeDetail.Field field) {
        List<String> found=new ArrayList<>();
        for (Slot slot:slots) if (slot.field==field) found.add(slot.value);
        return found;
    }
}
