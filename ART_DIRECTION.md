# HOMEBOUND: Art Direction

## 1. Style

**"Cinematic NASA realism + neon arcade."** The game has two visual layers, and each has its own job:

| Layer | Look | Why |
|---|---|---|
| **World (backdrop)** | Photo-real, physically lit planets and moons rendered as true 3D spheres. Their textures follow the real bodies: Jupiter's belts and Great Red Spot, Saturn's Cassini Division, Earth's continents and night lights. Behind them sit a deep nebula and parallax stars. | This is the learning layer. Players should recognise the real worlds. |
| **Gameplay (foreground)** | Premium hard-surface and bio-mechanical 3D models, physically shaded and baked to sprites: the steel ship, dark-chitin aliens, the boss and lumpy asteroids. They carry emissive accents, layered effects (plumes, tracers, fireballs, smoke) and the HUD. | Readability at speed. Every touchable object has a dark readability outline and an emissive accent in its faction colour; nothing in the backdrop glows in the gameplay colours. |

The mix is deliberate. The realistic world is muted and sits behind the stars' parallax, and the arcade layer is saturated and emissive. The player always knows what is scenery and what can hurt them.

## 2. Graphics library and pipeline

- **Library:** Java 17, Swing + **Java2D** (`Graphics2D`, `BufferStrategy`). There are no external libraries, so the game is a single `java -jar Homebound.jar`.
- **Assets are generated in code.** No image files, no generated bitmaps, nothing to download. HUD, pickups and fallbacks are still drawn with `Path2D` shapes and gradients.
- **Gameplay models: `R3`, a small software 3D renderer used only at bake time.**
  - *Meshes:* procedural builders in `R3.Mesh`: lathe, revolve, bevelled plate, blob and displaced icosphere. They carry tangents for anisotropy. The models live in `Models` (ship, asteroids), `AlienModels` (drone, lancer, gunner, missile, escort) and `BossModels` (The Hollow Crown).
  - *Raster:* a visibility buffer (triangle id + barycentrics) with a z-buffer. Then:
    - a Sun shadow map with 3×3 PCF;
    - horizon-based AO on the depth buffer.
  - *Shading:* per-pixel procedural materials (`R3.Material` fills a `Surf`: albedo, metalness, roughness, anisotropy, clear coat, thin-film iridescence, sheen, translucency, cavity, bump, baked and overlay emission). Lighting is:
    - GGX with an anisotropic lobe, Smith G and Schlick Fresnel;
    - the Sun plus a prefiltered procedural environment (octahedral table per roughness level).
  - *Output:* ACES tone map, then sRGB, with 2–4× supersampling box-filtered to premultiplied ARGB, plus a dark readability halo.
  - *Two light rigs:*
    - `RIG` (ship, rocks): a bright camera-side sky dome so brushed steel has something to reflect.
    - `ALIEN` (aliens, boss): a dim violet dome, so chitin reads as wet black, never as grey metal close to the player's steel.
- **Emissive overlay layer:** every model can bake a second, emission-only image. At runtime it is composited with an animated alpha (engine heat with thrust, gunner maw charge, molten pulse, boss seams) at no extra bake cost.
- **Sprite sets (`Sprites`):**
  - *In-plane rotation sets* (the light stays fixed, so highlights stay glued to the Sun while the model turns). The nearest frame is drawn plus a small residual 2D rotation. Frame counts:
    - ship: 72;
    - drone, lancer, gunner head: 48;
    - gunner hull: 24 over its 120° symmetry;
    - boss turret ring: 12 over 45°;
    - boss body: one per damage state.
  - *Tumble sequences* for asteroids (24 frames, a random 3D spin axis per variant), played back with a cross-fade.
  - Translate-only draws snap to whole device pixels to take Java2D's fast blit path. White hit-flash masks are built lazily.
