<p align="center"><img src="docs/icon.png" width="160" alt="HOMEBOUND icon: the HALCYON heading home to Earth at sunrise"></p>

# HOMEBOUND 3D

**Neptune is 4.5 billion km from home. Fly back.**

HOMEBOUND is a cinematic space shooter written in Java and rendered in real time 3D with [jMonkeyEngine](https://jmonkeyengine.org/) 3.10 (OpenGL). You fly home from Neptune past the real worlds of the solar system, and every planet and moon on the way comes with real NASA/JPL data, so it is also a small, playable tour of the solar system.

Built by **Yang Torres Aguilera** for **CGS 1060: "Make a game with Java and a LLM"**.

<p align="center">
  <a href="https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-Windows.zip"><img src="https://img.shields.io/badge/Download-Windows-0078D6?style=for-the-badge" alt="Download for Windows"></a>
  <a href="https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-macOS.zip"><img src="https://img.shields.io/badge/Download-macOS%20(Apple%20Silicon)-111111?style=for-the-badge" alt="Download for macOS"></a>
  <a href="https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-Java.zip"><img src="https://img.shields.io/badge/Download-Java%20(Intel%20Mac%20%2F%20Linux)-E76F00?style=for-the-badge" alt="Download the Java version"></a>
</p>

## Download and play

Click the button for your computer above, or pick a file below (all versions: **[Releases](../../releases/latest)**). Use these buttons, not GitHub's green *Code* button: that one downloads the source code, not the game. The Windows and macOS downloads include Java: you don't need to install anything.

**Where did it go?** Your browser saves the file in its download folder (usually *Downloads*). In Chrome, click the download icon at the top right of the window and choose **Show in folder**. The Windows and macOS files are about 110 MB and the Java one about 85 MB, so give them a moment.

| Computer | File | How to start |
|---|---|---|
| **Windows 10/11** (64-bit) | [HOMEBOUND-3D-Windows.zip](https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-Windows.zip) | Right-click the zip, choose **Extract All**, then open the extracted `HOMEBOUND` folder and double-click `HOMEBOUND.exe`. Don't run it from inside the zip. |
| **macOS** (Apple Silicon: M1, M2, M3, M4) | [HOMEBOUND-3D-macOS.zip](https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-macOS.zip) | Unzip it, move `HOMEBOUND.app` to Applications and double-click it. The first time, see the note below. |
| **Intel Mac, Linux, other** | [HOMEBOUND-3D-Java.zip](https://github.com/yang532625/homebound-3d/releases/latest/download/HOMEBOUND-3D-Java.zip) | Install [Java 17 or newer](https://adoptium.net/), unzip it, then run `java -jar Homebound3D.jar` in that folder. |

**First launch warnings.** The game is not signed with a paid developer certificate, so your system warns you the first time:

- **Windows:** if SmartScreen says *"Windows protected your PC"*, click **More info** and then **Run anyway**. If *Smart App Control* blocks it with no *Run anyway* option, use the Java version instead (install Java 17+, then `java -jar Homebound3D.jar`).
- **macOS:** the first double-click shows *"Apple could not verify HOMEBOUND..."*. Click **Done**, open **System Settings → Privacy & Security**, scroll down and click **Open Anyway** next to HOMEBOUND, then confirm with your Mac password. After that it opens normally.

**Any screen:** the game detects your screen and uses all of it. It opens fullscreen (F11 switches to a window), and on any monitor shape (16:9, ultrawide 21:9 and 32:9, 16:10, 4:3) the play area fills the whole screen: asteroids and aliens come in from the real edges of your monitor, and the HUD sits in its corners.

**Requirements:** a GPU with OpenGL 3.2 or newer (almost any computer from 2012 on). On laptops with two GPUs, set the game to use the high-performance GPU (Windows: Settings → System → Display → Graphics).

## The story

In 2058, NASA's deep-space antennas pick up a repeating radio signal from **Triton**, Neptune's largest moon. Three years later the ship *HALCYON* arrives with a crew of two: Commander **Lena Ruiz** and astrobiologist **Dr. Kofi Mensah**. They search Triton for 41 days and find no life at all.

Then they fire the engines to go home, and something rises out of Neptune's clouds to follow them.

You fly the *HALCYON* home through four legs, past the real worlds in their real order:

| Leg | Waypoints | Hazards |
|---|---|---|
| 1 · Neptune | Neptune, Triton, Proteus | Ice fields, alien drones |
| 2 · Uranus & Saturn | Uranus, Miranda, Saturn, Enceladus, Titan | Ring ice, gunships |
| 3 · Jupiter & the Belt | Jupiter, Io, Europa, Ceres | Volcanic debris, lancers, the asteroid belt |
| 4 · Mars & the Moon | Mars, Phobos, the Moon | **Boss: The Hollow Crown**, waiting behind the Moon |

Cutscenes play between legs, mission control in Houston checks in, and the finale ends in Earth orbit at sunrise.

**Grand Tour (endless):** every wave visits another real world, and waves keep getting harder.

## Learning while you play

- **Scan cards:** each time you reach a new world, a card shows real data: distance from the Sun, diameter, day and year length, moons, temperature, and a fact such as *"Saturn would float in water"* or *"Olympus Mons is 2.5× the height of Everest"*. Pause to read it again.
- **Distance home:** the HUD shows the real distance to Earth and the radio delay to Houston (about 4 hours at Neptune, 1.3 seconds at the Moon).
- **Astro-Log:** a gallery in the main menu with all 16 worlds, their globes, full data and three facts each. Worlds you've flown past are marked *visited*.

Data are rounded public values from NASA and JPL.

## Graphics

- **Planets rendered in 3D:**
  - procedurally generated 2048 px surface maps;
  - atmospheric scattering at the limb;
  - Saturn's rings, which cast a shadow on the planet and receive the planet's shadow;
  - Earth's night-side city lights, moving clouds and ocean glint.

  Surfaces are modelled on mission imagery: Jupiter's Great Red Spot and belts, Mars' Olympus Mons and Valles Marineris, the Moon's maria and ray craters, Titan's detached haze.
- **The HALCYON:**
  - a stainless-steel ship with a hex-tile heat shield, flaps and three methane engines;
  - a plume with shock diamonds, bank on turns, and a hex shield bubble.

  It is an original design inspired by real near-future spaceflight hardware.
- **The aliens:**
  - bio-mechanical, with iridescent chitin and glowing veins;
  - **The Hollow Crown** boss tears apart visibly across three phases.
- **Effects:** volumetric explosions (fireball, smoke, embers, shockwave), HDR bloom, a filmic ACES tone map, film grain and lens flares.
- **Cinematic camera:**
  - the departure from Triton;
  - an establishing shot for each leg;
  - the boss rising from behind the Moon;
  - a slow-motion orbit when the boss dies;
  - a sunrise over Earth.

  Skip any scene with Esc twice.

## Controls

| Action | Keys |
|---|---|
| Move | WASD or arrow keys |
| Aim | Mouse |
| Fire | Hold left click or Space |
| Dash (brief invulnerability) | Shift or right click |
| Choose upgrade | Click a card, press 1 / 2 / 3, or A / D then Enter |
| Advance dialogue | Click or Enter (Esc twice skips) |
| Pause (shows loadout and scan data) | P or Esc. The game also pauses itself if the window loses focus. |
| Mute / Fullscreen ↔ window | M / F11 |

**The title menu is a target.** Click a menu button and your ship locks on and shoots it: each hit charges the button, and a full charge activates it. Enter also works.

## Upgrading your shot

- **Golden power cores** raise the weapon through 5 levels: PULSE → TWIN PULSE → TRIDENT → STORM → NOVA ARRAY. Each level has more streams and a new colour.
- **Upgrade cards** come after every wave: pick 1 of 3. Options include rapid fire, heavy rounds, piercing, ricochet, seeker missiles, orbiting drones, overcharge, shield, hull plating, thrusters, nova dash and magnet.

## Code structure

All code is in `src/main/java/homebound`, shaders in `src/main/resources/homebound`.

**Game code:**

| File | Role |
|---|---|
| `Game`, `World`, `Levels` | State machine and screens, entities and collisions, campaign and endless waves |
| `Story`, `Bodies` | Mission script, and the real data for every world |
| `Ship`, `Weapon`, `Upgrade` | Player, shot progression, upgrade cards |
| `Asteroid`, `Enemy`, `Drone`, `Gunner`, `Lancer`, `Boss` | Hazards and aliens |
| `PlanetTex` | Procedural planet surface maps modelled on the real bodies |
| `Hud`, `Art`, `UI*` | HUD, menus and interface |
| `Sfx`, `Save`, `Input`, `Bot`, `DevTools` | Synthesized audio, high scores, input, autopilot and headless self-test |

**3D renderer:**

| File | Role |
|---|---|
| `gl/Main3D`, `gl/Overlay`, `gl/MacLaunch` | jMonkeyEngine app, fixed 120 Hz simulation step, UI layer, macOS launcher |
| `gl/Stage`, `gl/CineDirector`, `G3CScene` | Gameplay camera and cutscene director |
| `G3Universe`, `G3U*` + shaders | Sky, stars, planets, atmospheres, rings, Sun, warp, post-processing |
| `G3Actors`, `G3A*` + shaders | Ship, aliens, boss, asteroids, bullets, particles and explosions |

See [ART_DIRECTION.md](ART_DIRECTION.md) for the visual rules and [AGENTS_3D.md](AGENTS_3D.md) for the brief the AI agents worked from.

**Developer commands:**

```
java -jar Homebound3D.jar --version                      # author and build signature
java -jar Homebound3D.jar --selftest                     # bots play the campaign and the Grand Tour (headless)
java -Dhb.cine=opening -jar Homebound3D.jar              # play a cutscene directly (opening, leg2-4, boss, bossdeath, finale)
java -Dhb.scene=boss -Dhb.shots=5 -jar Homebound3D.jar   # scripted scene + screenshot
java -cp Homebound3D.jar homebound.IconLab DIR           # render the app icon from the game's art
```

## Build from source

Requires a JDK 17 or newer (any version from 17 on).

```
./gradlew fatJar          # Windows: gradlew.bat fatJar
java -jar Homebound3D.jar
```

On macOS the game relaunches itself with the flag macOS needs. For sharper Retina rendering (at a lower frame rate) use `java -Dhb.retina=true -jar Homebound3D.jar`.

## How an LLM was used

The game was designed and written with an AI assistant (Claude), working in a loop:

1. **Plan:** we chose the concept together (a space shooter), then turned it into a story-driven trip home across the real solar system. Then we built it in true 3D.
2. **Build:** the AI wrote the Java code and the GLSL shaders module by module. For the 3D port, specialised AI agents worked in parallel on separate parts:
   - the universe (planets, sky, post-processing);
   - the actors (ships, aliens, effects);
   - the cinematic camera;
   - the interface.

   The parts were then merged.
3. **Test:**
   - **Self-test:** a headless self-test makes bots of different skill levels play the whole campaign, to catch crashes, softlocks and balance problems.
   - **Screenshots:** scripted scenes capture screenshots of every screen and cutscene, on Windows and on macOS.
4. **Review:** a separate AI "referee" agent that did not write the code audited it adversarially, looking for bugs, ugly screens, unreadable gameplay, performance problems and factual errors. Every issue it found was fixed and re-tested, round after round, until it approved.

## License

Copyright (c) 2026 Yang Torres Aguilera. All rights reserved. This is **not** open-source software: it is published so the instructor and classmates can play and review it. See [LICENSE.txt](LICENSE.txt). Third-party components keep their own licenses: jMonkeyEngine and LWJGL (BSD), OpenAL Soft (LGPL), SDL (zlib) and the bundled OpenJDK runtime (GPLv2 with Classpath Exception); their notices ship inside the jar and in the bundled runtime's `legal` folder.
