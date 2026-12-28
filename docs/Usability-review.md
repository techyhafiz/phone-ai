# Phone AI 1.1.1 usability review

## Inferred intent

- The primary user is a housing society secretary who prefers speaking basic everyday Marathi or Hindi and may find a full print layout hard to read on a phone.
- The primary action is to dictate a notice, check the few details that matter, then decide whether to sign it and open WhatsApp.
- The most serious mistakes would be issuing a notice with a wrong meeting time, signing without consent or accidentally calling a telephone number.

## Issues

| # | Severity | Issue | Why it matters | Fix |
|---|---|---|---|---|
| 1 | P0 | A synthetic Marathi recording that said four was transcribed as twelve. | A wrong time can send residents to the meeting hours early. | The prompt now asks for an explicit date, time and venue readback and requires clarification on conflict. The user still needs to verify these details. |
| 2 | P0 | Questions such as “पाठवली का” can contain send verbs without a question mark. Pending approval also survived briefly after a dropped transcript connection. | A status check or a late transcript could be taken as authorization. | The app now rejects more question and refusal phrases and invalidates approval immediately when transcription drops or another request intervenes. |
| 3 | P1 | Reducing the controls to 25% can clip actions on short displays. The original Secretary screen felt unfamiliar. | The caller needs familiar controls and reliable access to End call. | Match the normal phone screen with Mute, लिहा and Speaker and its red hang-up button. Keep contextual actions with the relevant content. In landscape, put End call beside the controls. |
| 4 | P1 | The signature panel dominated Manage after setup. Its removal also exposed an empty history page. | A returning user could see the saved signature unnecessarily or have no obvious way to start a notice. | Hide the whole card after saving, put Change signature in ⋮ and offer Call Secretary or Continue draft when history is empty. |
| 5 | P1 | OCR can take longer than the spoken estimate and previously had no stop control. | The secretary may think the call is frozen or hang up. | Display time elapsed, show a longer-wait message at 60 seconds and keep Cancel available. Cancel also stops retries. |
| 6 | P1 | The microphone denial screen left inactive controls visible. | The user could not tell how to recover. | Replace those controls with Close and App settings. Other recoverable connection failures offer a manual retry. |
| 7 | P2 | Duplex streams PCM during pauses. | The screen could say Speaking while the caller is waiting to talk. | Use the energy of actual playback samples to drive the status and delay the sharing handoff only for audible output. |
| 8 | P2 | The Gemini key could be removed with one tap. | The next call would fail until the key was reentered. | Ask for confirmation and clarify that signature and history are retained. |
| 9 | P1 | A short handwritten name originally required a separate submission tap and the confirmation preview could look blank. | A caller may think the app is waiting for more speech or accept a misspelling. | Start a three-second countdown on finger lift, reset it on a new stroke and display the result in large Marathi text with a retry option. |
| 10 | P1 | Handwriting blocked a later request for another screen. | The secretary may change their mind and want to show paper instead. | A camera, choice or reading request closes the pad and cancels recognition. Undo can restore erased strokes and even a full reset while the pad is open. |

## Top 3 to fix first

### 1. Verify meeting details

In `SecretaryPrompt.system`, ask the assistant to compare the sound with the independent finalized transcript. Read the date, time including morning or evening, and place in one sentence. When two interpretations remain plausible, use `choose` and show the alternatives as separate large buttons. The “दोन्ही नाहीत” button lets the caller reject both. A tap identifies only the disputed detail. The app requires a review step and fresh approval for detected critical details. The model handles the spoken readback. Check the actual text before issuing a notice, especially after a spoken correction.

### 2. Separate a status check from consent

`NoticeSession.questionOrRefusal` rejects common Marathi, Hindi and English status questions and refusals. `requestApproval` requires the current draft and fresh finalized speech. A separate answer to the signature question is checked by `authorizeSignature`. Secretary asks aloud whether to sign or save unsigned. The caller answers by voice. If no signature exists, the secretary can keep the draft and set one up in Manage. The app opens a share screen and leaves recipient selection to the user.

### 3. Preserve one-handed controls

`SecretaryActivity` reserves three quarters of the usable call height for the camera, handwriting, reading and verification. The other quarter keeps the fixed call controls. The middle अ icon opens a blank handwriting pad. A handwritten name always goes through a spelling check. Test grip and thumb reach on the intended handset, especially when the Android system navigation bar and large text are enabled.

## What's working

- The bot is the first favorite and can be called without contact access. Its Recents entry has no phone number.
- The large choice buttons and the separate neither option allow correction even when pronunciation is ambiguous.
- On wide displays the two alternatives sit side by side so both choices remain fully visible.
- Numbered reading lines, a seven-second highlight and undo keep corrections easy to locate.
- New notices use the supplied red Ganesha letterhead. Existing PDFs retain their original content and serial.
- Signature editing is separate from authorizing a signature on a specific notice.
