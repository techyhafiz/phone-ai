# Phone with Secretary Personal AI

To sign a new notice, approve the draft by voice, then say yes to the signature question. Verify with your fingerprint or screen lock in the phone's prompt. Keep your PIN private. Cancelling keeps the draft. Say “सहीशिवाय सेव्ह करा” to save an unsigned copy after approval.

The reusable signature is encrypted on this phone. Use **Manage → ⋮ → Delete signature** to remove it. History badges show **Signed** or **Unsigned** for each original PDF. Previously issued PDFs keep their existing signatures and remain shareable.

The handwriting controls use **पेन** for drawing, **खोडा** for a small correction, **मागे** for undo, **पुसा** to clear everything and **रद्द करा** to close. Undo also restores a cleared word. Asking for a camera, a notice or two alternatives replaces the pad and cancels unfinished recognition.

During a Secretary call, tap **अ · लिहा** and write a short Marathi name with your finger. After a three-second pause with your finger lifted, the app automatically sends the pad image to Gemini for handwriting recognition. Keep writing to restart the countdown. **पुसा** clears the pad. Check the spelling, then tap **बरोबर आहे** or **पुन्हा लिहा**. If you opened the pad yourself, say **लिहिलं** to continue. Handwriting is separate from the signature saved in Manage.

Open **Manage → ⋮ → Gemini API key** to set a personal key. The key is encrypted using Android Keystore. Draw and save your signature in Manage. After saving, the signature card disappears. Use **Manage → ⋮ → Change signature** to replace it. Open **Recents → Favorites → Secretary** and allow microphone access. Camera access is requested only for photos. A Secretary call uses the network and can incur Google API charges. Switching apps keeps Secretary on the call. Use the call notification to return or hang up. For a real phone call, Secretary pauses and releases the microphone. It resumes only if its screen is open and unlocked when the call ends and both connections survive. Otherwise call Secretary again to continue your saved draft.

Speak naturally in Marathi or Hindi. Ask for a notice, request changes by line or wording, or ask for an old PDF by date, topic or serial. Say “झालं, पाठवून द्या” after reviewing a draft, then answer the signature question. Choose the recipient in WhatsApp. Open saved PDFs in Manage. To share one, call Secretary and say “शेवटची नोटीस पाठवा” or ask for its Digital number. See the [assistant design and evaluation plan](docs/Secretary-Personal-AI.md).

The assistant sends microphone audio to Google Gemini Live and Transcribe, selected captured photographs to Gemini OCR models, and relevant draft and history data to Gemini for the requested tasks. Voice fallback uses Live Duplex 1, 4 Live and Live 1, in that order. OCR tries Hydrogen, Helium and 3.5 Flash-Lite in sequence with up to 120 seconds per model. Google processing and retention depend on your project and plan. Local signature images and API keys are excluded from model instructions. Keep this app installed to retain its private files, settings, serial counter and history. Clearing app data or uninstalling erases them. Save copies of important PDFs outside the app.

A native Android phone app for Android 8.0 and later. It uses Android Telecom for voice calls and the system Contacts Provider for phone numbers and favorites. It follows the supplied Pixel dialer designs and switches themes with Android.

## Speech corrections

A detected correction interrupts the old readback. The app checks requested facts before accepting edits. When two values conflict, answer aloud or tap your choice. Gemini 3.5 Flash-Lite checks the draft in the background using notice text and relevant details. This uses additional HTTP quota. Say “सेव्ह करा” to save locally or “व्हॉट्सॲपवर पाठवा” to save and open WhatsApp. If the online reviewer is unavailable, check the draft and say “मसुदा तपासला” followed by your request. The app blocks issuing while a known discrepancy is pending.

## Drafts and saved notices

Use **Continue draft** to resume the working notice or **New notice** to start with a blank one. Starting a new notice keeps your unfinished work under **Manage → Drafts**. **Resume draft** switches to a parked draft and keeps the current one. After saving, the app shows the assigned Digital number. In **Saved notices**, open the PDF or use **Use as new draft** to revise a copy. The issued PDF and its number stay with the original.

## Public notices and local protection

Private drafts, notice records and PDFs use encrypted storage. New signed notices display the saved handwriting without a watermark. Anyone who receives a public PDF can see and copy the signature. **Manage → ⋮ → Verify PDF** checks whether the selected copy matches a saved original on this phone. **Manage → ⋮ → More settings** changes only the next notice number.

