# Bajao

Personal Android app: give it a YouTube link and it plays the song as audio, then keeps playing
what YouTube would autoplay next (the song's "Mix", or the "Up next" list when there is no Mix).
Not for publishing.

## Use

- Type a song name (top YouTube Music result plays) or paste a link, then **Search**;
  or in the YouTube app: Share → **Bajao**.
- Keeps playing in the background and with the screen locked; controls are in the notification
  and on the lock screen.
- The queue refills by itself when 3 songs are left. A song is never queued twice in one session
  (also not a re-upload of the same song). Songs longer than 15 minutes are skipped.
- ♡ saves a song to **Favorites**; the playlist button (or ⋮ on any song) adds it to your own
  playlists. Both live under **Library** (saved on the phone), with Play all and Shuffle; when a
  playlist runs out, similar songs keep playing.

## Build

```sh
export JAVA_HOME=/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk (signed with the local debug key)
```

## Release an update to the phone

```sh
./scripts/release.sh "what changed"
```

Builds the APK and publishes it as a GitHub release of this repo. The app checks the latest
release each time it opens and shows **Update**. Run it on this Mac only: the phone accepts an
update only when it is signed with the same debug key (`~/.android/debug.keystore`).

## When songs stop playing

YouTube changes things; the YouTube code is NewPipeExtractor. Check what breaks with the live test,
then bump `NewPipeExtractor` in `app/build.gradle.kts` to the newest release
(github.com/TeamNewPipe/NewPipeExtractor/releases) and rebuild.

```sh
BAJAO_LIVE=1 ./gradlew :app:testDebugUnitTest
```

## Test on a phone-sized emulator

```sh
~/Library/Android/sdk/emulator/emulator -avd bajao_phone -no-audio &
adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat | grep " Bajao "
```
