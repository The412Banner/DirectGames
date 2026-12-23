# DirectGames design

2026-12-23. Status: waiting for approval. Nothing is built yet.

## What and why

DirectGames is a new, small Android app that runs Windows games with the shortest path we can make
from the game to the screen. The parts we write are written from scratch. It is a separate test app
beside Bannerlator. If it measures better, it becomes Bannerlator's new core.

The owner's words: "cut out as much as possible, make it as lean as we can and native, smaller as
well", "simple to run for both Mali and Adreno users", "recreating the process ground up, fresh as
our own code".

## Goals

- No X11, no Wayland and no window server of any kind between Wine and our screen code.
- Install and start a game without knowing what a driver, a prefix or a translation layer is.
- Adreno and Mali phones follow the same steps. The app picks the settings.
- Small: about 200 MB or less downloaded for the app plus everything one game needs.
  Bannerlator 3.5.0-pre2 is 583 MB.
- Every component can be downloaded from our list or imported from a community file.
- A simple, compact screen that always fits: touch in portrait, controller in landscape.

## Non-goals for the first version

Game stores and Steam sign-in, frame generation, upscaling, effects, HDR, Linux programs, a Windows
desktop, video playback inside games, Wine versions older than 11.

## What would make this a failure

- It is no better than Bannerlator on delay, smoothness, memory and size, and we keep going anyway.
- It grows a settings page for everything.
- Code is copied in from Bannerlator to save time, so it ends up as the same thing again.

## Approaches considered

1. **Direct link only** (what Pipetto's DisplayX does): game frames skip X11, X11 stays for windows
   and input. Quickest, but the server stays.
2. **Own Wine display part**: Wine talks straight to our app. Fewest parts, more work.
3. **Link first, display part second, inside Bannerlator.**

Picked: 2, in a new app. The owner first liked 3, then asked for a fresh start. In a new app with no
X11 there is nothing for step 1 to sit on, so the link is built as part of the display part.
DisplayX has no licence: ideas only, no code from it.

## How it fits together

    Windows game
      -> DXVK / VKD3D (DirectX to Vulkan)
      -> dgvk      our Vulkan piece: gives the game its screen buffers
      -> [link]    one local socket per game
      -> dgscreen  our screen engine, inside the app
      -> Android display

    Wine windows, mouse, keyboard  <->  winedirect (our Wine display part)  <->  [link]  <->  app

### 1. dgscreen: screen engine (Rust, in the app)
- Receives each game buffer once (an Android hardware buffer sent over the socket), then only a small
  "show buffer N" message per frame with a fence. No frame is copied.
- Shows it on its own Android display layer and hands back the fence of the buffer that left the
  screen. A buffer is never reused while it is still shown.
- Lines frames up with the display's own refresh times and reports the real time a frame appeared.
- Normal windows (launchers, message boxes, menus) are drawn by the CPU into shared memory and go on
  a second layer. The mouse pointer has its own small layer.
- If a buffer cannot be made or opened in a form the display takes, one plain GPU copy is the
  fallback, and the log says so. Android does not tell an app when it combines layers on the GPU by
  itself, so "no copy" is proven from outside (`dumpsys SurfaceFlinger`), not from our own log.

### 2. winedirect: Wine display part (C, built against Wine)
- A Wine graphics driver chosen through Wine's normal registry setting.
- Phase 1: one full-screen game window and one display with its modes. Other windows are only drawn
  plainly on top, so an error message can be read.
- Phase 3: mouse (absolute and relative, capture and clipping), pointer image, hardware keyboard,
  extra windows in the right order.
- Phase 5: text entry with the phone keyboard, copy and paste.
- The source lives in this repo and is copied over a Wine source tree when Wine is built.
  It is tied to Wine's internals, and the version numbers Wine checks (110 for GDI, 47 for Vulkan in
  our 19.1 build) do not catch every difference. So each winedirect build belongs to exact Wine
  builds, listed by the checksum of their own display files. First: our 11.0-19.1 ARM64EC.

### 3. dgvk: Vulkan piece (Rust, in the game process)
- Takes the place of `libvulkan.so.1`, which Wine opens by name, so there is no separate loader and
  no layer stack.
- Loads the real driver underneath: a downloaded Adreno or Mali driver, or the phone's own.
- Implements the window surface and swapchain itself (FIFO, mailbox, immediate). Everything else goes
  straight to the real driver.
- 32-bit games need graphics memory at addresses below 4 GB. Mesa drivers can do that; some phone
  makers' drivers cannot. dgvk then supplies the low memory and copies to and from it. Phase 0 checks
  which test phones need it. It is built in phase 4.
