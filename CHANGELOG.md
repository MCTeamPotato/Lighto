# 1.1.3

Modded light sources now color themselves, and the bundled per-mod tables are gone.

### Added

- **Colors derived from the mod's own textures.** On every resource reload, every block that emits light but has no table entry gets a color computed from its model: the blockstate is followed to its model, the model's textures are resolved (parent chains and `#variable` references included), and the particle texture — or, when that is a blank placeholder, the brightest texture the model references, or finally `textures/block/<block path>.png` — is averaged and softened to the same pastel range as the built-in table. Colors follow resource packs, cover mods installed after this build, and need no per-mod JSON at all.
- **Derived colors are a real table layer.** They sit below the resource-pack and user layers: a block or `#tag` entry always wins, a block you removed stays removed, and `replace: true` turns derivation off. The editor shows them as built-in colors, so its suggestion and the automatic color cannot disagree.

### Changed

- **The 79 bundled tables are removed** — 1,773 entries, about 20 KB. They were a snapshot of what the derivation now produces at runtime and went stale as soon as a pack updated one of those mods.
- **The editor's suggestion and the automatic table share one implementation** (`TextureColors`), so the same texture cannot yield two different colors depending on which path asked.
- **`docs/curseforge.md`** now documents the automatic modded support alongside the manual table workflow.

### Notes

- Derivation runs once per resource reload on the reload thread. On a 400-mod pack (All the Mods 9) it takes about 2.4 s, hidden behind the loading screen; the client tick is never blocked.
- Blocks whose texture is missing, fully transparent or colourless are left uncolored and keep neutral white light.

# 1.1.2

Colors for 79 more mods out of the box, a suggestion path that no longer reads blank placeholder sprites, and two small fixes.

### Added

- **Bundled colors for 79 mods, 1,773 emitter entries.** Every table was generated from the mod's own block textures and is loaded through the same `assets/*/lighto/*.json` path as the built-in one, so a pack running any of these mods — Botania's glimmering flowers, Simply Light's illuminants, Tinkers' and Thermal's molten blocks that have a block model, additional lanterns, and so on — gets colored light without touching a config. Entries for mods that are not installed are ignored quietly, so the extra tables cost nothing on a small instance.
- **`scripts/gen_mod_light_colors.py`.** Reads `lighto_light_emission.json` (dumped by the new `LightEmissionDetection` dev helper), resolves each emitting block to a texture through its blockstate → model chain, weights the pixels by `saturation² × value × alpha` — the same weighting the in-game suggestion uses — normalizes the result, softens saturation by 0.8 and writes one JSON per namespace. `--mode merge` (the default) only adds missing entries, so a hand-tuned table survives a re-run; `--pick brightest` uses the brightest texture of the model instead of its particle sprite, and `--verbose` prints the texture chosen for every block.
- **11 vanilla emitters that were missing**, among them the sculk sensor, calibrated sculk sensor and catalyst, sea pickle, nether portal, ender chest, dragon egg and `light`. `redstone_ore` and `deepslate_redstone_ore` share the red of the torch and lamp.

### Changed

- **A suggestion is no longer taken from a blank sprite.** Blocks drawn by a block entity point their particle texture at a fully transparent placeholder, so the averaging saw zero pixels and fell back to a warm white — Twilight Forest's moonworm, for example, suggested a flesh tone. The suggestion now falls back to `textures/block/<block path>.png` from the resource pack, and returns no suggestion at all when neither texture has a visible pixel, instead of a misleading neutral one.
- **Unknown blocks in a color table no longer warn per entry.** With tables for 79 optional mods in the jar, an instance running only a few of them logged a warning for every unused entry on each resource reload — around 1,500 lines. The count is now reported once at debug level.

### Fixed

- **Toggling colored light always runs outside the caller's stack.** `LightoRuntime.onEnabledChanged` now hands the rescan and mesh invalidation to `Minecraft#execute` unconditionally. A call on the client thread used to run the whole rebuild inline, in the middle of whatever triggered the change.
- **Closing the full editor opened from the quick panel returns to the game.** The panel passed the current screen as the editor's parent, but the panel can be opened over the HUD where that screen is not where the player came from; the editor now opens without a parent screen.

# 1.1.1

Internal structure pass. No config, command, resource-pack or rendering behavior changes.

### Changed

- **Package split.** `color` is now `table` (color data, merging, persistence) and `light` (the propagation field). `editor` is now `edit` (UI-free editing logic) and `ui` (Modern UI / NarutoUI screens). `render` holds only vanilla-safe sampling, and Sodium-specific code lives under `compat.embeddium`.
- **Large classes split by responsibility.** `LightoClient` became `ClientEvents` / `LightoRuntime` / `ChunkWorkQueue` / `MeshRebuilder` / `BlockRefresher` / `QuickColor`. `ColorLightEngine` became `LightField` / `CellMeta` / `Propagator` / `FilterTint` / `Seeder` / `SectionBorders`. `LightoCommand` became one class per subcommand group.
- **Color table publication is one atomic snapshot** instead of three volatile maps, so a reader can no longer see an emitter from one merge and a filter from another.
- **API registrations are copy-on-write**, so the mesh thread can read them without locking.
- **Dynamic lights go through a `DynamicChroma` SPI** with a static no-op fast path, so an install without CheapLighting does not pay an interface call per vertex.

