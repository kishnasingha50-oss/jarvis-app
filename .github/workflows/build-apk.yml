name: Build Jarvis APK

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout code
        uses: actions/checkout@v4

      - name: Fix Android folder structure automatically
        run: |
          mkdir -p _stage/java/com/jarvis/assistant/ai
          mkdir -p _stage/java/com/jarvis/assistant/voice
          mkdir -p _stage/java/com/jarvis/assistant/service
          mkdir -p _stage/java/com/jarvis/assistant/control
          mkdir -p _stage/res/layout
          mkdir -p _stage/res/drawable
          mkdir -p _stage/res/values
          mkdir -p _stage/res/xml

          copy_one() {
            f=$(find app -type f -name "$1" | head -n 1)
            if [ -n "$f" ]; then
              cp "$f" "$2"
              echo "Copied $f -> $2"
            else
              echo "WARNING: Missing $1"
            fi
          }

          copy_one "AndroidManifest.xml" "_stage/AndroidManifest.xml"
          copy_one "MainActivity.kt" "_stage/java/com/jarvis/assistant/MainActivity.kt"
          copy_one "Prefs.kt" "_stage/java/com/jarvis/assistant/Prefs.kt"
          copy_one "SettingsActivity.kt" "_stage/java/com/jarvis/assistant/SettingsActivity.kt"
          copy_one "GeminiClient.kt" "_stage/java/com/jarvis/assistant/ai/GeminiClient.kt"
          copy_one "WebsiteBuilder.kt" "_stage/java/com/jarvis/assistant/ai/WebsiteBuilder.kt"
          copy_one "ElevenLabsTts.kt" "_stage/java/com/jarvis/assistant/voice/ElevenLabsTts.kt"
          copy_one "JarvisAccessibilityService.kt" "_stage/java/com/jarvis/assistant/service/JarvisAccessibilityService.kt"
          copy_one "DeviceController.kt" "_stage/java/com/jarvis/assistant/control/DeviceController.kt"
          copy_one "activity_main.xml" "_stage/res/layout/activity_main.xml"
          copy_one "activity_settings.xml" "_stage/res/layout/activity_settings.xml"
          copy_one "bg_card.xml" "_stage/res/drawable/bg_card.xml"
          copy_one "bg_mic_circle.xml" "_stage/res/drawable/bg_mic_circle.xml"
          copy_one "colors.xml" "_stage/res/values/colors.xml"
          copy_one "strings.xml" "_stage/res/values/strings.xml"
          copy_one "themes.xml" "_stage/res/values/themes.xml"
          copy_one "accessibility_service_config.xml" "_stage/res/xml/accessibility_service_config.xml"

          img=$(find . -maxdepth 15 -type f \( -iname "*jarvis*.png" -o -iname "*jarvis*.jpg" -o -iname "*jarvis*.jpeg" -o -iname "*jarvis*.webp" \) | head -n 1)
          if [ -n "$img" ]; then
            ext="${img##*.}"
            ext=$(echo "$ext" | tr '[:upper:]' '[:lower:]')
            if [ "$ext" = "jpeg" ]; then ext="jpg"; fi
            cp "$img" "_stage/res/drawable/jarvis_girl.$ext"
            echo "Copied image $img -> _stage/res/drawable/jarvis_girl.$ext"
          else
            echo "ERROR: No image file found in repo!"
            exit 1
          fi

          rm -rf app/src/main
          mkdir -p app/src/main
          cp -r _stage/* app/src/main/
          rm -rf _stage

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: 'temurin'
          java-version: '17'

      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.7'

      - name: Build Debug APK
        run: gradle assembleDebug --no-daemon

      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: Jarvis-debug-apk
          path: app/build/outputs/apk/debug/app-debug.apk