- Buffer rule: on Adreno and with a phone maker's own driver, use the display's native layout. With
  Mesa's Mali driver, use a plain layout, because the compressed one gave a scrambled picture (found
  and fixed in Bannerlator on 2026-12-22, one tester).

### 4. dgrun: starting a game (Rust)
- Starts Wine directly from the app's own folder. No PRoot, no Linux image.
- Wine needs only about 13 MB of helper libraries (fonts and encryption), not Bannerlator's 1,067 MB
  image: its own parts need just Android's libc.
- Every game gets its own Windows folder, made from a small ready-made pack. Wine's files are linked
  into it, not copied. One broken game cannot harm another, and each can use a different Wine.
- Saves live in that folder. Removing a game asks before deleting its saves, and Options has "Back up
  saves" to the phone's own storage, because Android wipes the app's files on uninstall.
- One log file per run, stops every process it started, and says in plain words why a start failed.
- The app targets Android API 28 so that it may run programs from its own folder, as Bannerlator
  does. It cannot go on Google Play.

### 5. Input and sound (phase 3)
- Controllers: XInput and DirectInput parts written fresh here, reading a shared page the app fills.
  XInput first. Bannerlator's versions are a reference only.
- Sound: our existing DirectAudio driver. It is already our own separate project, straight to Android.

### 6. Setup that picks for the user
- One table, in our online list and with a copy inside the app: chip family to driver, DXVK version
  and safe settings.
- Adreno: Banners-Turnip AIO, or the phone's own driver if that fails a quick test.
- Mali: the phone's own driver first. Mesa's Mali driver only for chips where a tester proved it.
  An older DXVK where the driver lacks what the new one needs.
- The quick test draws one picture through the whole path and runs after a driver change.
- Unknown chip: the phone's own driver, and a message that this phone is untested.

## Components: download or import

- **Download:** reads the existing community list (winlator-contents `contents.json`, 241 entries
  today) plus our own small list that marks what works in DirectGames.
- **Import:** one Import button. Pick any file and the app works out what it is:
  `.wcp` packages (Wine/Proton, DXVK, VKD3D, FEXCore, D7VK) and `.zip` graphics drivers with a
  `meta.json`. A folder can be picked to import everything in it.
- Files are checked before use: safe paths only, right kind, right processor. A bad file changes
  nothing.
- **Imported Wine needs our display part.** The app adds the matching build of winedirect to it. If
  we have none for that exact Wine it says "This Wine isn't supported yet" and does not offer it.
- "Recommended" always points to our own trimmed Wine. Community Wine packages carry parts we do not
  use, so they are larger.
- **Extras some games need** (Visual C++, older DirectX helper files, .NET) are small downloads. The
  app offers them when a game asks for a missing file. Wine's built-in versions are tried first.
- Our own files are hosted in the existing public places (Nightlies and winlator-contents), since the
  app cannot download from a private repo. The Wine-side source is published beside them.
- Every component can be removed, and one bad choice can be undone with "Use recommended".

## The app

Package `com.directgames`, app name DirectGames, signed with the public Android test key (owner's
choice). Kotlin, Jetpack Compose, Material 3, glass-style bars and sheets. Android 11 or newer,
64-bit ARM. Real blur needs Android 12; older phones and "reduce transparency" get solid colours.

