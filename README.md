# LibriLUX - A new but not very different EReader for Android

A fast, lightweight, native Android eReader written in Kotlin and Jetpack Compose. Supports OPDS libraries and a handful of third party integrations. Created because I wasn't 100% happy with any existing solutions, so I slopped together my own.

> [!IMPORTANT]
> This app was 100% vibe coded, originally only for my own purposes. Functionality may be inconsistent, source code may be slop. Proceed at your own risk. (Logo was made by hand)

This started as an experiment to see how well GenAI could do native apps with little specific direction from me. Pure vibes, if you will. However, I do review the code it writes and use/test this myself on an almost daily basis. I am continually fixing bugs, issues, and inconsistencies as I see them. The goal is to turn this into a robust EReader while still using it to play with these new tools. Suggestions and bug reports are appreciated.

## Key Features:
- Your standard library and reader.
- Grouping by series, custom shelves.
- Bookmarks, highlighting, search in text.
- A good handful of reader customization options. Text color presets, font size, hyphenation, margins, etc.
- OPDS Support.
- Shelfmark Support.
- Data export/import and automatic backups.
- StoryGraph and Goodreads progress export.
- Point to a dedicated books folder and sync with it.
- Stat tracking. Eg: Time read, pages read, approx words read. Tracks daily, weekly, monthly.

If you don't like this EReader, feel free to fork or submit a PR. Additionally, you may want to check out these other great readers:
- eBoox
- Moon+ Reader
- Lithium

## Development

### Prerequisites
- **JDK 17**
- **Android SDK** (API 35) with `platform-tools` (`adb`) installed
- Create a `local.properties` file in the project root pointing to your Android SDK if you aren't opening the project in Android Studio:
  ```properties
  sdk.dir=/path/to/Android/sdk
  ```

### Build & Install over ADB
1. Enable **Developer Options** and **USB Debugging** (or **Wireless Debugging**) on your Android device, then connect it to your computer.
2. Verify your device is detected:
   ```bash
   adb devices
   ```
3. Build and install the debug APK directly onto the connected device:
   - **Windows (PowerShell / CMD):**
     ```powershell
     .\gradlew.bat :app:installDebug
     ```
   - **macOS / Linux:**
     ```bash
     ./gradlew :app:installDebug
     ```
4. Alternatively, build the APK and install it manually with `adb`:
   ```bash
   ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

### Running Tests
```bash
./gradlew :app:testDebugUnitTest
```

## License
Librilux is licensed under the [GNU General Public License v3.0](LICENSE).
