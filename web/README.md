# Shapewright Web

Browser version of the Shapewright generators, palette tools and designers, for working on schematics outside the game and importing them later. Hosted as a static site (nginx in Docker on rig). Emphasis: performance and features.

Source of truth for behaviour is the Java mod in `../common/src/main/java/io/github/watdafawx/shapewright/` (`shape/`, `palette/`). The web code is a port, checked cell for cell against the Java output.

## Rules for every module

1. **No objects per block.** Cells are `Int32Array` of x,y,z triples. Voxel grids are typed arrays. Never `Map<string, ...>` keyed by `"x,y,z"` in hot paths; use packed integer keys or flat arrays.
2. **Same results as Java.** Port the algorithm exactly (same rounding, same iteration order where it affects output). The golden fixtures decide.
3. TypeScript strict. No `any` unless commented. No runtime dependencies beyond `three` and `fflate`.
4. Generation runs in a Web Worker; the UI thread only renders and edits parameters.
5. Each module has tests in `tests/` (vitest). `npm test` and `npm run typecheck` must pass.
6. Do not edit files outside your own folders. Shared contract: `src/gen/types.ts` (ask before changing it; additive changes only).

## Layout

```
web/
  fixtures/specs.json        dumped from ShapeType.java (committed)
  fixtures/golden.json       generated, gitignored (~30 MB): cells for ~700 cases
  src/gen/                   shape generators, modifiers, parts (boolean ops), Expr
  src/palette/               block palettes, patterns, suggestions, surface palettes
  src/io/                    NBT, structure .nbt, .litematic, Shapewright JSON, schema version, web-only features
  src/render/                three.js voxel viewer
  src/ui/                    app shell, panels
  src/worker/                generation worker
  public/blocks/             block atlas + blocks.json (built by scripts/build-blocks.mjs)
  tests/
```

Regenerate fixtures (from the repo root, Git Bash or PowerShell):
`WEB_FIXTURES_DIR=web/fixtures ./gradlew.bat :common:test --tests "*WebFixtures*"` (PowerShell: `$env:WEB_FIXTURES_DIR='web\fixtures'; .\gradlew.bat ...`).

`golden.json` is an array of `{case, type, size, orientation, hollow, values, text, cells:[x,y,z,...], error?}`. `cells` is the exact output order of `ShapeGenerator.generate(p, 10000)`. Compare as sets first; then order if it matters for downstream code (it is sorted bottom layer first).

## Features (current)