- **Background bake:** `Assets.start()` queues every set on a daemon pool (`min(4, cores−1)` threads, below-normal priority) in a progressive bit-reversed frame order. The ship goes first, then rocks, aliens and boss. A set becomes usable as soon as its first frame lands, and each draw has a vector fallback until then. The total is about 2.0–2.3 s on 4 threads and about 35 MB of frames. Nothing blocks the game loop.
- **Effect textures (`Fx`):** per-pixel generated and cached, and pre-built on the bake pool by `Fx.warmUp()`:
  - methane plume levels with shock diamonds;
  - tracers per weapon tier;
  - enemy plasma orbs;
  - 6-stage × 3-variant fireballs;
  - lit smoke puffs (pre-scaled per size bucket);
  - muzzle flashes;
  - a hex shield bubble.
  - Planets come from procedural equirectangular textures, mapped per pixel onto a lit sphere: `PlanetTex`, `Sphere`, `Planet`.
  - Baked sprites are transparent by construction, so they need no background removal and get no dirty edges.
- **Inspection tools:**
  - `java -jar Homebound.jar --snapshot DIR` captures every screen as a PNG.
  - **ImageMagick** (`magick montage`, `magick -crop`, `-filter point` zooms) builds contact sheets and pixel-level crops for the visual review loop.
  - `PlanetPreview` renders every body.
  - `java -jar Homebound.jar --artsheet DIR` bakes every gameplay asset and writes `contact_sheet.png`. The sheet shows ship angles, aliens, the boss damage states, every asteroid kind and size, and every effect texture, with bake time and memory. `ArtLab` (dev class) renders single-asset previews.
- **Image generation (MCP) / `rembg`:** these are not used. No image-generation tool is available in this environment, and a procedural pipeline keeps every asset consistent in light, palette and scale.

## 3. Closed palette

| Role | HEX | Use |
|---|---|---|
| Ink (background black) | `#05060C` | Base of every screen, dims and overlays |
| Paper (primary text) | `#EAF2FF` | Body text, numbers |
| Muted (secondary text) | `#A7B0D4` | Labels, hints |
| **Player / friendly** cyan | `#36E2FF` | The ship's engine, shield, Lena's comms, UI focus |
| Power 2 green | `#6BFF8E` | Weapon tier 2 |
| Power 3 gold | `#FFC94A` | Weapon tier 3, power cores, Kofi's comms |
| Power 4 lavender | `#A98BFF` | Weapon tier 4 |
| Power 5 white | `#F4F0FF` | Weapon tier 5 |
| Repair / Houston green | `#5CFF9D` | Repairs, mission control |
| **Danger** red | `#FF3D5A` | Enemy warnings, boss, damage vignette |
| Danger pink | `#FF4FA3` | Enemy bullets |
| Danger orange | `#FF8A2A` | Explosions, missiles, lava |
| Alien violet | `#9B6BFF` | Alien tech, crystal asteroids |

**Rules:**
- Danger colours (red, pink, orange) are never used for the player's shots.
- The player's colours (cyan, then each weapon tier's colour) are never used for enemy fire.
- Planets use their real colours, kept below the gameplay layer's saturation and brightness.

## 4. Scale and grid

- **Logical resolution:** 1280×720, letterboxed to any window size, with no tile grid. The game is free-flight.
- **Sprites:**
  - Ship HALCYON: about 66 px long, from bell exits to nose tip (collision radius 14, unchanged).
  - Drone: radius 13. Gunner and lancer: about 30–40 px.
  - Asteroids: radii of 15, 29 and 52 px. The 3D silhouette stays inside the collision circle and its lumps.
  - Boss: about 260 px across the spires (rotating turret ring of radius 60).
- **Bodies:** background radii run from 60 px (Phobos) to 225 px (Jupiter); Earth is 300 px in the finale; codex icons are 20–40 px.
- **UI:** the font is Bahnschrift (fallback Segoe UI, Arial). Labels are at least 12 px, with headlines at 40–92 px and letter-spaced.

## 5. Lighting

