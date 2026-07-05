# SeeEye Components — Integration Guide

Three drop-in components for an app already streaming live video from Ray-Ban
Meta glasses via the Wearables Device Access Toolkit (0.8.0):

All paths are relative to the app module, `samples/CameraAccess/app/`:

| Component | File | Job |
|---|---|---|
| Frame grabber | `src/main/java/com/seeeye/glasses/vision/FrameGrabber.kt` | Hold the latest `VideoFrame`, convert to JPEG on demand |
| Claude identifier | `src/main/java/com/seeeye/glasses/vision/ClaudeIdentifier.kt` | JPEG → Claude vision → `GO` / `NO_GO` + item + reason |
| Audio responder | `src/main/java/com/seeeye/glasses/audio/AudioResponder.kt` | Instant earcon + spoken reason through the glasses speakers (standard Bluetooth audio — no SDK audio API needed or available) |

The directory path must match each file's declared package
(`com.seeeye.glasses.vision` / `com.seeeye.glasses.audio`) — keeping the
SeeEye package separate from the sample's own
`com.meta.wearable.dat.externalsampleapps.cameraaccess` package means no
package/import edits to the sample are needed.

Earcon clips: `src/main/res/raw/seeeye_go.wav` (ascending chime) and
`seeeye_no_go.wav` (low double buzz).
If the WAVs are missing from your checkout, regenerate them with
`python3 tools/generate_earcons.py` (run from `samples/CameraAccess/app/`).

## 1. Gradle

```kotlin
dependencies {
    implementation("com.anthropic:anthropic-java:2.34.0")
    // org.json and TextToSpeech ship with Android; coroutines you already have.
}
```

`INTERNET` permission is already in your manifest (the DAT SDK requires it).
The Anthropic SDK needs `minSdk >= 26` for `java.time` — the DAT SDK already
requires Android 10 (API 29), so you're covered. If the build complains about
duplicate `META-INF` entries after adding the SDK, add the usual
`packaging { resources.excludes += "META-INF/{AL2.0,LGPL2.1}" }` block.

## 2. API key (demo only)

`local.properties`:

```properties
anthropic_api_key=sk-ant-...
```

`app/build.gradle.kts`:

```kotlin
android {
    defaultConfig {
        val props = java.util.Properties().apply {
            rootProject.file("local.properties").inputStream().use { load(it) }
        }
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"${props.getProperty("anthropic_api_key", "")}\"")
    }
    buildFeatures { buildConfig = true }
}
```

⚠️ This embeds the key in the APK — fine on your own device, **not** for any
build that leaves your hands. Before pilots: a thin backend proxy (frame in,
decision out) holding the key server-side.

## 3. Wiring

### Feed the grabber (one line in your stream collector)

In your `StreamViewModel` (or wherever you collect `stream.videoStream`):

```kotlin
private val frameGrabber = FrameGrabber()

// inside the existing collect:
stream.videoStream.collect { frame ->
    frameGrabber.onFrame(frame)   // ← add this
    handleVideoFrame(frame)       // existing preview path
}
```

Call `frameGrabber.clear()` in your `stopStream()`.

### The check flow (button handler)

```kotlin
private val identifier = ClaudeIdentifier(
    apiKey = BuildConfig.ANTHROPIC_API_KEY,
    criteria = "GO if the item is <your criteria here>. NO_GO otherwise.",
)
private val audio = AudioResponder(app, R.raw.seeeye_go, R.raw.seeeye_no_go)

fun checkItem() {
    val jpeg = frameGrabber.grabJpeg()
    if (jpeg == null) {
        audio.speak("No camera view yet")
        return
    }
    viewModelScope.launch {
        try {
            val result = identifier.identify(jpeg)
            audio.announce(
                isGo = result.decision == ClaudeIdentifier.Decision.GO,
                spokenDetail = result.reason,
            )
            // also surface result.item / result.reason in the UI if you like
        } catch (e: Exception) {
            Log.e("SeeEye", "Check failed", e)
            audio.speak("Check failed, try again")
        }
    }
}

override fun onCleared() {
    audio.release()
    // ... existing cleanup
}
```

That's the whole loop: button → latest frame → Claude → chime + spoken reason
through the glasses, ~2–3 seconds end to end.

## Notes

- **Model**: defaults to `claude-opus-4-8` (best judgment). For lower latency/
  cost, pass `model = Model.CLAUDE_HAIKU_4_5` to the `ClaudeIdentifier`
  constructor and A/B against your real items — one-line change.
- **Cost**: a 504×896 MEDIUM-quality frame is ~600 visual tokens; well under a
  cent per check on either model.
- **Fail-safe parsing**: any unexpected decision string maps to `NO_GO` —
  the system never says GO by accident.
- **Audio routing**: nothing to configure. When the glasses are the active
  Bluetooth audio device, SoundPool and TTS output lands on them. Test with
  any BT headphones — behavior is identical.
- **Continuous mode later**: run `checkItem()` on a timer with a cooldown and
  only announce on decision *changes*; the grabber and identifier already
  support it.

## Caveat

These files are written against the DAT 0.8.0 API (`VideoFrame.buffer/width/
height/isCompressed/isCodecConfig`) and the documented Anthropic Java SDK
2.34.0 surface, but were authored outside your project — this environment has
no Android toolchain or DAT Maven credentials, so they have not been compiled
against your app. Expect at most minor compile-time touch-ups (import paths,
SDK version drift), not design changes.