Three places only: **Games**, **Components**, **Settings**.

    Portrait (touch)                 Landscape (controller)
    +---------------------+          +-----------------------------------+
    | DirectGames      +  |          | Games  Components  Settings       |
    | +-------+ +-------+ |          | +-----+ +-----+ +-----+ +-----+   |
    | | DiRT  | | game  | |          | |[DiRT| |game | |game | |  +  |   |
    | +-------+ +-------+ |          | +-----+ +-----+ +-----+ +-----+   |
    | +-------+ +-------+ |          |                                   |
    | | game  | |  +    | |          |                                   |
    | +-------+ +-------+ |          | (A) Play  (X) Options  (LB/RB) Tab|
    | [Games][Comp.][Set] |          +-----------------------------------+
    +---------------------+

- First start: one screen, "Set up for this phone", with the size and one button.
- **Add game** has two choices: *Games folder* or *Game .exe*. A folder is searched for games, installer
  and helper programs are left out, and the found games are shown with a tick each before they are
  added. Name and picture are filled in; both can be changed.
- **Library in the style of Steam's Big Picture:** large cover pictures, the picture of the chosen
  game softly behind the page, the chosen cover slightly larger with a glow, last played first, and
  a big Play button. Our own look, no Steam artwork or logos. Movement stays light so it is smooth
  on slow phones, and it is off when Android's animations are off.
- Tap to play. Long press or X for Options: picture size, frame limit, driver, Wine, DXVK, log.
  Each starts on "Recommended".
- Short labels, no explanation lines under settings.
- **Always fits:** laid out from the space really available, not from phone models. Respects cut-outs,
  navigation bars, split screen, foldables and large system text. No sideways scrolling and no
  clipped buttons. When space is short, columns drop first, then the page scrolls up and down; the
  main button always stays visible. Checked at 320 dp wide, 320 dp high and 200 % text.
- Touch targets at least 48 dp. Controller focus is always visible, and every page and dialog can be
  closed both by touch and with B.
- In game: back opens a small sheet with Resume, Frame limit, Quit. Keyboard is added in phase 5.

## Order of work

Each phase ends with a check on the device and a go or stop from the owner.

0. **Prove the risky parts** with small test programs: driver loads in a plain process, a buffer
   reaches the display without a copy from Wine's side of the socket, Wine starts with only the small
   helper set.
1. **One game on screen.** DiRT Showdown's built-in benchmark, on the Odin 3, no sound or controller.
   A bare app screen is fine here.
2. **Compare with Bannerlator** (below). Go or stop.
3. **Usable:** the app screens above, download and import, sound, controller, more games.
4. **Mali:** the picture test and then a game, with volunteer testers. The picture test goes to them
   at the end of phase 1, so a Mali problem shows early.
5. **OpenGL games**, copy and paste, phone keyboard, more Wine versions.

## How we compare (phase 2)

Same device, same Wine, DXVK, translator, driver, resolution and settings, fan fixed, unplugged,
three runs each in alternating order, against Bannerlator on Wayland and on X11.

- Average and 1 % low frames per second, and evenness of frame times from the real display times.
- Delay from input to picture: our own small test program changes colour on a click. The click is sent
  by the test, and the end time is the display's own time for the first changed frame. 200 clicks.
  This leaves out the touch screen itself, which is the same for both.
- Memory and processor time of the parts that do the same job in both: Wine, server, screen code.
- Time from tap to first picture.
- Download and installed size are noted here but only judged after phase 3, when both have the same
  features.

**Go** if the average frame rate is no more than 2 % lower, nothing else is worse, and at least one of
these is clearly better: typical delay lower by 4 ms or 20 %, slowest 1 % of frames 10 % quicker, or
memory of the shared-job parts 25 % lower. Otherwise the owner decides whether to stop.
No large frame rate gain is expected: Bannerlator can already show frames without a copy.

## Measured sizes behind the 200 MB goal (2026-12-23)

| Part | Packed |
|---|---|
| Wine 11.0-19.1 without X11, Wayland, GStreamer, ALSA, PulseAudio, import libraries | 64 MB |
| Helper libraries | 4 MB |

Not measured yet: the app itself, driver, DXVK, VKD3D, translator. Trimmed Wine has not been run yet.
The goal covers one game's usual parts, not the extras above.

## Rules for the code

- New code only. Bannerlator is a reference for facts, not a source to copy from.
- Other people's code only where its licence allows it, with notice and credit. Wine-side code is
  LGPL-2.1-or-later like Wine. The licence of the app itself is the owner's decision before any
  public release; until then the repo stays private and test builds go straight to testers.
- A new setting needs a reason a normal user would understand.
- Each part can be tested alone: dgscreen with a fake game, dgvk with a triangle, winedirect with a
  small Windows program.
- Builds run on GitHub Actions. The repo is private, so its minutes are limited: Wine is built only
  when its parts change, and single files are built on the device while developing.

## Risks

| Risk | What we do |
|---|---|
| Wine's display part has many small duties; menus and dialogs may look wrong | Phase 1 needs one full-screen window only. The rest is added in phases 3 and 5 |
| A driver will not load from a plain process | First check in phase 0. Fallback: libadrenotools (BSD-2), as Bannerlator uses |
| Phone makers' Mali drivers lack what DXVK needs | Older DXVK per chip, or Mesa's Mali driver. Some chips may stay unsupported |
| All our own devices are Adreno | Testers from phase 1 on |
| The test key is public: anyone can sign an "update", some virus scanners flag it, and Google's 2027 sideloading rules may block it | Owner's choice for a test app. Decide again before any public release |
| Wine changes its internals | One small winedirect build per exact Wine build, matched by checksum |

## Calls made while writing this up

A Windows folder per game; the trimmed Wine as default; hosting on the existing public repos;
controllers written fresh; DirectAudio kept; the pass marks in phase 2; Android 11 as the oldest
version. All can be changed by the owner.

## Left to the builder

File layout, the message format on the socket, library versions, the glass library (Haze and
AndroidLiquidGlass are both Apache-2.0 and active), colours, icon, the exact component table.
