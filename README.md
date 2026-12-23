# Float Recorder — Android Native

A Kotlin-first Android screen recorder focused on stable capture, hardware encoding and a lightweight floating controller.

## Current baseline

- Native Android project (Kotlin, Android SDK, Gradle Kotlin DSL).
- MediaProjection permission flow and foreground recording service.
- Floating overlay controller with persisted position.
- MediaStore output in `Movies/FloatRecorder`.
- Conservative device capability probe for AVC/HEVC hardware encoders, available RAM, free storage, display size and thermal status.
- AUTO OPTIMIZE currently selects a conservative 30 FPS profile. It is a capability-based starting point, not a guarantee of sustained performance.

## Performance and platform constraints

- Android does not expose a portable public API that predicts sustained GPU throughput or storage write speed. The app must not invent these values.
- MediaProjection requires explicit user consent. Newer Android releases also impose foreground-service and projection-session restrictions.
- Some apps prohibit capture or audio playback capture. DRM-protected/secure surfaces may appear black.
- Audio playback capture depends on Android version, app capture policy and user consent.
- Hardware codec support is device-specific; codec presence alone does not guarantee a stable sustained frame rate.
- Thermal APIs expose coarse device status, not a permission to override thermal throttling.

## Development roadmap

1. Replace MediaRecorder with a MediaCodec input-surface + MediaMuxer pipeline and explicit codec capability validation.
2. Add user-selectable resolution, frame rate, bitrate and AVC/HEVC settings.
3. Add pause/resume handling with correct muxer timestamp continuity.
4. Add optional microphone and eligible playback-audio capture.
5. Add real-time frame/drop and output-size statistics.
6. Add automated tests and device-level performance validation across API levels.

## Build

Open the project in Android Studio and sync Gradle. The project uses JDK 17 and Android Gradle Plugin 8.5.2.
