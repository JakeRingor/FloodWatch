# FloodWatch Android — setup sa ibang PC

1. Install Git at Git LFS. Sa terminal:

   ```sh
   git lfs install
   git clone --branch gurs --single-branch https://github.com/JakeRingor/FloodWatch.git
   cd FloodWatch
   git lfs pull
   git lfs fsck
   ```

   Huwag gumamit ng ZIP na LFS pointer lang ang laman. Ang `app/src/main/assets/wheel_detector.onnx` ay 122,292,660 bytes sa bersyong ito.

2. Buksan ang **FloodWatch** folder na may `settings.gradle.kts` sa Android Studio, hindi ang `app` subfolder. Gumamit ng Android Studio na compatible sa AGP 9.4.1, bundled JDK, Gradle wrapper ng repo at Android SDK Platform 37. Kailangan ng internet sa unang sync.
3. Sa root `local.properties`, panatilihin ang `sdk.dir` na ginawa ng Android Studio sa PC na ito. Idagdag ang sumusunod, gamit ang tamang client configuration mula sa project owner **bago mag-Run**:

   ```properties
   SUPABASE_URL=
   SUPABASE_ANON_KEY=
   MAPS_API_KEY=
   OPENWEATHER_API_KEY=
   ```

   Kailangan ang Supabase URL at client anon key para sa resident services. Kailangan ang dalawa pang key para sa Maps at weather. Huwag maglagay ng service-role key, signing key o Firebase Admin credential. Huwag i-commit ang local.properties.
4. Sync Gradle at i-run ang **app** sa Android 8.0/API 26 o mas bago. Sa Windows puwede ring gamitin ang `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. Sa macOS/Linux: `sh gradlew :app:assembleDebug :app:testDebugUnitTest`.

Kung may Android app restrictions ang Maps key, ipa-authorize ang debug SHA-1 ng bagong PC para sa `com.example.floodwatch`. Ang Firebase Android client config ay `app/google-services.json`. Hindi kasama sa build ang pag-deploy o pag-update ng backend.