## Installing Phone

The optional **Phone AI** preview build (`gradlew assembleDebug -PsecretaryPreview`) uses `hafiz.secretary.phone.preview` so it can be tried alongside an existing Phone installation without replacing it. Its key, signature and notice history are stored separately. The preview uses the existing development signing certificate with debugger access disabled. A release update requires your original signing key.

The package is `hafiz.secretary.phone`. Android installs it alongside the old Extra Dialer package. Choose Phone as your default dialer and grant access again. Android contacts and call history remain on the device. App-specific settings and local spam flags stay with the old installation.

## Use the app

1. Install the signed APK and open **Phone**. Choose **Set as default** to answer calls and show recent calls. Grant phone, call history, contacts and notification access for the corresponding features. On Android 14 and later, review **More options → Full-screen incoming calls** if calls only show a notification.
2. Tap the **Keypad** tab to dial. Hold **0** for +, **1** for voicemail, the number display to paste, or delete to clear. The SIM selector uses your phone's available calling accounts. If a selected line disappears, choose a replacement or explicitly return to the system default. Opening a phone link fills the keypad. Press **Call** to dial. A rejected number clears the keypad and disables redial until corrected or reopened. If the number changes during a permission prompt, tap Call again after reviewing it.
3. In **Contacts → Create new contact**, review the selected Google account, enter the name and number, and tap **Save to Google**. Phone selects the Google account you last successfully saved to if it is still available. Otherwise, it uses Contacts access to select the Google account with the most distinct contacts on this device. Linked records count once per account. If multiple accounts tie for the most contacts, choose an account. Tap the account to change it before saving. The app writes to that account on the phone. Android's Google Contacts sync adapter handles the upload when sync is enabled and connectivity is available. Use **Open device contact editor** for other accounts and fields.
4. In **Recents**, consecutive calls from the same person on the same day appear together. Tap the group to see individual calls. The phone icon calls the most recent number. Tap an individual call to copy, message, save or block the number.
5. Tap **Favorites** above the Keypad tab in Recents. Choose **Add** to star a contact. Tap a tile to call. If a contact has multiple numbers, Phone uses your saved choice, the default number in Contacts, or the last number you dialed for that contact. If none applies, choose a number once. To change it, hold the tile, select a number and tap **Use this number for favorites**. Frequently dialed contacts appear below the tiles. The Spam filter shows blocked calls and numbers you mark on this device. Recents and frequent contacts use the latest 500 calls.

Search matches names, phone numbers and T9 prefixes. Voice recognition and Maps search open compatible apps when installed. Secretary uses internet access. Locally marked numbers stay in app preferences. Android manages contacts, blocked numbers and telephone call logs. Secretary calls appear only in the app’s local Recents list and never dial a phone number. Ordinary calls depend on device, network and carrier capabilities.

## Build and check

See the [1.1.3 test report and screen previews](docs/Testing.md) and [usability review](docs/Usability-review.md).

Use JDK 17, Android SDK platform 35 and build-tools 35.0.0. Set ANDROID_HOME or configure sdk.dir in local.properties.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
```

The UI tests render sample data into `app/build/reports/screens/`. Debug and unsigned release packages appear under `app/build/outputs/apk/`. Sign releases outside the checkout with Android's apksigner. Retain the same signing key and increment versionCode for updates.

Run `bash tools/emulator-smoke.sh` on a fresh, disposable AOSP x86_64 emulator. CI exercises Android 8, 11 and 15 (API 26, 30 and 35). Each run starts with navigation and editing before granting permissions. On API 30 and 35, the suite then grants permissions, sets the default dialer role and tests a synthetic Google contact, photo loading, number deduplication, account selection and incoming and outgoing modem calls. The tests use synthetic data. They do not sign into Google or call a carrier.

On a real test phone, verify incoming calls on the lock screen, audio routing, dual SIM selection, voicemail, and a round trip to Google Contacts. Enable Google Contacts sync, save a unique test contact to the chosen account, confirm it appears under that same account at contacts.google.com, then delete the test entry.

## Attribution

The drawable icons are adapted from Google Material Icons via @material-design-icons/svg 0.14.15 under the [Apache License 2.0](licenses/Material-Icons.txt).
