# Evara Launcher v1.0.0 — APK download

GitHub limits single files to 100 MB, so the signed release APK (131,769,922 bytes) is split
into two parts in this folder:

- `EvaraLauncher-v1.0.0.apk.part00`
- `EvaraLauncher-v1.0.0.apk.part01`

Download both, then join them:

**Windows (Command Prompt):**

```
copy /b EvaraLauncher-v1.0.0.apk.part00 + EvaraLauncher-v1.0.0.apk.part01 EvaraLauncher-v1.0.0.apk
```

**Linux / macOS:**

```
cat EvaraLauncher-v1.0.0.apk.part00 EvaraLauncher-v1.0.0.apk.part01 > EvaraLauncher-v1.0.0.apk
```

Verify the joined file is **131,769,922 bytes** with SHA-256:

```
4fbc738a9f4d3a101bf3f7266330f64dfebdad45c5967ad9e855cc8c46d0d33d
```