### Fixed

- **Dragging the quick-panel color wheel could crash on release.** `EditorState.addRecent` used `IntArrayList.removeInt(rgb)`, which removes by index; the color value was far outside the 16-entry list. It now removes by value.

# 1.1.0

Finer color resolution, budgeted table edits, presets, and two rendering gaps closed.

### Added

- **5 bits per channel.** Every cell now carries 32 levels per channel instead of 16, still packed into one `short` (15 bits used). The decay still steps 2 units per block, so the reach stays at 15 blocks; the extra resolution goes into the gradient itself, which shows most in dim light and on large flat walls. The normalization LUT grows from 16 KB to 128 KB; per-section storage is unchanged.
- **Color presets.** `natural`, `fantasy` and `noir` ship in the jar under `assets/lighto/presets/`. `/lighto preset list` lists them, `/lighto preset apply <name>` replaces the user table (backing the old one up first), and `/lighto preset reset` restores that backup. A same-named file in `config/lighto/presets/` overrides a built-in preset, so a pack can ship its own without rebuilding. Presets only carry colors and filters; they never change `brightness`, `strength` or `sky_influence`.
- **`tint_shadow_pass` (default `true`).** Turn it off to keep entities neutral in an Iris/Oculus shadow pass while the lit scene stays colored. The check links the Iris API directly and is gated by an early mod-list test, so an install without Emberlens/Iris never loads the class.
- **Vanilla fluid tinting.** Without Emberbium, water and lava surfaces now pick up the color of the light around them like blocks do. The sample is taken once per fluid block, and the active sample is thread-local because the shared renderer is used by the chunk-build workers.

### Changed

- **Color-table edits are budgeted by time, not by position count.** The refresh queue now gets 2 ms per client tick instead of a fixed 4096 positions. The batch starts at 32 and adapts between 8 and 512 depending on how long the previous one took, and scanned positions are sorted by distance so what you are looking at updates first.
- Docs updated for the 5-bit layout, the new refresh budget, presets, the shadow-pass switch and the vanilla fluid path.

### Fixed

- **Large color-table edits no longer freeze the client.** Editing a table with thousands of emitters used to spend 85–145 ms in a single tick; the time budget spreads the work over ticks and shrinks the batch when one runs long.

### Notes

- A single dense `recolorAll` batch is still atomic, so an extremely dense edit can overrun the 2 ms budget once; the following batch adapts down.

# 1.0.2

### Fixed

- **Entities were tinted from the wrong position.** `EntityRenderDispatcher#render` receives coordinates relative to the camera, and the entity tint was sampling the light color with those coordinates as if they were world coordinates. In practice the tint was read from the blocks around the world origin at `entityPos - cameraPos`, so it changed with the camera angle and painted players, mobs and their capes with whatever color the world origin happened to be lit with (a green hue in a lush cave or under a green light). The tint is now sampled at `Entity#getLightProbePosition`, the same cell the entity model takes its vanilla light from, so it follows the entity and matches the light it is rendered with.

# 1.0.1

Performance and correctness pass on the colored light data layer. No API, config or resource-pack changes.

### Fixed

- **Turning colored light off now really turns it off.** `enabled = false` only stopped the tinting before: chunk scanning, light propagation and chunk rebuilds kept running in the background. All of that work is now skipped while the feature is off, and the tint that was already baked into chunk meshes is rebuilt away immediately instead of staying on screen until those chunks happen to be rebuilt anyway.
- **Turning it back on rebuilds the data right away** from the chunks that are loaded at that moment, so colors no longer take a while to show up again.
- Chunk unload no longer walks the light volume of a column that is about to be discarded. The whole column leaves the storage first, so only the sections that stay loaded are cleaned up.

### Changed

- Chunk load/unload light work is now queued and spread over client ticks with a per-tick budget instead of running inside the packet handler. Crossing chunk borders in a lava-heavy Nether used to cost 10-20 ms per event, which showed up as a frame spike every time you moved.
- Queued chunk scans are served before unload cleanups, so newly visible terrain gets its colors first.
- The scratch list used by the unload cleanup is a compact array instead of a hash set that kept paying for its historical peak size on every clear and every iteration.
- `/lighto status` also reports `scans=` and `repairs=` (the two new queues), which is what to look at when reporting a stutter.

### Notes

- Sprinting through a large lava sea for a long time can make the cleanup queue fall behind: colors at the edge of the render distance may lag for a moment and catch up within a few seconds once you slow down.

# 1.0.0
- Initial release.
