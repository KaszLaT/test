<div align="center">

<img src="app_pojavlauncher/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Evara Launcher" width="140">

# Evara Launcher

**Minecraft: Java Edition on Android — fast, modern, and monochrome by design.**

<sub>Evara Launcher · v1.0</sub>

<br>

<img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 5.0+">
&nbsp;
<img src="https://img.shields.io/badge/License-LGPL--3.0%20%2B%20MIT-6e7681?style=for-the-badge" alt="License">

<br><br>

<img src="https://img.shields.io/badge/Java-21%20%26%2025%20bundled-c9c9c9?style=for-the-badge&logo=java&logoColor=white" alt="Bundled Java 21 and 25">
&nbsp;
<img src="https://img.shields.io/badge/Discord-Rich%20Presence-9c9ca8?style=for-the-badge&logo=discord&logoColor=white" alt="Discord Rich Presence">

</div>

---

## What is Evara Launcher?

Evara Launcher lets you play **Minecraft: Java Edition** on your Android phone or tablet — every
version from the earliest alphas to the newest snapshots, with Forge, Fabric, NeoForge, Quilt,
OptiFine, shaders, resource packs and modpacks from Modrinth and CurseForge.

### Highlights

- **Java 21 and Java 25 bundled** — modern versions install and start with no runtime download.
  The runtimes ship inside the APK and unpack on first use.
- **Discord Rich Presence** — enable it in Settings → General, paste your Discord account token,
  and your friends see what you're playing. A "Test Rich Presence" row tells you if the
  connection is live.
- **Two engines** — a fast Java pipeline and a second game engine written in Rust, plus a built-in
  friends system, one-tap multiplayer hosting and voice chat.
- **A strict monochrome identity** — the entire interface uses only gray, silver, white and
  matte black.

> You need your own Minecraft: Java Edition account to play online. Evara Launcher is not
> affiliated with Mojang Studios or Microsoft and ships none of their code or assets.

## Building

```bash
./gradlew :app_pojavlauncher:assembleRelease
```

Requirements: JDK 17, Android SDK 34, NDK 27.3. A CurseForge API key can be provided via
`CURSEFORGE_API_KEY` or `app_pojavlauncher/curseforge_key.txt`; without it the CurseForge browser
is disabled and everything else works.

Build with `-PkeepX86=true` to re-include the emulator-only x86/x86_64 libraries and assets.

## Credits

Evara Launcher is free, open-source software released under the GNU General Public License v3.0
(LGPL 3.0 + MIT for bundled components). It builds on Amethyst (AngelAuraMC/Amethyst-Android),
PojavLauncher (PojavLauncherTeam/PojavLauncher) and the original Boardwalk by zhuowei. We are
deeply grateful to all of these projects and their contributors.

Minecraft is a trademark of Mojang Synergies AB / Microsoft Corporation. Evara Launcher is an
independent community project and is NOT affiliated with, endorsed by, or sponsored by Mojang or
Microsoft.
