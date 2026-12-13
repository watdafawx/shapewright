# World editor: phase 1 design

Status: proposed, no code yet. Feature background: [axiom-reference.md](axiom-reference.md).

## Goal

Press a key, get a free mouse and a camera that moves like 3D software, drag a box around part of the world, pull its
faces until it is right, then fill, delete or replace it, and undo that. NeoForge first; creative or operator only.

Phase 1 is also the frame the brushes (phase 2, Flatten first) and richer selection (phase 3) plug into: the camera,
mouse picking, the region edit engine and its undo are built once here.

**Not in phase 1:** brushes, add/subtract or wand selection, gizmo, clipboard from the selection, masks, survival.

## Using it

**Open and close:** `key.shapewright.open_world_editor` (default Right Shift, rebindable) or a radial menu button.
Esc cancels a drag, then clears the selection, then closes. The selection is kept per dimension until you leave.

### Camera

The player stays where they are; only the view moves.

| Input | Does |
|---|---|
| Right-drag | Look |
| Middle-drag | Orbit around the point under the cursor |
| Shift + middle-drag | Pan |
| Scroll | Move towards or away from the point under the cursor |
| W A S D, Space, Shift | Fly (Ctrl: faster; speed slider in the status bar) |
| F | Frame the selection |

The camera is limited to the render distance around the player, because that is what is loaded. A **Go there** button
in the top bar teleports the player to the camera, flying, to work further out.

### Selection

| Input | Does |
|---|---|
| Left-drag from a block | New box from that block to the one released on (a click selects one block) |
| Drag a face | Move that face along its axis; the hovered face lights up |
| Shift + drag a face | Move the whole box along that axis |
| Ctrl + scroll over a face | Move it 1 block (Ctrl+Shift: 5) |
| Arrows, Page Up/Down | Move the box, relative to the camera heading |
| Type in the panel | Exact corner and size |
| Fit button | Shrink to the non-air blocks |

Dragging the top face is how a box gets its height, so no second click in mid-air is needed. Faces never cross: a
dragged face stops at one block thick. The box is drawn in the world as translucent faces and edges with its size on
it, visible through terrain (dimmed where hidden).

### Screen layout

- **Top bar:** Undo, Redo, History, Go there, Close.
- **Left strip:** tools. Phase 1 has only Select; the brushes are added here.
- **Right panel:** selection corner, size and volume; block slots; **Fill**, **Delete**, **Replace** with the number
  of blocks each would change.
- **Bottom bar:** key hints for what is under the cursor, camera speed, progress of a running edit with **Stop**.

Vanilla `Screen` drawn with `hud/MenuSkin`, so it follows `hudLook`. It does not pause or blur. The game HUD and the
mod's build previews are hidden while it is open.

### Operations

- **Fill:** the chosen block, over everything or into air and replaceable blocks only.
- **Delete:** to air, fluids included.
- **Replace:** every block of one type (any state) with another. "Keep shape" (default on) copies the properties both
  share, so stairs keep their facing and half. `Delete` and `Ctrl+F` are shortcuts for delete and fill.
- **Choosing blocks:** click a slot for `screen/BlockPickerScreen.everyBlock`, or Alt+click a block in the world.
  Doors, beds and tall plants are not offered for Fill.

An edit changes exactly the selection, like `/fill` with no neighbour updates:

- Placed fences, walls and panes join each other; blocks outside the box are not touched.
- A door or bed cut by the box edge loses both halves (the outside half is part of the edit and of its undo).
- Gravity blocks and fluids that the edit *places* behave as with `/fill` (unsupported sand falls, water flows).
- Containers that are removed drop nothing; undo brings them back with their contents.

## Code

### Client (`common/.../editor/client/`)

| Class | Job |
|---|---|
| `EditorSession` | Camera, selection, active tool, block slots. Outlives the screen, so opening the picker keeps the view |
| `EditorScreen` | Panels and input; mouse events not taken by a panel go to the active tool |
| `EditorCamera` | Position, yaw, pitch; fly, orbit, pan, dolly. Polls keys with `InputConstants.isKeyDown` (vanilla releases key mappings while a screen is open) and moves by frame time |
| `Picker` | Cursor to world ray from the frame's projection and view matrices, then a block clip |
| `FaceDrag` | Pure math: which face the ray hits, and where along the face's axis a drag now is |
| `SelectionRenderer` | Box faces, edges, hover highlight; called from `render/RenderHandler` |

