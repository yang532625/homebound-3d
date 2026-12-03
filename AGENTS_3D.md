# HOMEBOUND 3D: shared brief for the GPU port

## Context
HOMEBOUND is a twin-stick space shooter for a class assignment: CGS 1060, "Make a game with Java and a LLM".
- **Story:** the NASA ship HALCYON flies home from Neptune to Earth past the real planets, fighting an alien bio-mechanical swarm. It ends in a boss fight with "The Hollow Crown" at the Moon.
- **Education:** real NASA/JPL data appears on scan cards.
- **Original 2D version:** `../src/homebound`, Java2D, already approved. Do not touch it.
- **This folder:** the 3D port with jMonkeyEngine 3.10.0-stable (LWJGL3, OpenGL) on an RTX 5060 laptop.
- **Goal:** the 3D version must look cinematic and ultra-realistic, at "Awwwards" polish. Designs stay original: SpaceX-like hardware and hard sci-fi series are inspiration only, with no logos, brand names or copied ships.

## Architecture (already working)
- **Simulation:** `homebound.Game` / `homebound.World` and all entity logic run unchanged at a fixed 120 Hz step, driven from `homebound.gl.Main3D.simpleUpdate`.
  - Do NOT change gameplay: positions, radii, hitboxes, timings, balance and spawn rules.
  - Read entity state, never write it.
- **2D layer switches:** `homebound.Layers` has the static flags `background`, `bodies`, `entities` and `effects`. While a flag is true, the Java2D pipeline still draws that layer into the UI overlay. When your GPU version of a layer works, set its flag to false in your class's constructor.
- **UI overlay:** `homebound.gl.Overlay` draws menus, HUD, story, cards and codex with Java2D into a transparent texture over the 3D scene. It costs about 4 ms of CPU.
- **Scene and camera:** `homebound.gl.Stage` owns the camera.
  - The play plane is world y = 0, and logical screen point (x, y) in 1280×720 maps to world (x, 0, y). One unit equals one logical pixel.
  - The camera sits at (640, CAM_H, 360) and looks straight down (−Y), with screen-up = −Z and FOV_Y = 30°, so the plane exactly fills the 16:9 letterboxed viewport. CAM_H ≈ 1343.
  - Objects above or below the plane get true perspective. Planets should sit far below (large −y) for parallax and depth.
- **Per-frame hooks:** `Stage.sync(game, tpf)` calls `G3Universe.sync(world, tpf)` and `G3Actors.sync(world, tpf)` every frame. `world` is `game.visibleWorld()`, the attract world on the title, help and codex screens, and can be null. Handle world changes: a new World object means a scene reset.
- **Package placement:** `G3Universe` and `G3Actors` live in package `homebound`, so they can read package-private fields. You may add small read-only accessors to entity classes if needed, but don't change behaviour.
- **Light:** use the same light as the 2D art. The Sun comes from the upper-left-front: screen direction (−0.55, −0.45) with +0.7 toward the viewer. In world terms the light travels along roughly (+0.55, −0.7, +0.45), normalised.
- **Palette** (from `../ART_DIRECTION.md`, keep for readability):
  - player fire: cyan `#36E2FF` plus the weapon-tier colours;
  - enemy fire: red `#FF3D5A` and pink `#FF4FA3`;
  - aliens: violet `#D65CFF`;
  - pickups: gold `#FFC94A`.

## Existing assets you can reuse
- **`R3`, `Models`, `AlienModels`, `BossModels`:** procedural meshes already designed for the 2D bake (HALCYON, drone, lancer, gunner, boss, asteroids), with positions, normals and materials. Converting them to jME `Mesh` with PBR materials is encouraged.
- **`PlanetTex`:** procedural equirectangular textures for all 16 bodies, plus height maps, ring data in `Planet` and `Sphere.Rings`, and `Bodies` with real data.
- **`Background`:** palettes and nebulae per leg; it also handles body changes and warp. Read its state (`body()`, `warp()`, `transitioning()`, palette) to drive the 3D version.

## Build, run and see
- **Build:** run `./gradlew fatJar -q` from `homebound3d/` (bash). It produces `homebound3d/Homebound3D.jar`.
- **Scripted scene plus screenshots:**
  ```
  java -Dhb.scene=<title|leg1|leg2|leg3|leg4|boss|boss2> -Dhb.shots=3,6,9 -Dhb.shotDir=<DIR> -jar Homebound3D.jar
  ```
  This saves `DIR/shot1.png…` and quits after the last shot. In non-title scenes an invulnerable bot plays. Screenshots look slightly darker than the real window. View them with the Read tool; downscale with `magick in.png -resize 50% out.png` first to save tokens.
- **FPS check:** `java -Dhomebound.demo=true -Dhomebound.demoSeconds=20 -jar Homebound3D.jar` prints `fps | cpu work ms` every 3 s.
  - The target is ≥ 120 fps with CPU work ≤ 6 ms in busy scenes.
  - VSync is on, and the display may be 240 Hz.
- **Gameplay regression:** `java -jar Homebound3D.jar --selftest` runs the headless 2D bot test and must print `SELFTEST PASS`.
- **Never** capture the user's desktop, and never kill all `java.exe` processes. Only use the in-game `hb.shots` tool.

## Quality bar
Hold the work to the standard of a cinematic, premium space game:
- physically based materials and HDR;
- bloom on emissives only, with no washed-out screen;
- filmic tone mapping;
- readable gameplay first: player, enemies, bullets and telegraphs must pop against every planet and nebula.

Be self-critical: an adversarial referee will audit your output.
