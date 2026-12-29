# Phone AI preview checks

See the [1.1.5 stabilization report](Stabilization.md) for the earlier reliability checks.

## Version 1.1.8

- An unanswered connection attempt times out after 12 seconds. Startup and reconnection each share a 38-second limit across the voice and transcription attempts. When the limit expires, the app ends the call, keeps the draft and offers a retry.
- During reconnection, the app sends silence to the healthy connection. Microphone audio resumes when voice and transcription are both ready. Tool requests that arrive during this gap get a response asking Gemini to wait for fresh caller speech. Replaying those requests after recovery leaves the draft intact.
- Audio write failures apply to the socket that encountered them. A busy voice connection leaves Transcribe running when neither socket received the frame. If only Transcribe got the frame, the app discards that partial transcription by replacing the affected connection.
- All 130 offline tests passed. Simulated failures exercised the connection deadline, audio recovery, tool requests during disconnection and a late write error from a retired connection.
- A handset run opened one live connection per model. Both reached setup readiness. The run stopped during speech replay before the simulated interruption, so live draft resumption remains unverified.

## Version 1.1.7

- The live probe opened one WebSocket for Gemini Live Duplex 1 and one for Gemini Transcribe Live 1. Both accepted the app's setup format and stayed open for 131 seconds with zero reconnects. The probe sent 1,290 and 1,300 audio frames, respectively. Transcribe returned four final segments, including the change from 4 PM to 5 PM. Duplex returned audio and made three tool requests, including a draft edit. Tool results were simulated.
- The earlier Duplex rejection could not be reproduced. Its exact reason was lost when the earlier probe reported the service code as unclassified.
- The app now handles a failed Duplex status immediately and retains the live Transcribe connection while switching voice models. It records whether failures happen during setup or during the call and classifies recognized service errors.
- Hang-up sends a cancellation to Google before closing the Duplex socket. The app gives the queued cancellation a bounded window to reach the service, including when the caller hangs up during setup. [Google Live Interactions session lifecycle](https://aistudio.google.com/docs/live-api/live-interactions#client-events)
- All 126 local tests passed, including failed setup, quota fallback, stale acknowledgements and hang-up during setup. Lint reported zero errors and 14 warnings. The 1.1.7 preview APK uses the same signing certificate as 1.1.6.

## Version 1.1.6

Signing uses one spoken yes-or-no answer after draft approval.

All 124 local tests passed. They cover signed PDFs on phones with and without a screen lock, saving without a signature, cancellation, duplicate replies, and save-only and share requests.

Three checks passed on the connected Android phone. Android opened an exported multi-page PDF, rendered a signed letterhead, and read the encrypted original through the app's read-only sharing URI. This run checked the URI without launching a recipient app. The temporary preview and test runner were removed after the checks.

## Version 1.1.4

All 93 local tests passed. They cover repeated edits, unsolicited undo, spoken save and signature decisions with no model tool call, and an encrypted PDF left unindexed by an interrupted save. The APK contains the double-ring audio. The Android device test package compiled. Phone checks still need to confirm actual ringback playback, the biometric and screen-lock fallback, the saved notice appearing in Manage, and the WhatsApp handoff.

## Version 1.1.3 voice controls

All 90 local tests passed. The regression suite checks that the draft, signature question and pending WhatsApp screens leave approval to speech. It checks that a save-only utterance cannot open WhatsApp and that an online review outage requires a fresh spoken review.

## Version 1.1.2 checks

89 local tests passed with zero failures and zero skips. Android lint reported zero errors and 10 warnings. The Android device test APK includes a sample PDF save, read-only sharing URI and PDF verification check.

- Local regression coverage includes 264 Marathi clock-correction combinations, a correction arriving during an old readback, edits to the wrong field, two different meeting times, a late background review, and direct Save and WhatsApp actions.
- Flash-Lite accepted the corrected 5 PM notice and rejected both versions that incorrectly retained 4 PM. The three HTTP reviews took 1.30, 1.92 and 2.24 seconds.
- The live attempt opened one Transcribe socket and one Duplex socket. Transcribe accepted setup. Duplex returned an error at session creation, before audio. There was no reconnect. The endpoint error reason was unavailable from the recorded output.
- A physical Android test still needs to check ringback audibility, native PDF rendering and handoff to an installed WhatsApp app.
- Draft tests cover starting fresh, restoring the previous text and unresolved correction, switching back without assigning a serial, and copying an issued PDF into a fresh draft without changing the original.

## Phone checks for signing

The preview APK and Android device tests were compiled. Device-specific checks still require an Android handset.

- The source tests cover legacy signature migration, unreadable encrypted data, deletion, and signing by voice on phones with and without a secure lock.
- On a test phone, approve a sample draft and answer the signature question by voice. Check both the signed and unsigned PDFs. Try cancelling with “थांबा” to confirm the draft and serial are preserved.
- Check the short signing question in Marathi and Hindi. Try an interruption and a second notice to confirm that each export requires its own spoken answer.
- Upgrade a test installation containing a sample signature. Verify migration, deletion with Cancel and Delete, reappearance of Draw signature, and preservation of existing PDFs and badges.

## Previous successful live session

A single 170-second Gemini Live Duplex 1 connection and one Gemini Transcribe Live 1 connection handled 837 audio frames each, two simulated interruptions, synthetic Marathi, Hindi and English speech and four types of app event cards. Both sockets survived without reconnection. Transcribe returned 65 interim and eight final events. Duplex requested five tool calls. Tool responses were simulated to protect real notices. No PDF was issued, signed or sent.

- Both simulated incoming calls produced “फोन आलाय. कॉल झाल्यावर नोटीस पुढे करूया.” After 30 and 12 seconds of synthetic silence the resume messages prompted Gemini to ask whether to continue. The service also returned spoken Marathi fingerprint guidance and acknowledged cancellation. The request to show two names resulted in a delayed tool call.
- Greeting followed the first spoken hello. The model was silent during the initial three seconds. The mixed-language speech produced some unwanted filler. One Marathi transcript lost the correct time. Transcribe heard the Hindi correction to five, but the simulated draft still contained four. Gemini also referred to a retained draft as saved.
- The application now checks for detected unresolved corrections and requires a fresh instruction after the text review for recognized critical details. The specific Hindi correction has an offline regression test. Resume guidance now distinguishes drafts from issued PDFs. These follow-up changes were tested locally to stay within the two WebSocket connections. Correct handling of every utterance remains unverified.
- The live session checked the service protocols directly. It did not test Android audio focus, the ringtone, microphone isolation on a handset or a real cellular interruption.

## Earlier live session

One 72.3-second session reused a Duplex connection and a separate Transcribe Live 1 connection across all speech samples. Neither connection restarted during the test. The inputs were synthetic Marathi, Hindi and English speech. The test used the app's instructions and tool definitions with simulated tool results. It exercised the Gemini endpoints directly. No notice was issued or sent.

- The service returned audio, 79 interim transcript events, nine final transcript events and six tool calls. The assistant responded with “हॅलो साहेब!” after a greeting. Starting the greeting unprompted was not confirmed.
- The Marathi sample said four in the afternoon. Transcription returned twelve. A correction in Hindi produced five in the Marathi draft. The updated prompt asks for a readback of the date, time and venue before approval. This change still needs a live check with a Marathi speaker.
- A stop phrase was partly misheard. The first word, “थांबा”, survived and the app rejects the resulting transcript as approval in an offline regression test.
- Hydrogen correctly read a synthetic English meeting card in 37.4 seconds. This gives one timing sample. Handwritten Marathi and real camera photos still need checking. The fallback order and timeouts were exercised locally to conserve the quota.

## Automated checks

Run from the project directory with the Android SDK and JDK 17 installed.

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug -PsecretaryPreview --max-workers=1
```

| Area | What was checked |
|---|---|
| Phone interruptions | 40 simulated pause and resume cycles on the same pair, 2,000 blocked microphone submissions, 1,000 interrupted consent sequences, 16 foreground and lock combinations, timeout, disconnected voice, no background resume and no automatic redial. |
| Public PDF verification | Legacy migration, encrypted files, altered bytes, changed metadata binding, serial gaps, interrupted saves, exact comparison with the original and random access to the in-memory PDF reader. |
| Voice and transcription | Simulated service errors switch Duplex → 4 Live → Live 1 while retaining the draft and transcription connection. Loss of transcription immediately cancels approval. Late events from an old connection are ignored. |
| Photo reading | Simulated service failure and timeout try Hydrogen → Helium → 3.5 Flash-Lite, with 120 seconds for each attempt. Cancel prevents further retries and late results. Three full timeouts may take about six minutes. |
| Marathi handwriting | The middle अ button and the assistant can each open the pad. The test sends synthetic finger events, pauses between strokes and checks the JPEG delivered to an offline OCR substitute. Recognition starts after five seconds with the finger lifted. Other cases cover empty ink, clear, cancellation during a choice and an uncertain word. Confirmed spelling remains separate from the transcript and signature. |
| Consent | Unfinished speech, stale approvals, ambiguous text, unresolved choices, “झालं का”, refusal, corrections, separate signature consent and save-only instructions. |
| Editing | A unique edit changes only the requested occurrence. Undo restores the draft. A seven-second highlight identifies changed text. |
| Handwriting controls | Check a partial erasure, undo, full reset and undoing the reset by examining the drawn pixels. Exercise switching to the camera permission prompt, a text preview or two alternatives without closing the call. |
| Layout and navigation | First favorite, repeat calling from Recents without telephone dialing, 75% preview, large choices, compact and landscape layouts, microphone denial recovery, signature access after saving and draft recovery. |
| Notices | Serial numbers, history, multipage layout, supplied red logo and signature placement using a rendered Android canvas with sample ink. The local exporter uses a test substitute. |
| Phone | Existing contact, number parsing, permission, account, redial and ongoing call regression tests. |

## Visual checks

These [review notes](Usability-review.md) cover the main issues and fixes. These are simulated screens with example data. Call screens may show Connecting because the local rendering tests run without live microphone access.

[Secretary call](previews/secretary.png) · [Compact dark call](previews/secretary-compact-dark.png) · [Handwriting](previews/handwriting.png) · [Check the word](previews/confirm-word.png)

[Name choices on a compact phone](previews/choices-compact.png) · [Landscape amount choices](previews/choices-landscape.png) · [Highlighted edit](previews/reading.png) · [Saved signature state](previews/manage-saved.png) · [History badges](previews/manage-badges.png) · [Permission recovery](previews/mic-permission.png) · [Sample letterhead](previews/letterhead.png)

## Checks that need an Android device

No Android device or emulator was connected. The Android instrumentation package can be built here. Running it requires a test device. Before issuing an actual society notice, do the following on the intended phone using sample data.

1. Check the key and signature after an in-place update. Confirm the first greeting, pace, local pronunciation, speaker volume, echo and interruption response.
2. Use one call to dictate a meeting, switch to Hindi, correct a time, tap a spelling and check the spoken date, time and venue. Ask “झालं का?” and verify that the draft remains open.
3. Try handwritten Devanagari names with conjuncts and vowel marks. Check correction, the new handwriting tool and the voice response after a manual spelling. Test camera permission, moving the handset to and from the ear, capture, waiting and cancellation. Check button reach with large system text enabled.
4. Verify the native PDF in an Android viewer, including Devanagari, signature, pagination and serial. Try both signed and unsigned test notices. Check that reopening a PDF preserves the original serial.
5. Verify the WhatsApp recipient picker shows the intended PDF. Back out without sending, then check re-sharing from history and a later Secretary call.


6. While connected, press Home. Confirm continuing audio and the ongoing notification actions. Take an incoming call, decline another and try a locally flagged caller. Confirm that Secretary stops capturing before the real call, stops speaking on answer and never alters the system ringtone settings.
7. End a short phone call with Secretary visible, then repeat with another app visible and with the screen locked. Only the first case should resume automatically. Confirm a call lasting over two minutes restores the draft on the next deliberate call. Check the lock-screen and camera interruption paths.
8. Export a test PDF, rename it and check it in **Manage → ⋮ → Verify PDF**. A changed file should not match the original. Ensure a new signed file displays the original handwritten signature without an overlay. Check that the date and number remain in the header. Older signed PDFs should retain their exact content.
