package hafiz.secretary.phone;

import java.util.UUID;

/** Authority to act is scoped to this call, turn, document and input phase. */
final class ConversationTurn {
    enum Phase { LISTENING, READING, CAMERA, CHOICE, SIGNATURE, NAME, REVIEW, EDIT }
    record State(int speech,int revision,Phase phase) {}
    private final String call=UUID.randomUUID().toString().substring(0,12);
    private State issued;
    private String token="";
    private long sequence;
    void revoke() { issued=null; token=""; }
    String issue(State state,boolean hasInput) {
        if (!hasInput || state.phase==Phase.LISTENING) { revoke(); return ""; }
        if (!state.equals(issued)) {
            issued=state;
            token=call+"-"+(++sequence);
        }
        return token;
    }
    boolean accepts(String candidate,State now) {
        return issued!=null && issued.equals(now) && token.equals(candidate)
                && switch(now.phase) {
                    case LISTENING, READING, CAMERA, CHOICE -> false;
                    default -> true;
                };
    }
}