**Camera hook:** a new `mixin/MixinCamera` sets position and rotation at the end of `Camera.setup` while a session is
open, and marks the camera detached so the player model is drawn. It works on both loaders, sends nothing to the
server, and passes through blocks. A spectator switch or moving the player would rubber-band and change game state.

### Server (`common/.../editor/server/`)

`EditorEditC2SPacket` carries only the region (a type byte, then a box: phase 3 adds other kinds), the operation,
block ids and flags. The server works out the positions itself, as everywhere in the mod.

`EditorServer` checks: creative or permission level 2; `editorEnabled`; volume within `editorMaxBlocks`
(default 2,000,000, at most 4,000,000); all chunks loaded; inside build height and world border.

**Light edit path.** The build pipeline is not used: it makes a `BlockSet` of every position in one tick (about 14 s at
2M blocks). Instead a `RegionJob` walks the box in slices of one 16x16 layer of a chunk section, reading the world as
it goes. Nothing is allocated per position up front.

- Slices go through `utilities/BuildQueue`, which gains a *bulk step*: a slice with its own per-tick budget
  (`editorBlocksPerTick`, default 32,768, and a stop after about 15 ms) instead of `blocksPerTick`, which would take
  50 s for a million blocks. One queue keeps edits, builds and undos in order, and `finish` on logout and
  `finishAll` on server stop keep working.
- Per block: skip if unchanged; `mayBreak` / `mayPlace` claim checks (skipped blocks are counted and reported);
  save block entity data; `removeBlockEntity`; `setBlock` with clients-only, known-shape and suppress-drops flags.
- Fill goes bottom-up and delete top-down. A last pass lets placed fences, walls and panes take their joined shape.
- `EditorProgressS2CPacket` reports done, total and skipped to the bottom bar.

### Undo

`UndoManager` is reused, including Ctrl+Z / Ctrl+Y, the history screen and undo of a running job. Its normal entry is a
`Map<BlockPos, BlockChange>`, far too heavy here, so editor edits are a `Reversal` over a compact `EditRecord`: per
chunk section, arrays of local position, old state id, new state id, plus block entity data where there was some
(about 10 bytes a block; 40 MB at 4M).

One change to `UndoManager` is needed: it counts and describes an entry by its `changes` map and drops an empty one.
An entry gains its own block count and icon so a `Reversal` can leave the map empty. The editor adds no Create
super glue, so its reversal has none to clear. Editor entries are always recorded as free, whatever the game mode.

- The record fills as the job runs, so **Stop** is "undo what has been done", which the existing
  `abandonNewest` handling already does.
- Undo and redo are bulk steps too, and count as restoring, so a second undo waits.
- As now, history is per player, in memory, 50 steps and 4M blocks, gone on logout.

### Wiring

Packets registered in both loaders, channel version bumped, `version` bumped. New `ServerConfig` fields
(`editorEnabled`, `editorMaxBlocks`, `editorBlocksPerTick`) with entries in the server config screen. Fabric must
compile; its testing comes later (it also still lacks a place-protection check, only `mayInteract`).

## Build order

1. **Engine:** packets, `RegionJob`, `EditRecord`, bulk steps, the `UndoManager` change, game tests.
2. **Camera:** key, screen shell, `MixinCamera`, controls, picking. This carries the main risk (culling and chunk
   visibility with a detached camera, Sodium and Iris), so try it in the real pack before building panels on it.
3. **Selection:** box, face drag, nudge, rendering.
4. **Panels:** slots, operations, counts, progress, history.
5. **Selftest, README, CHANGELOG.**

## Tests

- `:common:test`: face picking and drag math, unprojection, slice order, `EditRecord` round trip.
- `runGameTestServer`: fill, delete, replace with kept shape; undo and redo restore the region exactly, chest contents
  and door halves included; refusal for survival non-ops and oversize; claim-refused blocks left alone; Stop mid-job.
- A 1M-block fill and its undo: record the slowest tick (target under 50 ms).
- `runSelftest -Pebonly=world-editor` on the rig, real mouse and keys: open, fly, drag a box, pull a face, fill,
  undo, close; screenshots, and the server world compared with the expectation.

