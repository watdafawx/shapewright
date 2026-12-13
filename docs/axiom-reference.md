# Axiom feature reference

A feature inventory of the Axiom world editor, set against what Shapewright does today (5.19.9) and what to do about it.
It describes behaviour only, in our own words. Nothing here is Axiom code, assets or text, and none may be copied in:
"port" means writing our own version.

**Sources:** the public docs (https://axiomdocs.moulberry.com/, about half of the pages), and the feature names and
class listing of Axiom 6.2.1 for 1.21.1. The mod was not run or decompiled, so behaviour the docs do not describe is
marked *(inferred)*.

**Shapewright:** Has / Partly / No.
**Phase:** 1 = editor, box selection, fill/delete/replace, undo · 2 = terrain and paint brushes · 3 = richer
selection, gizmos, clipboard · later = after that · never = out of scope.

## Editor shell

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Editor toggle key | One key (Right Shift by default) frees the mouse and shows the editor over the world | No | 1 |
| Docked windows | Menu bar, tool list, tool options, status bar with key hints and flight speed; windows can be moved and docked | No (the mod's screens cover the world or are HUD only) | 1 (fixed layout), never (docking) |
| Key hints bar | Shows what the keys do right now | Partly (HUD hints for anchor tools) | 1 |
| Rebindable editor keys | Own keybinds window, with a Blender-like preset | Partly (vanilla Controls entries) | 1 (vanilla Controls), later (more) |
| UI themes | Style editor | Partly (`hudLook`, four looks) | never (reuse `hudLook`) |
| Views (several cameras) | Saved extra views | No | never |
| Tutorial popups | First-use guidance | No | never |

## Camera and movement

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Free camera in the editor | Looks and flies like 3D software while the cursor is free | No (`AnchorViewScreen` orbits a voxel copy, not the world) | 1 |
| Orbit / arcball, pan, dolly | Orbit around a point, pan, scroll towards the cursor; snap to cardinal views | No | 1 (orbit, pan, dolly), later (snap) |
| Jump to block | Move the view to what is under the cursor | No | 1 (frame selection) |
| Flight speed, momentum, no clip | Adjustable flight; pass through blocks | No | 1 (camera speed, camera ignores blocks), never (player movement) |
| Long reach | Unlimited reach, optional limit | Partly (build reach 200 in creative) | 1 (editor picks as far as chunks are loaded) |

## Selection

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Box select | Drag between two points; adjust with gizmos; or type two corners, or corner and size | Partly (Copy mode: two clicks and Ctrl+scroll height; `clipboard/ClipboardClient`) | 1 |
| Face resize | Scale nodes on the selection once "move selection" is on | No | 1 (drag any face directly) |
| Nudge selection | Arrow keys and scroll | Partly (anchor nudge keys move a preview) | 1 |
| Shrink to fit | Shrinks the box to its non-air blocks | No | 1 |
| Add / subtract / replace / intersect | Every selection tool combines with what is already selected | No | 3 |
| Magic select | Connected blocks by type, exact state, solid or any; range to jump gaps; limit (100k); surface and direction options | No | 3 |
| Lasso select | Draw a loop on screen, cast to a depth | No | 3 |
| Freehand select | Paint the selection with a brush | No | 3 |
| Expand, shrink, smooth, distort, filter | Edit an existing selection | No | later |
| Move selection outline only | Move the selection without the blocks | No | 1 (arrow keys), 3 (gizmo) |

## Gizmos

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Move gizmo | Axis arrows, plane squares, centre handle | No (removed from the world in 5.19.6; the hammer has draggable handles, `living/client/LivingClient`) | 1 (face handles only), 3 (full gizmo) |
| Rotate rings, scale nodes | For placements and display entities | Partly (rotate by 90° tool on an anchored preview) | 3 |
| Local / global space, snapping modifiers | Ctrl coarse, Shift free | No | 3 |

## Operations on a selection

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Fill | All, top, bottom, walls, outline, inside | Partly (cube build mode: full, hollow, skeleton) | 1 (all, air only), later (sides) |
| Delete | Clear the selection | Partly (breaking with a build mode) | 1 |
| Replace | One block for another, optionally keeping properties (facing, half) | Partly (replace modes while building; Drone Station and schematic block swaps) | 1 |
| Type replace, palette replace | Swap a material family, or several blocks at once | Partly (living builds restyle; schematic substitutions) | later |
| Noise fill | Fill with a noise pattern | Partly (`palette/PalettePattern`: random, noise, gradient) | 2 (in paint) |
| Hollow, fill gaps, fill unreachable, fill nearest | Structural clean-up | Partly (hollow shapes; `TerrainBlender.clearInside`) | later |
| Drain, waterlog | Remove or add water | Partly (Drone Station drains its site) | later |
| Smooth snow, gravity, trigger updates | Simulation passes | No | later |
| Autoshade, generate colour field | Shade or colour blocks automatically | No | never |
| Set biome | Paint biomes over a selection | No | later |
| Analyze | Count and share of each block in the selection | Partly (Materials screen, for builds) | later |

## Terrain tools and brushes

Common to Axiom's brushes: hold the button and drag; shape (sphere, cube, octahedron and more), radius and height;
optional surface-only and mask; saved presets.

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Flatten | A brush that levels ground to one height while dragged; right-click locks that height and the tool shows it *(inferred from the tool's labels; no docs page read describes it)* | Partly (`shape/TerrainBlender`: levels ground under a schematic with a sloped edge, one-shot) | 2 |
| Elevation (raise, lower, flatten) | Heightmap editing: once or continuous, rate, falloff, smoothing, Y limit, image heightmaps | No | 2 (raise, lower), later (images) |
| Smooth | Gaussian blur of the blocks that keeps the block count about constant (strength 2); Melt and Grow bias it; blends edges | No | 2 |
| Slope | Set a target point, then drag from another to draw the slope between them | No | later |
| Sculpt draw | Pulls the surface outwards along its normal; strength, invert | No (the Sculpt shape type and web editor sculpt are not world tools) | later |
| Roughen, weld, melt, rock, distort, shatter, extrude, blend | Surface shaping | No | later |
| Painter | Repaint solid surface blocks: one block, tiled clipboard, stamp, gradient | Partly (palettes and surface designers, on new builds only) | 2 (block, palette patterns) |
| Gradient painter, noise painter | Placed gradients; noise types | Partly (`PalettePattern` math) | 2 (reuse patterns), later (more noise) |
| Biome painter | Paint biomes with a brush | No | later |
| Script brush | Lua per block | Partly (Equation Studio generates shapes from formulas) | never |

## Creation tools

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Shape tool and Create menu | Many solids and surfaces, placed with a gizmo | Has (build modes, Shape Generator, about 35 shape types) | later (open from the editor) |
| Freehand draw | Draw blocks with a brush | No | later |
| Path | Bezier, Catmull-Rom, catenary, lines; easing, radius, stairs and slabs | Partly (catenary and Bezier tube shapes, hammer paths) | later |
| Modelling, stamp, text | Surfaces from points; scatter blueprints; text in any font | Partly (text shape, arrays) | later |
| Floodfill, fluid ball | Fill with fluid | No | later |
| Symmetry | Mirror edits while building | Has (mirror, array, radial modifiers) | later (apply to editor edits) |

## Masks

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Tool masks | Tree of AND/OR/NOT/offset rules: block, above/below/near/adjacent, Y, slope angle, sky, in selection, surface; shareable as text | Partly (replace modes, off-hand filter) | later. Phase 2 ships three fixed ones: surface only, natural terrain only, inside selection |
| Masks by script | Lua | No | never |

## Clipboard and blueprints

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Copy, cut, paste, duplicate | From the selection, with air and entity options | Has without the editor (Copy mode, up to 30,000 blocks, no entities) | 3 (from the editor selection) |
| Placement | Gizmo move and rotate; keep existing, merge, paste air, snap to ground | Partly (anchor tools) | 3 |
| Rotate and flip | 90° exactly; any angle and scaling with resampling | Partly (90° and flip) | 3 (90°, flip), later (any angle, scale) |
| Clipboard window | Shows the held copy | No | 3 |
| Blueprint library | Folders, search, tags, authors, thumbnails; server sharing | Partly (schematic library with folders and thumbnails) | 3 (save selection as schematic) |
| Schematic import and export | Both ways | Partly (imports several formats; exports generated shapes, not world areas) | 3 |

## History

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Undo / redo | Ctrl+Z / Ctrl+Y | Has (`utilities/UndoManager`: 50 steps, 4M blocks) | 1 (reuse) |
| History window | Named entries with block counts; click to jump, right-click to look at it | Has (`UndoHistoryScreen`: list, multi-step undo) | 1 (open from editor), later (look at it) |
| Kept across sessions | Paid feature | No (cleared on leaving) | never |

## Builder mode (in game, outside the editor)

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Move, clone, stack, smear, extrude, erase | Scroll-driven tools on a selection from the hotbar | Partly (Copy/Move, array, breaking modes) | later |
| Replace mode, angel placement, fast place, force place, no updates, tinker, bulldozer, phantom | Placement behaviour toggles | Partly (replace modes, build modes) | later (no updates, replace), never (rest) |
| Hotbar swapper, colour picker, gradient helper | Extra hotbars; find blocks by colour | Partly (palette screen with colour sort) | never |

## Everything else

| Feature | What Axiom does | Shapewright | Phase |
|---|---|---|---|
| Ruler and annotations | Measure distances; leave notes and lines in the world | Partly (size readout while building) | 1 (selection size), later |
| Display and marker entity editing | Gizmos on entities | No | never |
| World properties | Time, weather, gamerules | No | never |
| Reference images, debug info, target info | Helper windows | No | later (target info), never (rest) |
| View aids | Show barriers and light blocks, liquid opacity, minimum brightness, biome borders | No | later |
| Server side | A server plugin and permissions gate multiplayer use | Has its own (server-authoritative packets, claim checks) | 1 (creative/op gate) |

## Libraries it bundles

Dear ImGui (imgui-java), FastNoiseLite, JNoise, QuickHull3D, EvalEx, LuaJ, ANTLR, Caffeine, zstd-jni and others, each
under its own license (`licenses/` in the jar). Phase 1 needs none. FastNoiseLite (MIT) is the one worth a look if
noise brushes arrive. ImGui is a poor fit: it would bring native binaries and a second look beside the mod's own.
