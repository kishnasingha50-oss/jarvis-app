# J.A.R.V.I.S Android AI Voice Assistant (Android Studio Project)

Ready-to-build Kotlin Android project with:
- **Voice input** (Hindi / Hinglish / English via Android SpeechRecognizer)
- **Google Gemini AI** brain (uses your own **Google Gemini API Key** — **never UPI/bank info!**)
- **ElevenLabs Male & Female voice support** (plus automatic Android Hindi TTS fallback if no ElevenLabs key is entered)
- **Phone control** via `AccessibilityService` (Home, Back, Recents, Notifications, Scroll Up/Down, Volume Up/Down, Open Apps by name, Dial numbers)
- **Permissions setup screen** (`Mic`, `Overlay`, `Accessibility`, `Phone Call`)

## How to Build `Jarvis.apk`
1. Unzip `Jarvis_Android_Project.zip`.
2. Open the folder in **Android Studio** (Giraffe / Hedgehog / Iguana / Ladybug or newer).
3. Wait for Gradle Sync to finish.
4. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Install the generated `app-debug.apk` on your Android phone.

## How to Set Up Keys & Voices
1. Open **Jarvis** → tap **API Settings**.
2. Paste your **Google Gemini API Key** (from Google AI Studio: https://aistudio.google.com/apikey).
3. *(Optional)* Paste your **ElevenLabs API Key** plus your preferred **Female Voice ID** and **Male Voice ID** from your ElevenLabs voice library.
4. On the home screen, choose **Female** or **Male** voice, tap **Allow All Permissions**, turn ON **Jarvis Phone Control** in Accessibility Settings, and start speaking!