- **Shapes**: every shape of the Java mod (`fixtures/specs.json`), searchable picker with generated icons, auto-built parameter controls. Number boxes take expressions (`10*2`, `(3+4)/2`, `-5`; Enter or blur applies, Esc reverts, Up/Down step). Drag sideways on a slider's label to scrub (1 step per 4 px, Shift x10, Alt x0.1 when decimals are allowed, Esc cancels, one undo step).
- **Parts outliner**: a main shape plus up to 16 parts, each its own shape with an operation (unite, subtract, intersect, exclude), offset, repeat, block override, name, hide, mirror. Multi-select, drag reorder, rename, context menu.
- **Groups**: up to 8 groups of parts (one level, no nesting). Members combine with each other first; the result then gets the group's modifiers, mirror, rotation about its pivot, offset and repeat, and joins the build with the group's own operation. A selected group has Rotation (X / Y / Z, same range and step as a part's turn) and Pivot (anchor dropdown, x/y/z offset in blocks, Reset) sections, and a small yellow cross in the 3D view marks the pivot.
- **Tool rail**: a left rail mirrors the viewport tools (Move / Rotate / Scale, Sculpt) so they are one click away; the gizmo and sculpt bars show beside the view. In sculpt editing a ring on the hovered face shows what the active tool will touch: a disc of the brush radius for Fill / Erase, a line for Knife and Loop cut, the face cell for the face tools.
- **Gizmo and modal transforms**: drag the arrows (or the corner squares for two axes), rings and cube, or, with the **Blender** navigation preset, press G / R / S with the pointer over the view: the object follows the mouse until a click (X / Y / Z constrain, digits type an exact value, Enter or click commits, Esc or right click cancels; keys the modal does not use, such as the view presets, keep working). With the Classic preset G / R / T only switch the gizmo tool and nothing follows the mouse. Moves follow the cursor even when the main shape is turned (the viewport corrects the offset from the generated frame). On touch, a second finger cancels a gizmo or sculpt drag so pinch and pan work.
- **Align to other objects**: a selected part or group has an Align section: pick a target (Main by default, any other part or group) and press Min / Center / Max (faces or middles line up) or Touch- / Touch+ (sit against the target's low or high side, no overlap) per axis, or Center all. Each click is one undo step ("Align Wing to Tower: center X"). It uses the latest build's boxes and is disabled with a reason while the build is pending or the object is hidden or empty.
- **Snap to objects**: while dragging in the view (arrows, corner squares, or G), the moved part or group snaps to faces and centres of other objects within 2 blocks. Thin magenta frames show what lined up and the readout says "snapped: X face". The Snap toggle in the gizmo bar (on by default, remembered) turns it off; hold Alt to skip it for one drag. Typed modal values are never snapped, and snapping is off while the main shape is turned.
- **Multi-select**: Shift / Ctrl / Cmd-click in the view or in the outliner selects several parts and groups; the gizmo moves them together. A click inside a group's box (a repeat or mirror copy) selects the group.
- **Rotate / scale a group**: with a group selected the Rotate rings (or R) turn it about its pivot (the rings sit at the pivot; 15° steps, 5° with Shift; writes the group's rx/ry/rz), and Scale (or S) edits a Stretch modifier in its modifier stack (made at the top when the group has none and removed again at 1x; the game supports it). Several selected objects now turn and scale too: see **Scale and multi-object transforms** below.
- **Scale and multi-object transforms** (Move / Rotate / Scale gizmo, G / R / S keys, and the Transform section of the Properties panel):
  - **Where a scale is written**: a shape with a Size slider scales *uniformly* through Size (as before). Everything else, and every per-axis scale, goes through a **Stretch** modifier in the object's own stack: sculpt, text and schematic shapes have no size, so they always use it. A shape's Stretch is added as its *last* modifier (it scales the finished result), a group's at the top; an existing Stretch (on or off) is edited and switched on, and a Stretch the gesture made is removed again at 1,1,1. Range 0.1 to 4 per axis; the base stays put (Stretch keeps the lowest layer and centres x / z). A non-neutral scale needs a free slot: with a full 8-modifier stack and no Stretch the scale is refused ("Modifier stack is full").
  - **Gizmo**: the centre cube scales all three axes; the three coloured handles stretch one axis (hold Shift for the other two). With the Blender preset, **S** then **X / Y / Z** (Shift+X = all but X, same key again clears), type a factor or drag. Axis scales follow the *world* axes, so they need an unturned object or quarter turns (an object turned at another angle scales only uniformly: the cube, or S with no axis). The readout shows `Scale X 2 · Y 1 · Z 0.5` or `Size 18 (uniform)`. One undo step per gesture (`Scale part 3`, `Scale group Wing`, `Scale 3 objects`).
  - **Transform panel** (main shape, part, group): Scale X / Y / Z are the object's Stretch along its own axes (typed, exact, 4 decimals), **Lock proportions** (remembered; one axis edit scales all three with the same ratio and stops where an axis would leave 0.1 to 4), **Dimensions W / H / D** in blocks (world axes), **Reset scale** (removes the Stretch only). Typing a size stretches the shape from its measured box, re-measures and nudges up to 5 rounds until the box matches (a rounded result can be a block off, then the panel says "Closest size is N"); one undo step. A group's box ignores the group's own mods, so its size is shown as the unscaled box times its scale (marked as an estimate) and set in one step. The panel's Scale boxes always write the Stretch, never Size.
  - **Linked copies**: a linked group or part keeps its modifiers from the original, so its own scale is stored apart as `Group.instanceScale` / `Part.instanceScale` (`[x, y, z]`, local multipliers, deleted at 1,1,1) and does not change the resolved `mods`. It becomes one final Stretch after the resolved stack, so it needs a free modifier slot on that resolved stack. It is saved with the project and expanded in `src/gen/instances.ts`.
  - **Several objects** (Shift / Ctrl-click, or the outliner set): Rotate and Scale now work. All objects turn / scale about ONE shared pivot, the middle cell of their joint box (a yellow cross marks it; the gizmo sits there). Each object's own turn becomes `Qᵀ·Rw·Q·R_old` (Q = the turns above it: the main shape's, and a group's for its members) decomposed back to rotate_x/y/z (rx/ry/rz for a group), and its offset orbits the pivot. A part inside a selected group rides with the group. The result is exact for quarter turns when box centres line up; a turned part keeps its lowest layer and a scaled shape anchors on its base, so the viewport then asks for the boxes of the finished build and nudges each object's offset onto where it should be (a few rounds; the drop waits for the last frame). The Transform panel has a typed Turn (axis + degrees) and Scale (×X ×Y ×Z, locked or not) for the selection; both run the same loop and land as one undo step. Per-axis scale needs every object unturned or at quarter turns, and every object needs a modifier slot, otherwise nothing is written.
  - Code: pure logic + tests in `src/ui/scaleLogic.ts` / `tests/scale-logic.test.ts` and `src/ui/multiTransform.ts` / `tests/multi-transform.test.ts`, panel `src/ui/transformPanel.ts`, gizmo and modal routes in `src/ui/partGizmo.ts`, `src/render/gizmo.ts`, `src/ui/modalTransform.ts`.
- **Groups in the outliner**: drag rows to reorder parts, drag parts into or out of a group (they keep their place in the world), rename, hide, duplicate. Swapping a grouped part with the main shape moves it out of its group and keeps the other groups.
- **Instances (linked copies)**: Duplicate as instance (Alt+D, the outliner row's right-click menu, or the link button in the properties header) makes a copy of the main shape, a part or a group that stays linked to the original. Ctrl+C and Ctrl+V paste the selected main shape as an independent part. See "Instances" below.
- **Modifier stack** (Blender style, up to 8 per shape or group): mirror, array, radial, extrude, hollow, smooth, stretch, taper, twist, bend, shear, wave, grow, noise, decimate. They run top to bottom and can be switched off, reordered and duplicated. A modifier whose output or work would be too big is skipped by the generator; its row then shows "Skipped: output too big (reason)".
- **Sculpt**: free voxel editing (see below).
- **Scene (environment)**: the Scene button in the viewport toolbar picks a backdrop: None (flat theme colour), Studio (soft gradient and vignette, follows the light / dark theme), Day sky (sun, drifting clouds), Sunset, Night (stars and moon) or Space. Ground adds a floor under the model that fades into the horizon, with a soft contact shadow; fog touches only that floor, never the model. Animate clouds lets Day and Sunset clouds drift at a low frame rate (only while the view is shown and the system does not ask for reduced motion). Sun height moves the sun (or moon). One cheap fullscreen pass drawn first: picking, grid, gizmos, slices, screenshots and the orthographic view keep working. Remembered per browser. If the GPU refuses the shader the view falls back to the flat colour (console warning).
- **Clay view**: the Clay toggle (or Z with the pointer anywhere outside a text field; Ctrl+Z stays undo) hides textures and shows the shape in one neutral matte colour, shaded by face direction (top light, sides mid, bottom dark). The Scene popover picks the style: Clay, By part (each part in its outliner dot colour, pastel; block grids without part info get one colour per block type) or Normals. Instant: a material swap, nothing is re-meshed; edges, wire, slices, block highlight and hover keep working. Remembered per browser.
- **Navigation presets**: Classic (left orbit, right pan, middle dolly) or Blender (middle orbit, Shift+middle pan, wheel zoom, left selects). Choose in the View menu; remembered per browser. On narrow screens the side panels are drawers; tap the dimmed view to close them.
- **Palette, designers, rooms, tools, fit**: block palettes and patterns, tiling designers, room composer, schematic tools (boolean, array, voxelize...), fit-to-area.
- **Designers** (`src/designers`, checked cell for cell against `FloorDesigner` / `WallDesigner` / `CeilingDesigner` by `tests/designers-golden.test.ts` and `fixtures/designers.json`): Java styles take the Java sizes, any parity (floor and ceiling 5..81, wall bay 5..35 wide and 7..35 high; an even side has its centre between two blocks); web-only styles keep 5..129. **Composed Room** (`FloorDesigner.Style.COMPOSED`, `floorComposed.ts`): `FloorConfig.composer` `{field, frame, focal, hiddenLighting, lightSpacing?}` (absent = the layers `ComposerConfig.fromSeed(seed)` gives, like Java); the designer panel shows Field, Frame, Focal point and Lights for it. Floor grid value **5 = WEAR** (worn base, only a WEATHERED field): not a palette slot, built from a look-alike of the Base block (`wear.ts`, `SurfaceSwaps.wornFrom` over the loaded block colours; the Base block itself when none is close). `floorStyles` is append-only because web RNG seeds use the index, so COMPOSED (web index 20) seeds with its Java ordinal 14 (`floorSeedOrdinal`). Regenerate the fixture with `$env:WEB_FIXTURES_DIR='web/fixtures'; .\gradlew.bat :common:test --tests '*WebFixtures.dumpDesigners*' --rerun`.
- **Import / export**: structure `.nbt`, `.litematic`, `.schem` in; `.nbt`, `.litematic` out; preset `.json`, EBS1 share code (shape only, for the game) and `P1.` / `#p=` project links (shape, palette, seed).
- **Export warning**: the Export panel names the web-only features in the current shape ("The Shapewright mod ignores: modifiers, groups (web only).") because the game ignores them.

## Instances (linked copies, web only)

An instance is a copy of the main shape, a part or a group that follows its original (`src/gen/instances.ts`, UI in `src/ui/instanceOps.ts` and `src/ui/parts.ts`).

- **What is the instance's own**: offset, operation, repeat, hidden, mirror and name. A part instance also keeps its own size (its scale) and turn (Rotate X/Y/Z); a group instance keeps its own rotation, pivot and scale. Local scale adds a Stretch after the inherited modifiers and occupies one modifier slot.
- **What follows the original**: everything else. For a part: shape type, settings, orientation, hollow, schematic, sculpt, path, modifiers, and also its **block and camo** (there is no per-instance block). For a group: its member parts (with their offsets, operations and blocks) and the group modifiers. Edit the original and every instance changes with it.
- **UI**: instance rows have a link icon in the outliner and are named "<original> (instance)". The properties show "Linked to <original>" with Select original and Make unique; the fields that come from the original are hidden there. A click on an instance group's member selects the group. Add members to the original group. Scaling a linked group affects that copy.
- **Make unique** cuts the link: the object keeps what it shows now as its own copy (one undo step).
- **Deleting an original**: its instances keep their geometry. The first instance (in list order) becomes the new original and the others follow it. A link to a missing or looping target, for example in a hand-edited file, is repaired the same way when the file loads.
- **Limits**: links always point at an original (an instance of an instance links to the same original). The usual caps apply: 16 parts (an instance group's member copies count), 8 groups. Creating an instance that would go past them is refused with a message. If a later edit of the original adds more members than fit, the instance gets as many as fit, and its outliner row says how many are missing.
- **Mod export**: the design `.json` and the EBS1 code are written with every instance expanded into a plain copy, so the game builds exactly what hand-made copies would give. The links (`id`, `instanceOf`) are kept only in web project files (autosave, presets, `P1.` / `#p=` links). The export warning says so.

## Private schematic library (optional)

A browser for a personal collection of schematics (the **Library** button in a Schematic shape's panel, and the folder button in the Parts header). It exists only where the files are mounted: the app probes `/schematics/index.json` once at startup (a HEAD request that must answer JSON) and keeps every Library button hidden when it is missing, as in dev and public builds.

**The collection is private (paid builds). It is never committed to git and never baked into the Docker image.** `web/public` holds none of it, and `docker/nginx.conf` serves it with `alias` from a read-only volume.

- Layout: creator folders with build sub-folders holding `.schem` / `.litematic` / `.nbt` files, preview images (`cover.png`, or an image named like the file), and optionally `_build.json` (`creator`, `build`, `post_url`); loose files in the root count as "Loose files".
- Index: `node scripts/build-schematic-index.mjs [libraryRoot] [--out file]` walks the folder (default `G:/Storage/shapewright-schematics`) and writes `<root>/index.json` (`{version:1, generated, items:[{id, name, creator, folder, file, ext, bytes, preview, url}]}`). Files over 128 MB are skipped with a note. It only lists files; sizes in blocks appear after an import. Builds with no image of their own fall back to `thumbs/<id>.png`, an isometric render made by `npx vite-node scripts/build-schematic-thumbs.mjs -- [libraryRoot] [--force] [--shard i/n]` (reads each schematic with the app importer, up to 400M voxels, writes only `<root>/thumbs`, skips existing, lists parse failures; ~1 min for 2200 builds). Run the thumbs script, then the index script. Re-run the index whenever the collection changes (the browser caches the index for the session; nginx for an hour).
- Deploy: `docker/compose.yml` mounts `G:/Storage/shapewright-schematics` at `/usr/share/nginx/schematics` (read-only) and `docker/nginx.conf` serves it at `/schematics/`. Compose is not part of the image, so the volume path is a deployment setting.
- UI (`src/ui/schematicLibrary.ts`, logic in `schematicLibraryLogic.ts`): search, creator filter, 60 cards at a time with "Show more", lazy preview images. Picking a card offers **Use for this shape** (from a shape's panel; the file is added to your imported schematics and set on that shape or part only) and **Add as new part**. Picking the same file again reuses the earlier import. `minecraft:__reserved__` filler is read as air.

### Palette from a schematic (`src/palette/fromSchematic.ts`)

**Palette from schematic** (Schematic shape panel) and **Use as palette** (Library dialog; the file is read in the worker only and dropped again, never added as a part) set the project palette from a schematic's real blocks, one undo step ("Palette from schematic: name"). The worker counts blocks (`schematicCounts` request); the UI thread builds the palette.

- Palette: air, cave/void air and `__reserved__` are ignored. Stairs, slabs, walls, fences, fence gates, trapdoors, doors, panes, buttons, pressure plates, signs and carpets merge into their full block when the catalog has one (oak_stairs -> oak_planks, glass_pane -> glass, white_carpet -> white_wool). A block that is not a full cube in the catalog and has no full base (lantern, torch, flowers, unknown modded blocks) is dropped from the palette (the toast counts them); its cells still use the real block when the shape has Saved blocks. Top 16 by count (under 0.5% left out once 3 are kept), weight 1..20 proportional to count, band kept, pattern from `patternFor` (2 blocks CHECKER, a pure light/dark ramp GRADIENT, else RANDOM).
- Theme roles, from where each cell sits (height measured over solid cells): ACCENT = glass / lantern / torch / lamp / glowstone / shroomlight / froglight / candle / beacon by name; BASE = lowest max(1, ceil(15%)) layers; ROOF (slot SECONDARY) = air above and at least 40% up; TRIM = open on two or more of the x / y / z axes (corners, wall tops, door and window frames); WALL (slot PRIMARY) = the rest. Slots are [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]. Each slot takes the most common merged block of its role not used by an earlier slot (order: walls, roof, base, accent, trim); with no glass/light the accent is the most saturated block among the rarer half; empty slots are filled with catalog blocks near the found colours via `themeFromColors`. Shapes have no theme, so the five blocks are offered in the Designers and Rooms theme lists as **From schematic: name** (this session only).

## File format and generation order

### Files and versions

A project file is `{ "v": 1, "name", "seed", "palette", "shape" }` (`serialize()` in `src/ui/store.ts`); autosave and named presets also carry PATH control points (`path`, `partPaths`). A design file / EBS1 code holds only the shape object (`encodeShape()` in `src/io/presets.ts`): `type, size, orientation, hollow, sizing, schematic, values, center_block?, parts?, groups? (each: `id, operation, x, y, z, name?, repeat?, hidden?, mirror?, mods?, rx?, ry?, rz?, pivot?, instanceOf?`), mods?, sculpt?, name?, hidden?, mirror?`. `SCHEMA_VERSION` (`src/io/schema.ts`) is 1. A missing `v` counts as 1. `checkProjectVersion()` rejects a larger number with "This file was made by a newer Shapewright (version N)", so an old build never half-reads a new file. Unknown modifier kinds and unknown fields are dropped on read, not preserved.

### Generation order (`generate()` in `src/gen/index.ts`)

For one shape (the main shape, or a part's shape), `single()`:

1. Base voxels: the shape generator (`buildShape`), or the schematic's cells, or the decoded sculpt. Orientation is part of the generator.
2. Built-in deform sliders (`applyModifiers`: twist, taper, shear, bend, wave, grow, noise, decimate).
3. The modifier stack (`applyMods`), top to bottom. Disabled ones are skipped. A modifier over its size or work limit is skipped and listed (`applyModsChecked`).

Then, in `layout()`:

4. The main shape is mirrored across its `mirror` planes (unless hidden). Hidden shapes stay out of the build but keep their box.
5. Each part: its own shape (steps 1-3), its own turn (`rotate_x/y/z`), its offset, its `mirror`, then `repeat` copies around the depth axis through the main shape's centre.
6. Ungrouped parts become items in order. A group becomes one item at its first member: members combine (by their own operations) into one grid; then the group's modifiers, mirror, rotation (about the pivot), offset and repeat apply to that grid, in that order.
7. The build starts from the box that holds the main shape and all UNITE / EXCLUDE items, the main shape is painted in, and the items are combined in order with their operation (UNITE, SUBTRACT, INTERSECT, EXCLUDE).
8. The main shape's own turn and anchor (`anchor`, `anchor_x/y/z`) move the whole combination (`finish()`).
9. `sizing: PATH` copies the result along the curve. Cells further than `maxAxis` from the anchor are dropped. Cells come out sorted bottom layer first.

The palette and block overrides are applied after generation, never inside it.

### Saved schematic blocks (`schematic_blocks`, `src/gen/savedBlocks.ts`)

A SCHEMATIC shape (main or part) has **Schematic blocks: Held / Saved** (default Saved). Held: only the shape counts, the palette decides every block. Saved: each cell keeps the block it has in the file. Generation tracks this beside the voxels (only when `GenOptions.schematicBlocks` is given; otherwise output is unchanged): every placed copy of the schematic is an integer map back to the file's cells, and `GenResult.saved` gives each cell a state id (`-1` = palette) plus the turn / mirror it went through. The worker puts those states over the palette grid (`overlaySaved`, block states turned with `tools/state.ts` `transformState`), so the preview, Materials, `.nbt` / `.litematic` export and the Tools document all use them.

- Follows: offsets, quarter turns (part, group about its pivot, the main shape's turn), mirror planes, part and group repeat copies at quarter angles (repeat 2 or 4), the mirror / array / radial modifiers (radial copies at quarter angles), the anchor and path copies.
- In place: hollow, smooth, extrude, grow, roughen, decimate add or remove cells where they are; cells that stay keep their block, new cells use the palette.
- Palette instead: a turn that is not a quarter turn (the game does the same for any turned schematic), and modifiers that move cells (stretch other than 1, taper, twist, bend, shear, wave). Repeat copies at other angles use the palette.
- The cell's owner decides: a later part that covers a schematic cell paints it with its own blocks (palette, or its own saved blocks); a part's block override beats saved blocks. Where several copies of one schematic overlap, the earliest copy wins (original before mirror, before repeat copies).
- Blocks missing from the block catalog show a colour guessed from the name, else neutral grey. Smooth fit (slabs / stairs) ignores saved blocks.

### Coordinates

- Cells are integer block positions `x, y, z` (y up). The anchor settings decide which point of the main shape is the origin.
- Part offsets (`x, y, z`) are relative to the main shape's origin, not to each other. A group's offset is added to its members' offsets. Offsets are whole blocks.
- Mirror values are **twice the plane position**: a cell `c` is reflected to `value - 1 - c`. So `x: 0` mirrors across the plane between blocks -1 and 0, and `x: 1` across the middle of block 0. Omitted axes are not mirrored. The original stays and the reflection is added.
- Groups: one level only, max 8, ids are 1-16 chars of `A-Za-z0-9_-`. A part names its group with `group`. A group's `hidden` hides all its members; `repeat` is 1-64.
- Instance links (web project files only, omitted when unset; see Instances): a part may have `id` (1-16 chars of `A-Za-z0-9_-`, unique among parts, made when a part is first instanced) and `instanceOf` (the `id` of its original part); a group may have `instanceOf` (the `id` of its original group). The stored instance already holds the original's resolved content, so a reader that ignores the links still gets the right shape. Design files and EBS1 codes never contain them.
- Group rotation and pivot (web only, optional, omitted when default): `rx, ry, rz` are degrees, -180..180 (step 15 in the UI; 0 = none), applied X then Y then Z like a part's `rotate_x/y/z`. `pivot` is `{ "anchor": 0|1|2|3, "x": n, "y": n, "z": n }`: `anchor` 0 = Center (middle block of the group's grid bounds), 1 = Base center (centre x/z, lowest y), 2 = Min corner, 3 = Max corner; `x, y, z` are whole-block offsets (-512..512) added to that point. The grid is the group's cells after its modifiers and mirror. Rotating about pivot P: turn the grid about its own centre C (the same turn a part gets), then move it by the integer `(I - R)(P - C)`, rounded (`R` = rotation matrix; exact at quarter turns). Order: modifiers, mirror, rotate about the pivot, group offset `x, y, z`, repeat. Code: `src/gen/groupPivot.ts` (`groupPivotPoint`, `rotateAboutPivot`). A drawn group box follows the turn as the bounds of its turned corners (and carries `pivot`, the pivot cell). The export warning lists "group rotation" and "group pivots" because the mod does not read them yet.

### Sculpt RLE (`src/gen/sculptCode.ts`)

`"x0,y0,z0,sx,sy,sz;<runs>"`. The box is the tight bounds of the filled cells (origin within ±4096, each span 1-256; `0,0,0,0,0,0;` is the empty sculpt). `<runs>` is URL-safe Base64 (no padding) of LEB128 varints (at most 5 bytes each): the lengths of alternating empty / filled runs over the box, in grid order (x fastest, then z, then y), starting with an empty run (which may be 0). The runs must add up to exactly `sx*sy*sz`. Only filled / empty is stored; blocks come from the palette or the part's block override.

## Module APIs (code to these; they are being built in parallel)

```ts
// src/gen/index.ts
export const specs: ShapeSpec[];                              // from specs.json
export function defaultParams(type: string): ShapeParams;      // ShapeParams.defaults
export function normalize(p: ShapeParams): ShapeParams;        // the clamping constructor of ShapeParams
export function generate(p: ShapeParams, o?: GenOptions): GenResult;

// src/palette/index.ts
export interface BlockPalette { /* port of BlockPalette.java: weighted block entries + pattern */ }
export function applyPalette(res: GenResult, palette: BlockPalette, seed?: number): BlockGrid;
export const blocks: BlockInfo[];                              // loaded from public/blocks/blocks.json

// src/io/index.ts
export function exportStructureNbt(grid: BlockGrid): Uint8Array;           // vanilla structure .nbt (gzip)
export function exportLitematic(grid: BlockGrid, name: string): Uint8Array;
export function importAny(bytes: Uint8Array, fileName: string): BlockGrid; // .nbt / .litematic / .schem
export function paramsToJson(p: ShapeParams): string;           // Shapewright JSON (shape presets, parts)
export function paramsFromJson(json: string): ShapeParams;

// src/render/index.ts
export class VoxelView {
  constructor(canvas: HTMLCanvasElement);
  setCells(res: GenResult, color?: (label: number) => number): void;  // fast preview: flat colours per label
  setGrid(grid: BlockGrid): void;                                      // textured blocks
  resize(): void; dispose(): void;
}
```

## Sculpt (free voxel editing)

`SCULPT` is a web-only shape type: a block set edited face by face, Blender style. It is not in the shape picker; any object becomes one with the hammer button on its card in the Objects list ("Convert to sculpt"). That bakes the shape with its deforms and modifier stack into blocks in the same place; its turn, anchor and parts stay settings. Max 256 blocks per axis (origin within ±4096). Schematics cannot be converted yet.

- Cells live in `ShapeParams.sculpt` as `"x0,y0,z0,sx,sy,sz;<base64url varint runs>"` (`src/gen/sculptCode.ts`), so presets, project files, `#p=` links and EBS1 codes carry them. Only filled / empty is stored; blocks come from the part's block override or the palette.
- Edit ops are pure functions in `src/gen/sculpt.ts` (extrude / carve, inset, bevel, loop cut, brush, region select), tested in `tests/sculpt.test.ts`. The UI is `src/ui/sculptEdit.ts`.
- In the view: select a sculpt object, press **Sculpt** in the toolbar. Click a face (Shift adds, Alt = connected flat region, A = all). **E** extrude (move the mouse or type a number, click / Enter applies, Esc cancels, negative carves), arrows / PgUp / PgDn / + - push or pull by the amount box, **I** inset (shrinks the selection, cuts the ring one block deep), **B** bevel (stepped chamfer of the selection's rim), **K** loop cut at the cursor across the chosen axis, **F** / **X** fill / erase brush. Esc: brush off, then clear faces, then leave. Every edit is one undo step.
- **Scale selection (S) and Move soft (G)** are proportional edits (the toolbar button is called Scale selection so it is not mistaken for the Scale gizmo that resizes the whole object): the selection scales about its centre (or moves along its normal) and the surface within the **Falloff** radius follows smoothly instead of leaving a step. Mouse distance from the pivot sets the factor (type `2`, `0.5` for an exact one; for G the mouse or a typed distance in blocks, negative dents), **X / Y / Z** limit the axis (Shift+X = all but X, same key again clears), the **mouse wheel** (or PgUp / PgDn) changes the radius while the modal runs, click / Enter applies, Esc / right click cancels, one undo step ("Sculpt scale" / "Sculpt move soft"). By default a scale leaves out the axis the selection is one block thick along (a loop round a pillar scales radially only). The toolbar's Falloff box (0 = off, only the selection moves) and shape (Smooth, Linear, Sphere, Sharp, Constant) are remembered. A faint box shows how far the falloff reaches. Pure code: `src/gen/sculptProportional.ts` (distance field, displacement, re-voxelise; limits are in its header: 26-connected result, straight-line distance not along the surface, strong stretches are bridged not remeshed), key helpers `src/ui/sculptScale.ts`, tests `tests/sculpt-proportional.test.ts` and `tests/sculpt-scale.test.ts`.
- **Where the sculpt is edited** (`src/ui/sculptSpace.ts`, tests `tests/sculpt-space.test.ts` and `tests/sculpt-place.test.ts`): you edit the assembled model where it stands, hover, selection, brush, knife, overlays and the X / Y / Z keys included. The sculpt's own cells map onto the view by the exact integer map the generator used (`cellMaps()` in `src/gen/index.ts`, built on the same bookkeeping as saved schematic blocks, `SavedTracker.placement`): a signed permutation plus a move that carries the part's offset and turn, its group's turn about the group pivot and offset, the main shape's turn about the middle of the whole build and every anchor mode (offsets and lift included). Turn pivots and the anchor follow the bounds, so the map is made again for each project state: an extrude that grows the sculpt re-places the turned or anchored build and the overlay follows. Quarter turns (90, 180, 270 on any axis, also on a group) are exact. What has no whole-cell map falls back to **Edit source sculpt**: a turn of the part, group or main shape that is not a quarter turn, Path sizing, a part that repeats, is mirrored, has modifiers, is hidden or carves, a group with modifiers, a mirror or a repeat, and a turned or bounds-anchored build that holds an imported schematic (its size only the worker knows). Then the build is hidden, the sculpt's own cells are drawn and picked alone in their own coordinates (a yellow "Source sculpt" chip in the toolbar names the reason), and every setting of the design (turn, anchor, group, path, modifiers) stays as it is and applies again when you leave. A linked instance is not editable (edit its original or Make unique).

## Modifier handles (drag modifiers in the view)

With a modifier active in the stack, small coloured boxes appear on the object in the 3D view. Drag one to edit that modifier's values, Blender / 3ds Max style.

- **Active modifier**: click (or focus) a card in the Modifier stack, or add one; the card gets an accent edge. Default is none, so no handles show. Works for the main shape, parts and groups (the owner must be the selected item). Selection is not saved.
- **Toggle**: the **Handles** button in the gizmo bar, or **M**. On by default; the choice is kept in the browser (`shapewright.modHandles`).
- **Handles per kind** (axis colours X red, Y green, Z blue, uniform grey): Stretch X / Y / Z + a corner handle for all three; Taper end width; Twist angle (slide around the axis at the far end); Bend angle (tip of the arc); Shear slide; Array copies (end copy) and offset X / Y / Z; Radial radius and copies; Mirror X / Y / Z planes (on / off toggles, pull a plane out to switch it on); Grow amount; Roughen amount; Wave height and length; Extrude length (end / start). Hollow, Smooth and Decimate have none.
- **Dragging**: values follow the mouse live and the stack card updates with it. One undo step per drag, named like "Bend handle". **Shift** = fine steps, **Esc** / right-click cancels. Values clamp and snap to the same ranges and steps as the card sliders (`MOD_DEFS` in `src/gen/mods.ts`).
- Handles hide while the move / rotate / scale gizmo is dragged, during G / R / S modal transforms and in sculpt edit. They follow the item's position and turn (group rx/ry/rz, part rotate_x/y/z).
- Limits: a group's box excludes the group's own modifiers, so group handles sit approximately; they stay exact in what they edit because only the drag distance sets the value.
- Code: pure maths + tests in `src/ui/modGizmoLogic.ts` / `tests/mod-gizmo-logic.test.ts`, view in `src/ui/modGizmo.ts`, hosted by `src/ui/partGizmo.ts`.

## Build and run

`npm install`, `npm run dev`, `npm test`, `npm run build` (output `dist/`). Docker/nginx deployment lives in `docker/` and is deployed to rig under `G:\Storage\shapewright-web` (never anywhere else on rig).