**Done when** those pass and, in the ATM10 pack, a box can be selected from the air, adjusted by its faces, filled and
undone without typing a coordinate.

## Phase 2: brushes (built)

Flatten, Raise, Lower, Smooth and Paint; the ground changes while the stroke is drawn.

- **Height math** (`brush/Stroke`): a column's new height comes from its height before the stroke and the weight the
  brush has given it (the most for Flatten and Smooth, the sum for Raise and Lower), so dragging back and forth does
  not pile up and the preview is what you get. *Flat* is how far toward the target, *smooth* a 5x5 blend with the
  neighbours, *natural* a soft falloff with a ragged rim.
- **Server** (`StrokeJob`): the client sends dabs; the job is a `BuildQueue` bulk step that stays at the head until
  the stroke ends (or goes quiet for 5 s). Columns are cut or filled with their own surface block and subsoil, water
  stays water, claim checks apply, and the whole stroke is one `EditRecord` that keeps each block's first state.
- **Guards:** *natural ground only* leaves columns topped by anything built; *clear plants* removes vegetation and
  trees; *inside selection* limits to the box's sides.
- **Preview:** a grid at the heights one click would give, with the +/- block counts. No preview of a whole drag.
- **Limits:** height based, so overhangs and caves are not shaped. Radius up to 48.

## Phase 3: shaped selections and Move (built)

- A selection is a `Region`: a box, plus a `Voxels` bit set when it is not all of the box. Combining (replace, add, subtract, intersect) happens on the client.
- **Upload**: a shaped selection goes to the server in cubes of 16 (48 a packet) ahead of the request, which names it by id. The server keeps the last one per player and checks its size against `editorMaxBlocks`. Fill, replace and delete skip what is not in it; brushes' "Inside selection" still means the box around it.
- **Wand**: breadth-first from the clicked block, client side, loaded chunks only, at most 200k. Surface only joins diagonally, or slopes would cut it off.
- **Lasso**: rays through a grid inside the loop; each takes the block it hits, and more along the ray for a depth over 1. Rays are spaced by the loop's size (30k at most), so very large loops far away can miss single blocks.
- **Move**: `MoveJob` reads all blocks (and block entities), then clears the sources unless copying, then places them, then lets fences and stairs join. A block is only moved if both ends pass the claim check. Turns are about the middle of the box and reversible without drift.
- The see-through preview shows up to 60k blocks; beyond that only the destination outline.

## Phase 4: mixes, masks and paths (built)

- **Mix**: block state ids with shares, a `Noise` kind and a size. Smooth noise bunches around its middle, so values are ranked against a sorted sample to make the shares honest. Gradient and rings are measured from the edit's bounds or the stroke's start.
- **Mask**: block list (or all but), Y range, ground slope (from the ground two blocks to each side), open side. All must hold. Height brushes and roads ask once a column, of its top block; paint, edits and tubes ask per block.
- **Path**: Catmull-Rom through up to 64 points, 2,000 blocks. Roads are a heightfield like the brushes (ground seen from the sky, so no tunnels, and built-over columns are skipped with *natural* on). Tubes are balls along the curve with a parabolic sag per stretch.
- Not done: stairs and slabs on slopes, tunnels and bridges' supports, mask rules combined with OR, saved mask or mix presets.

## Clipboard and save (built)

