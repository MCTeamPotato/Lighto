# Lighto — colored light that plays nice with shaders

Minecraft has colored light sources: soul fire burns cyan, redstone lamps glow red, amethyst shimmers purple, ochre froglight is warm amber. Vanilla renders all of them as the same flat yellow-ish light. Lighto fixes that — **on the client only**, with **zero impact on your framerate**, and **without breaking your shaderpack**.

## Why it doesn't fight with shaders

Most colored-lighting mods rewrite the lightmap or the light engine itself. That's exactly the part every shaderpack replaces, so the two end up overwriting each other.

Lighto takes a different route: **brightness is still 100% vanilla.** Lighto only computes a _hue_ and multiplies it into the vertex color — the one channel that survives every pipeline, from vanilla to Emberbium to Emberlens shaderpacks. Result: colored light that looks identical with and without shaders, and no "why is my world flat white" surprises after installing a pack.

## What you get

**Every light has its own color**

49 vanilla light sources come pre-colored — torches stay neutral white (they're the baseline), soul torches and soul lanterns are cyan, lava and magma are orange, redstone lamps, redstone torches and both redstone ores are red, amethyst clusters are violet, respawn anchors are hot pink, all three froglights, sculk sensors and catalysts, sea pickles, crying obsidian, enchanting tables, end rods, beacons, conduits and more.

**Modded lights color themselves**

You don't need a patch for another mod's lamps. On every resource reload Lighto reads each light-emitting block's model, resolves the texture it glows with, and averages it into a hue — so Botania's glimmering flowers, Simply Light's illuminants, a lamp from a mod released tomorrow and the 400 mods of a kitchen-sink pack all come out with their own color. The result is softened to the same pastel range as the built-in table, and anything you set yourself always wins.

**Colored glass actually filters light**

All 15 stained glass colors and their panes tint the light passing through them. Put a green pane in front of a redstone torch and the light comes out **yellow**, not red — colors mix the way an additive light model should (red + green = yellow, cyan + red = white).

**Terrain, entities and particles**

Blocks, fluids, item models, held blocks, mobs, block entities, and particles all pick up the color of the light around them.

**Dynamic lights follow the same rules**

If you use CheapLighting, a glowing item in your hand or on the ground casts _its own_ color instead of plain white.

**Nothing to configure, plenty to tweak**

Works out of the box. If you want more control, the config has: master switch, tint strength, sky-light dilution (how much daylight washes the color out), entity tinting, particle tinting, and a mesh-rebuild budget.

## In-game color editor (optional)

With [NarutoUI](https://www.curseforge.com/minecraft/mc-mods/narutoui) installed you also get:

*   **Quick picker** — bind a key (none by default), look at a block or hold a block item, and a small panel appears. Change the color, the spread, and whether the block also acts as a filter. The world keeps running behind it.
*   **Full editor** — `/lighto editor`. Searchable block list, live color wheel, 0–15 block falloff preview, presets and recents, undo/redo, "suggest color from texture", batch-fill uncolored lights, and one-click **export to a resource pack**.
*   Every change applies instantly and auto-saves after a second. No restart, ever.

Without NarutoUI, Lighto still works exactly the same — you just edit colors through the config or a data pack.

## Make your own colors (data packs and resource packs)

The built-in color table is just a JSON file. Drop your own into any resource pack or mod:

```
{
  "colors": {
    "minecraft:soul_torch": "#4fd8ff",
    "#minecraft:candles": "#ffcc88",
    "mymod:glow_lamp": "#66ff99"
  },
  "filters": {
    "minecraft:red_stained_glass": "#ff0000"
  }
}
```

*   Keys can be a block id or a `#tag`.
*   Values can be a hex color, or an object with a `brightness` multiplier that controls how far the color travels (it never makes the block brighter).
*   `null` removes an entry; `replace: true` starts the table from scratch.
*   Works with modded blocks — if another mod adds a lamp, just give it a color.
*   Anything you don't list is derived from the block's own texture at load. Write an entry here to override that color, or `null` to force the block back to neutral white.

## How modded support works

Lighto does not ship a table per mod. When the resource pack reloads, it walks the blocks that emit light and have no color yet:

1.  Read the block's blockstate and follow its model, parents included.
2.  Resolve the model's textures (including `#variable` references) and take the particle texture. If that is a blank placeholder — which is what block-entity models use — fall back to the brightest texture the model references, then to `textures/block/<block path>.png`.
3.  Average the texture's colored pixels, weight the brighter and more saturated ones higher, and soften the result.

The same code powers "suggest color from texture" in the editor, so the two always agree. Blocks whose texture is missing or colourless stay neutral white, and nothing is written to disk — a mod update or a different texture pack is picked up on the next reload.

## Performance

Colors are baked into the chunk mesh when it's built, so **the per-frame cost of terrain rendering is zero.** The only work happens when something changes:

*   Section load with lights: well under a millisecond for normal terrain
*   Placing or breaking a light: a fraction of a millisecond
*   Dragging the color picker: a few milliseconds, only while you drag
*   Resource reload (startup, pack switch, F3+T): one pass over the light-emitting blocks — about 2.4 s on a 400-mod pack, on the reload thread, behind the loading screen
*   Standing still: nothing

## Compatibility

*   Client-side only. Servers don't need it; it's safe to join vanilla or modded servers.
*   **Any modded light source** — colors are derived from the block's own model and texture, so a mod works without waiting for a Lighto update.
*   **Emberbium** — deeply integrated (chunk meshes, fluids, and a dedicated page in the video settings).
*   **Emberlens** (Iris/Oculus fork) — compatible; colors ride on vertex color, so the pack's composition chain is untouched. Complementary, BSL, Photon and friends keep their look.
*   **CheapLighting** — dynamic lights get colored too.
*   **NarutoUI** — optional, only needed for the in-game editor.
*   Other Sodium-family renderers: Lighto hooks Emberbium's pipeline, so heavy combinations may need a compat pass — please include your mod list in any bug report.