- **One key light for everything:** the Sun, from the **upper left and front**, as the screen-space direction (−0.55, −0.45, 0.7). Planet terminators, asteroid shading, ship highlights and enemy bevels all agree with it. Because rotation sets are baked per angle with the light fixed, highlights and shadows stay on the Sun side whichever way a model faces, and self-shadows come from the shadow map.
- Planets with an atmosphere get a Fresnel rim in their atmosphere colour. Earth's night side shows city lights.
- The gameplay layer adds an **emissive glow** (cached radial sprites) to engines, bullets, pickups and enemy cores. Glows never sit on scenery.
- **Materials by faction:**
  - *Player, HALCYON (original design):*
    - a stainless-steel lathe hull with brushed anisotropic reflections, ring weld seams and soot or heat tint toward the aft;
    - a black hex-tile heat shield on the port side;
    - forward and aft flaps on hinge fairings;
    - a lit crew-window band;
    - RCS pods;
    - three regeneratively cooled engine bells whose lips glow with thrust.
  - *Aliens:* iridescent dark chitin with a clear-coat wet sheen, bone blades and organ glands, with magenta (`#D65CFF`) and red (`#FF3D5A`) veins and seams on the emissive layer.
    - Drone: a compact kamikaze dart with mandibles and a red eye.
    - Lancer: a needle silhouette with a bone lance; its tip charge glow and a wide red telegraph band read the dash.
    - Gunner: a three-claw armoured dome with a ribbed turret whose maw glows before it fires.
  - *Boss, The Hollow Crown:*
    - a lattice crown frame with 12 armour plates and 10 gold-tipped spires;
    - a rotating turret ring with domed pods;
    - a slit-pupil eye coloured by phase (gold, then orange, then red);
    - damage states: plates tear off to show orange breach veins, and spires snap to glowing stumps.
  - *Asteroids:* an ellipsoid shape with fbm lumps and crater bowls with raised rims.
    - ROCK: dusty regolith.
    - ICE: glassy blue with frost patches and translucency.
    - CRYSTAL: dark rock with glowing violet veins and protruding prisms on large rocks.
    - MOLTEN: a black crust with pulsing lava cracks.
- **Damage feedback:** a white flash sprite on hit, a red edge vignette at low hull, a screen-shake trauma model and a hit-stop on big kills.

## 6. Particles and motion

- **Particle types:** spark, dot, smoke, glow, shard, ring, **fire** and **flash**, from a pooled array (≤ 3,500). Explosions use the victim's own colour plus a hot core, and are layered as:
  - a turbulent fireball core and lobes that cool from white-hot through the victim's colour to deep red and smoke;
  - sparks with white-hot cores;
  - two-tone debris shards with a lit edge;
  - a double-stroke shockwave (wide faint plus thin bright);
  - lingering lit smoke.
- **Ship effects:**
  - per-bell methane plumes (bluish-white, with shock diamonds whose length and count scale with thrust, plus flicker);
  - bell-exit exhaust sparks;
  - RCS puffs from the nose and aft quads on hard turns and on dash;
  - a directional muzzle flash in the weapon-tier colour;
  - a hex shimmer shield bubble.
- **Shots:**
  - Player: tracers with a white-hot head and a coloured tail in the tier colour.
  - Enemy: pink or red plasma orbs with a hot core and a halo.
  - Seeker missiles: a baked steel body with a cyan nose.
- **Warp transition between waypoints** (2.4 s): the stars stretch into light streaks. The last world sweeps past the camera and grows, and the next one approaches from far away.
- **Easing:** easeOutCubic for entrances, easeOutBack for cards and panels, and no linear UI motion.
- **Timing:** a fixed 120 Hz simulation step.

## 7. UI

- Skewed parallelogram buttons with a colour bar. The focused button gets a white text glow, an accent gradient and a chevron.
- **Comms panel** for the story: a portrait of the helmet (or the Houston antenna), a speaker strip in the speaker's colour and typewriter text.
- **Scan card** at each new world: real data in a compact bottom-left panel with a live 3D icon. It auto-hides and can be reopened from Pause and the Astro-Log.
- **HUD:**
  - Top-left: hull and weapon.
  - Top-right: score and chain.
  - Top-centre: leg and waypoints.
  - Bottom-right: **distance home and light delay**.
  - A soft top scrim keeps the text legible.