- **Copy** keeps two copies: the client's for the ghost, the server's with block entity data (only of blocks the player may break, so a claim's chest is copied empty). Kept until logout; at most 500,000 blocks.
- **Paste** reuses the Move tool: the copy is stood on the pointed block, turned about its middle, and placed by a `MoveJob` that skips reading and removing. One undo step; the pasted blocks end up selected.
- **Cut** is copy followed by Delete, ignoring the mask so that what goes is what was copied.
- **Save** is client side, like the Shape Generator's export: blocks only.
- Not built: freehand selection, several clipboards, a clipboard that survives a restart (save it instead).

## Pasting a schematic (built)

- The library is `screen/SchematicLibraryScreen`; `client/SchematicPaste` turns the picked file into an `EditorClip`, carried by the Move tool like a copy.
- The server need not have the file: the client sends the blocks through the schematic upload path under `SchematicUploads.PASTE`, then an `EditorPasteC2SPacket` naming them by fingerprint. The server takes (and forgets) the upload.
- All of it is the client's word: at most `editorMaxBlocks`, every state must parse to an enabled block or the whole paste is refused, and there is no block entity data at all. Command, structure and jigsaw blocks are left out unless `canUseGameMasterBlocks` (the same rule holds for pasted copies).
- "Air too" clears the rest of the schematic's box, so then the box counts against the limit. The library does not tell air from "leave as it is".

## Regenerate (built)

- World gen runs in a temporary dimension with the real one's generator, so the real chunks are never unloaded or deleted, and any selection shape can be taken from it.
- At most 1,024 chunk columns and 8 million changed blocks (the undo step is in memory).
- Done in squares of 8×8 chunks, each generated with a ring of neighbours so their decoration finishes, then released from the temporary world.
- The real chunks have to be loaded: the job does not load any.
- Its own dimension key, so mods' chunk events cannot be taken for the real dimension's. A mod that picks world gen by dimension name would generate differently there.
- Entities are not copied.
- Decoration crossing chunk borders depends on generation order, so a few blocks may differ from the first time.

## Freehand and adjust (built)

- Both are client side: they only change the selection, which the server already takes in any shape.
- Freehand is a mode of the lasso, as the tool strip has no room for another button at the smallest GUI size. It takes a ball of blocks around the pointed one, air left out.
- Adjust is by one block a press. A box stays a box when grown or shrunk; a part of a selection is told by the sides each block has outside it (`SelectionShapes`).
- Not built: smooth or distort a selection, moving a selection's outline with arrows of its own.

## Symmetry (built)

- Set per player on the server, so the other requests did not change.
- What changes is repeated, mirrored or turned, not worked out again from the other side's ground. Simple and exact on flat or already symmetric ground; on uneven ground a brush's copy can float or dig.
- Fill, Replace and Delete run on each side, so Air only and Replace's block test apply to each side's own blocks. The mask is judged on the worked side only.
- Copies never take chest contents. Brushes leave built blocks on the other side alone when Natural ground only is on.
- Regenerate ignores it. The brush preview shows the worked side only.

## Stacking and drain (built)

- **Stacking** is a Move with up to 64 copies (32 on the slider), each a whole offset further on, one undo step. Selection size times copies is held to `editorMaxBlocks`. Pasting does not stack.
- **Drain** takes fluids out of the selection: waterlogged blocks stay, dry; kelp and seagrass go with their water. The mask and symmetry apply. It does not follow water that leaves the selection.

## Count blocks (built)

- Client side and by block, not state. Unloaded chunks are reported and left out. The mask does not apply.
- A click on a row only sets Replace's source; nothing changes in the world.

## Slope (built)

- A mode of Flatten, as there is no room or number key for another brush. `BrushSettings.Slope` holds both ends; a column's level is its place along the line between them, level beyond the ends.
- The far end is set by the first click (or Alt+click) and kept until cleared; the near end is where each stroke starts.

## Biomes (built)

- A biome is kept per cube of 4 blocks, so every cube the selection touches gets it. Written as `/fillbiome` does, and the chunks' biomes are sent again to those watching.
- One undo step that keeps each cube's old biome. Unloaded chunks and claimed columns are skipped and counted. The mask and symmetry do not apply.

## Paint modes: biome brush and scatter (built)

Modes of the Paint brush (the button beside its title), as the tool strip is full. Each has its own stroke packet, a `BrushJob` that stays until the stroke ends, and one undo step a stroke.

- **Biome** (`BiomeBrush`, `BiomeJob`): a dab takes the cubes whose middle is within the radius, plus the one pointed at, over a height around the pointed block or the whole world. The job is the one behind Select → Biome, fed cube by cube; the undo keeps what each cube was before the stroke. Inside selection and symmetry apply, the mask does not. A stroke holds at most `editorMaxBlocks` worth of cubes.
- **Scatter** (`Scatter`, `ScatterJob`): copies of the server's editor copy. The columns under the brush are tried once a stroke, in a random order, so packing does not depend on how the pointer moved. A copy goes down whole or not at all: its non-air box stands on the lowest ground under its bottom layer (at most 2 blocks of rise), its blocks only go into air and plants (natural ground met inside a hill is left, up to a quarter of the copy), and every block passes the claim check. No block entity data and no entities are copied. A stroke places at most `editorMaxBlocks`; a copy holds at most 65,536 blocks.
- **Never overlapping** across strokes: `ScatterSpots` remembers each footprint with one of its blocks, per player until logout; once that block is gone (undo) the place is free. After a restart only the "into air and plants" rule is left.
- The pointer follows the ground through trees and leaves while scattering, so fresh copies do not pull the brush up.
- Symmetry puts the turned or mirrored copy on the other sides, at the same height, all or none; the ground there is not looked up again.
- Tests: `PaintModesTest`, `PaintModeGameTests`, `-Pebonly=editor-paint` (near x=2400).

## Selection operations (built)

- Select → Adjust → Operations opens one scrollable window. Add source/target pairs and Apply palette, or use the two chosen blocks for Swap material family. Palette pairs run simultaneously, so A→B and B→A swap in one edit. Family swaps replace matching name components in the source namespace with those in the target namespace; suffixes identify wood and stone parts, including modded names. Missing counterparts stay unchanged. Shared state properties stay exact; new paired-block replacements require compatible properties and both halves inside the selection and mask.
- Fill water waterlogs blocks that accept it and fills replaceable spaces. Fill lava fills replaceable spaces. Waterlogging keeps container data. As with the existing Fill, vanilla may subsequently tick placed fluids and gravity blocks; the undo records the edit's selected positions, not later world simulation.
- Hollow removes solid blocks surrounded on all six sides by selected solid blocks, keeping a one-block skin. Fill enclosed holes floods selected air from the selection boundary, then fills the air it could not reach with the chosen hole-fill block. Both read the original selection before editing; the mask filters changes without changing which cavities are enclosed.
- Gravity settles falling-block types through contiguous selected, mask-matching air, fluid and replaceable blocks, bottom-up, stopping at the selection boundary. It moves states directly rather than spawning falling entities, so undo stays exact. Snow puts a single layer in selected air where vanilla snow can survive.
- Every action is one RegionJob and one undo step, with claim checks. Symmetry repeats block operations on the other sides; hollow and holes repeat the worked side's interior decisions, while checking the destination block. Gravity uses each side's blocks and the mirrored selected column. Masks are evaluated on the worked side, as for existing edits. Nothing writes beyond the selection or its symmetry images.
- Tests: `EditorOpsGameTests`, `PaletteTest`, and `editor-ops` selftest near x=900. The existing edit packet adds a bounded palette list; coordinator must bump the channel version when merging.

## 3D brushes: Sculpt, Roughen and Melt (built)

- **Sculpt** is a mode of **Raise** and **Lower** (`Shape: ground` / `Shape: 3D`). **Roughen** and **Melt** are modes of **Smooth** (`Mode: smooth` / `roughen` / `melt`). All share `EditorStrokeC2SPacket` (3D dabs packed with `BlockPos.asLong`) and run in `SculptJob`.
- **Sculpt** computes an exact 3D Euclidean distance transform (`brush/Sculpt`, three separable 1D parabola passes) with nearest-seed tracking from the pre-stroke surface (`EditRecord.original`), accumulating spherical falloff weights so Raise pulls any face (walls, ceilings, overhangs) outward along its normal and Lower carves inward. Dragging locks onto the clicked face's plane and weights vanish outside the sphere, so holding or dragging cannot run away toward the camera.
- **Roughen** displaces the 3D surface inward and outward by seeded smooth 3D noise evaluated at the nearest surface voxel, then removes any disconnected additions and isolated single blocks before applying.
- **Melt** scores each solid block's 26-neighbour weighted occupancy against the live surface so flat faces and 45° slopes stay untouched while edges, corners, bumps and spikes wear away.
- **Per-tick budget**: scanning, the 3D EDT passes, and applying are all sliced across ticks against `BuildQueue`'s block budget and 15 ms deadline, and identical consecutive dabs coalesce. Claim checks, mask (evaluated on pre-stroke state), natural ground only, 3D selection bounds, symmetry and single-step undo all apply. Preview draws a 3D sphere outline.

## Entities (built)

- **Which:** item frames, paintings and armour stands, the decoration of a build. Players, mobs, dropped items,
  minecarts and anything riding or ridden stay: they move about on their own, so which of them belongs to a
  selection, and where an undo should put one that has walked off, has no good answer. Display entities are left
  out too, as mirroring one needs its transformation turned inside out.
- **In the selection** by one block: what a picture hangs on, else the block an entity stands in. So a frame goes
  with its wall, and a wand selection of only the wall still takes it.
- **Move** picks them up (all of them, saved from the server's world) before the first block goes, as a frame left
  on a removed wall falls off, and puts them down after the last block lands. A moved one keeps its id.
  `GridMotion` (unit tested) takes points, faces and headings along: a picture's block, facing and, for an even
  size, the edge its middle is on; a stand turns about its middle and stays upright. Copy, stacking and Paste
  make new ones. **Delete** (so **Cut**) takes the same ones that Copy takes, before any block goes; with a mask,
  those on and in the blocks that match. Symmetry does not repeat any of this on its other sides.
- **Claims:** an entity is taken only if the player may break the blocks it stands in and hangs on, and put down
  only where they may build; a copy leaves a claimed frame out, as it leaves a claimed chest empty.
- **Undo** (`EntityRecord`): each entity is in the world on one side only. Undo and redo first find the side that
  is there by its id and take it away, saved as it is now, before the blocks change; then the other side is put
  down on the blocks. A moved frame goes back with what it holds now, so an item taken out in between stays out;
  one that has not moved since goes back exactly where it was. One that is gone (broken, killed) is not made
  again, since what it held went with it. If an entity's chunk is not loaded, the undo holds it with a ticket and
  waits up to 5 s for its entities; whatever is still not there is left as it is, both sides of it, never doubled.
- **Toggle:** **Entities** in the Move and Paste panel. Copy always keeps them, so a paste can still choose.
- Not built: the ghost does not show entities; armour stand poses and items in frames are not mirrored.

## View aids (built)

- The **View** button swaps the right panel for its own, so no tool button or window is needed. Everything is client side; no packets, no mixins.
- **Ruler** (`Measure`, unit tested): block middle to block middle, at most 64 points. It only takes clicks while the View panel is up; picking a tool ends it, and the line stays drawn until cleared or the editor closes. The total's length is the legs added up, its offsets are first point to last.
- **Full bright** is a night vision effect given to the client's player alone and taken back on close (only if it is still the one given). The gamma option is never written, so a crash leaves nothing behind.
- **Unseen blocks**: barrier, light and structure void within 5 chunks of the camera (4,000 at most), found by section palette. The ruler and readout pick them, light blocks included; selecting does not.

## Slabs and stairs on ramps and roads (built)

- Off by default (`Steps: OFF`) on both Flatten's slope mode (`BrushSettings.steps` + `stepMaterial`) and Path roads (`PathSettings.steps`).
- **Math** (`editor/SurfaceSteps`, unit tested): quantises the continuous heightfield into half-block steps (even = full block, odd = bottom slab) and promotes columns that bridge a full-block rise or drop (2+ half-blocks) to bottom stairs facing uphill, with corner shapes (`INNER_*`/`OUTER_*`) where adjacent stairs meet at a turn or climb diagonally. Both client previews (`Brush` ghost + grid and `PathTool` ghost) and server jobs (`StrokeJob` and `PlanJob`) run the same `SurfaceSteps` logic.
- **Material lookup** (`editor/StepMaterial`): finds matching `_slab` and `_stairs` (and the full block if a slab or stair is chosen directly) from registry name stems (`_planks`, `_block`, plural `s`), so modded materials work. Clearly warns when a material has no slab or stairs (or only one of the two).
- **Server guards**: single undo step (`EditRecord`), claim checks (`EditorServer.mayChange`), symmetry (with pre-stroke `naturalOnly` checks via `EditRecord.original` on revisited columns), and masks work as for the underlying tool. `PlanJob` skips re-joining stairs when `steps` is on so diagonal corner shapes stay intact.
- **UI**: Flatten and Path road panels are compacted to fit at 427×240 without overlapping the bottom bar. Check: `SurfaceStepsTest`, `StepsGameTests`, `-Pebonly=editor-steps` (around x=2100).

## Decisions to confirm

1. **Hotkey** Right Shift, as in Axiom. It would clash if Axiom itself were installed.
2. **Who:** creative mode *or* permission level 2 (an operator in survival gets free blocks, as with `/fill`).
3. **No neighbour updates**, so edits and undo are exact.
4. **Flatten stays in phase 2**, right after this. It can move into phase 1 at the cost of a longer first delivery.
