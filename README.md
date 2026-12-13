# FineNotes Viwoods Companion

A small Android app that gives [FineNotes](https://github.com/Joost-8/FineNotes) in Obsidian
native-speed ink on a Viwoods e-ink tablet.

Obsidian draws ink through a web view, and on an e-ink panel that path lags
behind the pen. Viwoods' own note app avoids that with a fast-ink engine in
the tablet's firmware (`android.os.enote`, `libpaintworker`). This app runs
that engine for FineNotes: the moment the pen touches a page, the engine
draws the stroke straight onto the panel as a preview. Obsidian still gets
the pen as before, and FineNotes draws and saves the real stroke; it then
asks this app to clear the preview.

Nothing about your notes is sent to the app: only where the pages are on
screen, the pen's colour and width, and which preview to clear.

Tested on a Viwoods AiPaper Mini (firmware of November 2026).

## Install

1. Download `finenotes-viwoods-companion.apk` from this repository's
   [releases](https://github.com/KingArthur10/finenotes-viwoods-companion/releases)
   and install it on the tablet (allow installing from this source when asked).
2. Open **FineNotes Viwoods Companion** once. It starts itself with the
   tablet from then on, and shows a quiet "Fast ink ready for FineNotes"
   notification while it runs.
3. In Obsidian, FineNotes finds it by itself. **Settings › Writing ›
   Viwoods fast ink** turns it off.

It is not on the Play Store: see *Why SDK 30* below.

### Check a download

Releases are signed with one key. Its certificate's SHA-256 is:

```
82:9F:95:90:79:93:28:16:94:9E:D2:28:42:21:EF:91:48:57:7A:DE:E7:09:1B:8B:49:C2:2D:B9:A9:F4:1C:22
```

With the Android SDK, `apksigner verify --print-certs finenotes-viwoods-companion-<version>.apk`
prints it as "Signer #1 certificate SHA-256 digest". Each release also lists
the APK file's own SHA-256.

## How it stays out of the way

The app draws only when all of these hold:

- FineNotes has said where the pages are, and keeps saying so: a state
  lapses after its time to live (4 s), so if Obsidian closes or crashes the
  preview stops by itself;
- Obsidian is the app in front;
- the tablet is upright;
- the stroke starts inside a region FineNotes gave, with the pen's tip (not
  its eraser end, and no side button held).

The engine itself is started on FineNotes' first request and released a
minute after the last, so an idle companion reads no pen and holds no
screen-sized bitmap.

## Protocol 1

HTTP on `127.0.0.1:47811` only, so nothing off the tablet can reach it.
Request bodies are JSON sent as `text/plain`, so a web page needs no CORS
preflight (OPTIONS is answered anyway). Coordinates are screen pixels.

| Request | Body | Meaning |
| --- | --- | --- |
| `GET /v1/hello` | | `{"app":"finenotes-viwoods-companion","version","protocol":1,"ready","engine"}` |
| `POST /v1/state` | `{"regions":[[l,t,r,b],…],"color":"#rrggbb","width":px,"ttl":ms}` | Where previews may start and be drawn, and how. No regions is off. Must be sent again before `ttl` runs out. |
| `POST /v1/clear` | `{"rects":[[l,t,r,b],…]}` or `{"all":true}` | Take the preview off there (a stroke under way stays). |
| `POST /v1/off` | | Stop, and take all the preview off. |
| `GET /v1/status` | | What it is doing, for diagnostics. |

FineNotes' side is `src/input/viwoods-link.ts` and
`src/view/viwoods-companion.ts` in the FineNotes repository.

## Why SDK 30

The engine draws through a system service, `WritingProducer`. Viwoods'
SELinux policy lets only apps in the `untrusted_app_30` domain find it,
that is apps whose `targetSdkVersion` is 30; Viwoods' own note app targets
30 for that reason. An app targeting 31 or later is denied, and the engine
crashes as it starts. The Play Store no longer accepts new apps targeting
30, so the app is installed from its APK.

## Build

No Gradle: `./build.sh` uses the Android SDK's command-line tools.

- Android SDK with `build-tools/34.0.0` and `platforms/android-33`, under
  `$ANDROID_HOME` (default `~/Android/Sdk`).
- A JDK with the `jdk.compiler` module.

```
./build.sh
adb install -r build/finenotes-viwoods-companion.apk
```

`./build.sh` signs with a debug key made on first build. `./build.sh release`
signs with the release key instead (see the top of `build.sh`), which is kept
outside the repository. Android installs an update only over an app signed
with the same key, so a debug build cannot replace a release one, or the other
way round, without uninstalling first.

`stubs/` holds compile-time stand-ins for Viwoods' framework classes, with
the signatures read from the tablet's `framework.jar`; they are never
packaged, so the tablet's own classes are used at run time. The build
script's header explains its toolchain workarounds.

The engine is Viwoods' and undocumented: a firmware update may change it.
If it does, FineNotes simply draws as it always did.

## Licence

GNU General Public License v3.0 or later, as FineNotes: see [LICENSE](LICENSE).
Viwoods' engine is the tablet's own and is not part of this app.
