# `app/libs`

`tools/fetch-sherpa-aar.ps1` writes `sherpa-onnx-2.0.3-arm64.aar` here. It is
**not checked in**:

- the upstream AAR is 50 MB and carries four ABIs; the script keeps arm64-v8a
  only (~31 MB), which is what the APK ships;
- it is a local binary, not source, and the repository stays small without it.

Without the file the app still builds and runs: `BuildConfig.HAS_SHERPA` is
false, the offline transcription tools are absent, and nothing else changes.
Run the script (with a proxy if needed) and rebuild to include the engine:

```powershell
$env:HTTPS_PROXY = 'http://127.0.0.1:7897'
.\tools\fetch-sherpa-aar.ps1
.\gradlew.bat :app:assembleDebug
```

The model weights are **not** built in either: they arrive as an imported pack
(`docs/proposals/audio-editing.md` §3.5.1), and without a pack the engine has
nothing to load.
