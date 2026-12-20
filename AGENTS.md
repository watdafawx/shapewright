# AGENTS.md

## Quick Orientation
- Target: Minecraft `1.21.1`, Java `21`, primary loaders are `fabric` and `neoforge`.
- Put shared gameplay logic in `common/`; loader projects should only contain bootstrap/events/platform glue.
- Read first: `BuildPipeline.java`, `BuildPipelineClient.java`, `PacketHandler.java`.

## Project Structure
- `common/` — shared code compiled into all loaders
- `neoforge/` — NeoForge-specific entry points and event handlers
- `fabric/` — Fabric-specific entry points

## How It Works

**Build modes** are shapes the player selects (wall, floor, line, cube, etc.) and builds with a few clicks. For example, a wall mode lets you click two corners and fills the rectangle between them.

**Modifiers** transform the resulting block set — mirrors duplicate blocks across an axis, arrays repeat them in a grid, radials copy them around a center point.

### Client Flow
1. Player clicks → `BuildPipelineClient` receives the click via mixin/loader hooks.
2. The **build mode** processes the click (multi-click sequence: first click sets one corner, second click completes the shape). On the final click, the build mode populates a `BlockSet` with all positions in the shape.
3. The `BlockSet` runs through the **client pipeline** (`ModifierSystem` → `ConstraintSystem`), which multiplies positions via modifiers and marks invalid ones.
4. A packet is sent to the server containing the build mode, click positions, and all context needed to reproduce the result.

### Server Flow
1. `PacketHandler` receives the packet and calls `BuildPipeline.SERVER.runServerPipeline(...)`.
2. The **server pipeline** (`BuildModeSystem` → `ModifierSystemServer` → `ConstraintSystem`) regenerates the same `BlockSet` from scratch using the packet data — the server never trusts the client's block positions.
3. `PacketHandler` iterates `blockSet.validEntries()` and applies the actual world changes.

### Preview
While the player is mid-sequence (between clicks), `BuildPipelineClient.getPreviewBlocks()` runs each frame to show what would be built. The preview also runs through the pipeline so modifiers and constraints are visualized live.

## Pipeline Stages
- `BuildModeSystem` — generates initial positions from the build mode (server only; client populates BlockSet before pipeline)
- `ModifierSystem` / `ModifierSystemServer` — mirrors/arrays/radials the block set
- `ConstraintSystem` — marks entries with `BlockStatus` rejection reasons (not removal). Checks: max blocks, only-placed-blocks, max-hardness, require-tools, breaking-disabled. Runs for both breaking and replacing existing blocks during placement.

## Gradual and huge builds
- `BuildQueue` spreads world changes over ticks (items are paid and undo recorded up front). With `animateBuilds`, placements are announced (`BuildAnimationS2CPacket`, drawn by `BuildAnimations`) and land 8 ticks later. `layerNewest` orders them ground-up; keep that, or sand falls. Undo restores top-down. Queued changes are already paid for, so `finishAll` runs on server stopping (before the save) and `finish` on logout.
- Two histories (`UndoManager.Scope`): editor edits (`recordEdit`) and everything else. Packets say which; `ANY` (the no-scope Java calls) takes the newest of both and is for tests. `MixinKeyboardHandler` takes the editor's undo/redo keys ahead of every other listener.
- Above `BigGhost.THRESHOLD` blocks the client no longer computes the `BlockSet`: `BigGhost` prepares the preview on a worker thread and the click sends the packet directly.
- The server still prepares a build in one tick (2M blocks: about 14 s). BlockPos-keyed hash maps collide heavily at that size.
- The preview shader drops fragments below 10% alpha, texture alpha included (`checkerboard.png` is 58/255).

## Anchor toolbar (preview lock)
While a preview is locked, `hud/BuildHud` draws a Create-style tool bar in the world (no screen). Controls follow Create: hold the radial menu key and scroll to pick a tool (`isToolMenuHeld`; Shift+key opens the radial menu), Ctrl+scroll uses it (+Shift = 5 blocks). Tools (`BuildPipelineClient.AnchorTool`): move (pushes the pointed side), up/down, position (right-click moves it to the looked-at spot instead of building), rotate 90° (generator shapes only, via `ROTATE_Y`), edit, overview. Moves go through `reanchor`, which recomputes the preview like the server.
- Clicks while anchored (`handleClick`): right-click builds or does the tool's job (position, edit, overview); blocks with a menu keep their click (`leavesClickToBlock`) unless sneaking. Left-click releases, twice if the anchor was moved, turned or edited, and works even with survival breaking off.
- Survival without enough blocks keeps the anchor (`anchorPartial`); `dropBuilt` takes what now stands out of the preview.
- Check: `-Pebonly=anchor-ux` (`AnchorUxTest`, real key presses).

## Copy / Paste (`clipboard/`)
Radial mode `BuildModeEnum.COPY` (EDIT category). Two clicks pick a box (`ClipboardClient`), which becomes an ordinary anchor with its own tools (position, move, lift, rotate, flip, copy/move). The last picked tool is kept across pastes and copies; disabling building drops a held copy (a shape anchor stays). It never goes through the build pipeline: `ClipboardC2SPacket` sends the corners, `ClipboardServer` keeps its own `Clip`, and a paste only sends origin + `Clip.Transform`.
- Creative stamps states and block-entity data. Survival strips both (`Materials.survivalState`) and charges `Materials.cost` per block.
- Move relocates the real blocks, all or nothing, after the survival breaking rules.
- Undo uses `UndoManager.recordReversible`, so refunds and block-entity data are exact.
- Check: `-Pebonly=copy-paste` (`CopyPasteTest`).

## World editor (`editor/`)
Design and phases: `docs/world-editor-design.md`; feature reference: `docs/axiom-reference.md` (learn behaviour from Axiom, never copy its code, assets or text).
- Client (`editor/client`): `EditorSession` outlives `EditorScreen`; the camera is detached by `mixin/MixinCamera` and only changes what is drawn. `EditorMath` is plain geometry (unit tested).
- Server (`editor/server`): the client sends box + operation; a selection that is not a box (`Region` with `Voxels`) is uploaded first (`EditorSelectionC2SPacket`, in parts) and named by id. `MoveJob` reads everything, then removes, then places, so source and destination may overlap.
- Selecting: `Wand` (flood, pure), `client/Picker` (wand and lasso against the world), `client/SelectionMask` (mesh of a shaped selection), `client/MoveTool` (gizmo and ghost via `render/EditorGhost`).
- Clipboard (`EditorClip`, not the Copy build mode's `clipboard/Clip`): both sides take the same copy, the client to show it, the server with chest contents; pasting is a `MoveJob` that only places. `MoveTool` carries either a selection or a copy. Save writes on the client through `SchematicWriter`.
- A schematic paste is the same carry: `client/SchematicPaste` sends the blocks through the schematic upload path, the server trusts none of it (no block entity data; command blocks only for `canUseGameMasterBlocks`). Check: `-Pebonly=editor-library` (`SchematicEditorTest`), `SchematicPasteGameTests`.
- Regenerate (`editor/server/RegenJob`): `RegenWorld` is a throwaway `ServerLevel` in a temp folder, its own dimension key, never ticked; the job polls its chunk source, generates the chunks plus a ring, runs `postProcessGeneration`, then copies the selected places. Test real world gen in the Nether (`RegenGameTests`): the test overworld is flat.
- `SelectionShapes` (grow, shrink, parts; unit tested) and `client/SelectBrush` (freehand) only change the client's selection.
- Stacking is `MoveRequest.copies` (a copy move, `MoveJob` reads each source once and places it per copy). Drain is `EditOp.DRAIN`, a `RegionJob` operation that dries waterlogged blocks in place.
- `client/AnalyzeScreen` counts a selection on the client (loaded chunks only) and hands a block to Replace.
- Entities (`editor/server/EditorEntities`, `EntityRecord`, `EntitySwap`; `editor/GridMotion` unit tested): Move, Copy, Paste and Delete carry item frames, paintings and armour stands. Undo finds the side in the world by UUID and saves it as it is now before putting the other side down, so nothing is doubled; unloaded or vanished ones are left. Check: `EntityGameTests`, `-Pebonly=editor-entities`.
- Biomes (`editor/server/BiomeJob`) are not block changes: the job has its own `UndoManager.Reversal`, per cube of 4. Symmetry and the mask do not apply.
- Paint modes: the biome brush (`BiomeBrush`, `BiomeJob` fed by dabs) and Scatter (`Scatter`, `server/ScatterJob`, `ScatterSpots`), each with its own stroke packet through `EditorServer.brush`. Check: `-Pebonly=editor-paint`, `PaintModeGameTests`.
- Symmetry (`editor/Symmetry`, unit tested): the client sends it on change and on opening, the server keeps it per player and each job's `set` repeats the change on the other sides (`RegionJob` repeats the operation). Records must allow revisits when it is on. Regenerate ignores it.
- Masks and mixes (`Mask`, `Mix`, `Noise`) are evaluated by the same code on both sides over `Mask.World` (`LevelView.of`). A mask must see the world as before the edit: `RegionJob` gathers matching blocks before changing any, `Stroke` caches per column, `Mask.Heights` caches ground.
- Paths (`editor/path/PathPlan`): the client preview (`client/PathTool`) and the server (`PlanJob`) run the same plan from points + `PathSettings`.
- Slabs and stairs on ramps and roads (`editor/SurfaceSteps`, `editor/StepMaterial`): optional (`Steps`, off by default) on Flatten slope mode (`BrushSettings.steps`/`stepMaterial`, `Stroke.exactTarget`/`stepField`, `StrokeJob`, ghost preview in `client/Brush`) and Path roads (`PathSettings.steps`, `PathPlan`, `PlanJob` preserves computed stair shapes). Finds `_slab`/`_stairs` by registry name stem (vanilla + modded) and warns clearly when absent. Check: `SurfaceStepsTest`, `StepsGameTests`, `-Pebonly=editor-steps`.
- `RegionJob` walks it in slices as a `BuildQueue` bulk step; `EditRecord` is the compact undo entry. Blocks are set with `utilities/QuietBlocks` (no neighbour updates) so undo is exact.
- Brushes (`editor/brush`): `Stroke` is the height math, shared by the client preview (`editor/client/Brush`) and the server (`editor/server/StrokeJob`). Every height comes from the ground before the stroke plus how much brush a column has had, so nothing piles up. `Terrain` says what is ground, plant or built. Strokes apply while drawn, as a bulk step that waits for more dabs, one `EditRecord(true)` per stroke. 3D brush modes (`BrushSettings.Mode`: `SCULPT` on Raise/Lower, `ROUGHEN`/`MELT` on Smooth) use `editor/brush/Sculpt` (3D Euclidean distance transform, seeded noise, floating-block cleanup, melt protrusion) and `editor/server/SculptJob` (chunk/row-sliced per tick, `EditRecord.original` for pre-stroke state/mask); preview draws a sphere outline (`BrushRenderer`). Check: `-Pebonly=editor-sculpt` and `SculptGameTests`.
- View button (`client/ViewAids` state, `ViewPanel` screen, `ViewRenderer`, `HiddenBlocks`): client only. Full bright is a client-only night vision effect, never the gamma option. Check: `-Pebonly=editor-view`.
- Permission: `EditorServer.allowed` (creative or operator, not spectator).
- Check: `-Pebonly=world-editor` (`WorldEditorTest`) and the `editor*` (incl. `MoveGameTests`) and `brush*` GameTests (`-PbigEdit` adds the 1M-block timing).

## Block lists
Every list of blocks searches with `utilities/ItemQuery` (JEI's syntax) through `screen/BlockSearch`, scrolls with a draggable `screen/ScrollBar`, and every search field clears on right click (`screen/SearchBox`; `Ui.clearOnRightClick` for owo). New lists use these. The block grid is `screen/BlockGrid`; the editor's list windows get search and bar from `ListScreen`. The World Editor's Fill and Replace take a building `BlockPalette` per slot (`EditRequest.pattern`, `editor/PaletteFill`, shared by server and counts; hotbar slots are read on the server). Check: `-Pebonly=block-lists` (`BlockListTest`).

## Palettes and floor designer
- `palette/BlockPool`: which blocks a palette may use, from block properties (full cube, no block entity, breakable, not falling/fluid/leaves/ore/TNT) plus a short name list; `Source` ALL_ARCHITECTURAL / CRAFTABLE (recipe results, cached per recipe manager) / AVAILABLE (inventory + `registerAvailability` providers, e.g. ME), optional mod filter; lights are blocks with light >= 12. The rules (`accepts`, `Traits`) are pure and unit tested.
- `PaletteSuggester` is the CIELAB engine (pure): `Mode.ARCHITECTURAL` and `Role`/`roleTarget`/`pickRole` give the 70/20/10 roles; every pick gets `familyBonus` for the first block's material/mod. `SurfacePaletteGenerator.compose` runs the 5-slot rules on plain swatches; `generate` feeds it `BlockColorCache` + `BlockPool`.
- `shape/FloorDesigner` `Style.COMPOSED` stacks `ComposerConfig` layers (field, frame, focal, hidden lights) on the full room rectangle and drops detail until `balance` is within `MAX_FRAMING`/`MAX_ACCENT`. A WEATHERED field writes grid value `WEAR` (5), which is not a palette slot: `SurfaceRecipe.wear()` holds a picked block, otherwise `SurfaceSwaps.wornFrom` finds a close look-alike of the base block. Code that indexes blocks by grid value needs `SurfaceRecipe.KINDS` entries, not `SLOTS`. Check: `ArchitecturalPaletteTest`, `FloorComposerTest`.

## Themed rooms
Ready-made halls for other mods' machines: `shape/ThemedRooms.java` (index and files in `data/shapewright/rooms`) and `screen/ThemedRoomsScreen.java`, opened from a card in the Shape Generator.
- A room is an ordinary schematic under the reserved name `themed/<id>`; `themed/<id>_spots` is the same with colored glass where machines go. `SchematicLibrary.load` reads these from the jar, so preview, substitutions, cost, undo and big builds need no special case. The server needs the same jar.
- **Never edit the `.schem` files, `_guide.json` or `index.json` by hand**: they are written by `export.sh` in the local room simulator (`X:\Dev\Minecraft\room-sim-mock`, see its `TOOLS.md`). They hold block names only, no mod art.
- **Machine guide:** `<id>_guide.json` says which block belongs on every marked spot (real ids, English fallback names, boxes in the `.schem`'s own coordinates; `whole` = one box per big machine). `shape/RoomGuide.frame` turns those into places relative to the shape's anchor, by the same steps as `ShapeGenerator.generateLabeled` (upright quarter turns, crop, anchor; null for parts, modifiers, tilts, click sizing or following the ground): change both together, `ThemedRoomsTest` in `common` compares them. `screen/RoomMachineList` lists them and lights them up through `ShapePreview.marks`. `render/RoomGuides` outlines and names the empty spots near the player, in a locked preview and in built rooms, which it remembers per world in `config/shapewright-rooms.json` on the client only (other players do not see them; a room shows while enough of its sampled blocks stand, so undo hides it).
- New room: export it, add `shapewright.themed_room.<id>` and `.description` to `en_us.json` (and `shapewright.themed_rooms.mod.<modid>` for a new mod).
- Size limit: `ServerConfig.creativeMaxRoomBlocks` (1,000,000; files saved with the old default of 500,000 are raised on load), applied by `getMaxBlocksPlaced(player, shape)` to shipped rooms only; every other build keeps `creativeMaxBlocksPlaced`. What may be dug grows with the blocks built (`PacketHandler`).
- `index.json`: `mod` is the heading in the list (`minecraft` = no mods, `mix` = several), `mods` the mods whose blocks it uses. `nexus_base` is the mega base, one schematic like the rest.
- "Set into the ground" = `clear_inside` at `dig` (`TerrainBlender.CLEAR_DIG`) plus an anchor at the room's `floor` layer.
- Tests: `-Pebonly=themed-rooms` with Create in `neoforge/run/mods` (the screen and one room), `-Pebonly=themed-gallery` with all the mods (every room, or `-Pebrooms=a,b`; pictures from the cameras in `neoforge/run/themed-cams.json`, a copy of the simulator's `_cams.json`). Both judge every block in the server world, then undo. A room with Draconic Evolution's energy core is also finished and charged there (`EnergyCoreTest`).

## UI looks
Every screen is drawn with the shared gui kit (`client/kit/`: AE2 look, Light/Dark and Frosted Glass (`guiGlass`) from the display cog, per-screen GUI scale). Under glass the theme's opaque surface colours (`panelBg`, `rowBg`, ...) are the typical look; fill surfaces with its `*Fill` fields or `fillFor(...)` so they stay translucent. owo screens also have `Ui.iconBtn`, `Ui.segmented`, `Ui.stepper`, `Ui.collapsibleHeader`, `Ui.swatch` and `Ui.dropBtn` (chevron sprite, not a font arrow). Non-owo screens use `KitUi` and the kit widgets (`ScreenWidgets`); owo screens use `screen/Ui` and `UiParts`. A screen implements `KitScaled`, adds `KitUi.display(...).trigger(...)` top right, and takes all colours from the theme (`KitUi.Role`). `scripts/lint-gui-text.py` flags shadowed text and hex text colours. The in-world HUD (`hud/BuildHud`, `living/client/LivingHud`) still uses `hud/HudLook` / `HudSkins`. Icons come from `textures/gui/kit_icons_mono.png` (96x16, owner's sheet: do not regenerate), white on every theme except the stars (`KitSprites.whiteIcons`); icon buttons are at least 15 px and a header's controls share one height and y. Check: `-Pebonly=kit-screens` (`KitScreensTest`, run in a 1920x1080 window: cog, popover, both themes, scales, fit, icon buttons overlap nothing and line up with their header, screenshots in `eb-selftest-*-light-closed.png` / `-dark-closed.png`).

## World preview
`BlockPreviewRenderer` draws blocks from `GhostMesh` (per chunk layer vertex buffers, built only when the shape, relative to its corner, changes) plus one box; `PreviewMotion` adds the glide/turn lag to the pose. Per-block outlines remain only where there are no blocks to show (breaking, nothing placeable in hand).

## BlockEntry Status
- `BlockEntry.status` (default `VALID`) carries rejection reasons from `ConstraintSystem`.
- `BlockSet.validEntries()` / `validPositions()` filter to valid entries.
- Server skips non-valid entries; client renderer shows rejection visuals (red tint + outline via `BlockPreviewRenderer`, item stacks via `BreakDisplayTracker`).

## Living builds (Wright's Hammer)

`common/.../living/`. A build is a `Spec` (kind, control points, height, width, style, material, openings), saved per
dimension in `server/LivingData`. Blocks are always regenerated from the spec: `Generator` (geometry in `gen/`) ->
`Plan` of `Piece`s -> `Material` family -> `Blueprint` of block states. The client uses the same code for ghosts.

- `server/LivingServer`: every action is "make this build match this spec". It diffs against the recorded cells, pays
  the net cost (inventory, then ME), and only then changes the world. A refund is only what was recorded as paid for a
  block that is still standing, which is what makes duping impossible; keep it that way.
- `client/LivingClient`: the tool. Its public methods are also what the showcase drives.
- Packets are in `net/`, registered by both loaders. Claim checks go through `IPlatformHelper.mayBreak/mayPlace`.
- Tests: `:common:test` (geometry), `runGameTestServer` (`LivingGameTests`: item conservation, ME payment),
  `runSelftest -Pebonly=living` with AE2 + guideme jars in `neoforge/run/mods` (`LivingShowcase`: plays the whole
  feature, records `run/living-showcase.mp4`, needs ffmpeg).

## Gradle Commands
```powershell
.\gradlew.bat :common:compileJava
.\gradlew.bat :fabric:compileJava :neoforge:compileJava
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
```

## In-game selftest (NeoForge)
`neoforge/.../SelfTest.java` (copied from the `neoforge-ingame-selftest` skill, same as hungry-loop) runs unattended in a scratch world: `.\gradlew.bat :neoforge:runSelftest` (JDK 21 `JAVA_HOME`), then read `neoforge/run/eb-selftest.txt` and `neoforge/run/screenshots/eb-selftest-*.png`. Scenario `floor-anchor` locks a checkerboard FLOOR, uses the lift/move/rotate tools, builds it and checks the server world equals the client preview. Prove new scenarios by breaking the fix first (`MUTATION-TEST`). The suite switches build animation off (scenarios read the world shortly after building); `BigBuildTest` switches it on for gradual, huge and too-big builds.

## Shape generator and the web editor (web/)

The web editor (web/src/gen) is the reference for shape generation. Ported to Java with exact parity in 5.14.0: modifier stacks (`ShapeMods`, on the dense `VoxelGrid`, same size limits and skip rules), sculpts (`SculptCode` format in `SculptCodec`, type `SCULPT`), groups (`GroupLayout`), mirror planes, hidden shapes, names. `ShapeParams` normalises like web/src/gen/params.ts. Generation order follows web/README.md "File format and generation order".
- JSON (`ShapeTemplateStorage`) uses the web editor's field names (`mods` `[{kind,on,v}]`, `sculpt`, `name`, `hidden`, `mirror`, `parts[].group`, `groups`, `center_block`/`centerBlock`).
- Packet layout: `ShapeParamsCodec`, version `WIRE_VERSION` (also the NeoForge channel version). Bump it on any layout change. `ShapeMods.Kind` and enum ordinals are sent: only append.
- Parity fixtures: `common/src/test/resources/web-parity/*.json`, checked by `WebParityTest`. Regenerate after changing web generation: `cd web; $env:WEB_PARITY_DIR='../common/src/test/resources/web-parity'; npx vitest run tests/web-parity.dump.test.ts`.
- Known intended difference: inside a group with modifiers, mirror or repeat the mod keeps which part each block came from (its block); the web editor paints those blocks with the main shape's block.
- Schematic blocks this game doesn't have: `ShapeMaterials.of` keeps them as `STRUCTURE_VOID` stand-ins (`isMissing`), which the pipeline turns into `BlockStatus.MISSING_BLOCK` entries: shown with the missing texture, never placed. Swaps go in `ShapeParams.substitutions` under the unknown id (Materials screen; `ShapeMaterials.unknownBlocks` lists them). The station's ghost preview draws them from `Blueprint.leftOut`. Check: `-Pebonly=shape-missing`.

## Drone Station (NeoForge only, needs AE2)
Merged in from Applied Automata (Travelboy22, MIT: `THIRD_PARTY_NOTICES.md`). Code in `neoforge/.../drones/`, assets and data under the `shapewright` namespace in `neoforge/src/main/resources`, lang keys in common's `en_us.json`.
- **AE2 stays optional.** `Shapewright` calls `Drones.init` only when `ae2` is loaded, and nothing outside `drones/` may reference a `drones` class. No `@EventBusSubscriber` in `drones/`: FML loads annotated classes whether or not AE2 exists. Add handlers to the list in `Drones.init` (it puts each `@SubscribeEvent` method on the mod or game bus by event type).
- Data that names drone content carries `neoforge:conditions` `mod_loaded ae2` (recipes, advancements, loot table); tag entries use `"required": false`, otherwise a pack without AE2 loses the whole tag (vanilla `mineable/pickaxe`!). The guide book recipe and `GuideBookRecipe` also need Patchouli.
- Schematics: `drones/schematic/SchematicFormat` reads Litematic, Sponge v1-3, structure `.nbt` and MCEdit `.schematic` into `SparseCells` (16^3 sections, same y-major cell index). The server keeps files in `<world>/data/shapewright/schematics/<sha256>.bin` (`BlueprintStore`); the block entity saves only the hash and size. The hologram is uploaded to vertex buffers once (`HologramMesh`) and drawn by `client/renderer/HologramRenderer` from `RenderLevelStageEvent` over `DroneStationBlockEntity.clientStations()`, never from the block entity renderer: a BER only runs once its chunk section was on screen, so a tall build's station could be out of view and the hologram missing. Schematic transfers are offered per `blueprintRevision`; `replaceBlueprint` bumps it and offers, and `onLoad` only assigns one when it is 0 (a runtime-placed station loads a tick late; a new revision there dropped the pending transfer). In-game check: `-Pebonly=drone-hologram` with AE2 in `neoforge/run/mods` and a big file at `neoforge/run/schematics/mars.schem`. Blocks this game doesn't have can be replaced from the top of the Materials tab: the station keeps `replacements` (unknown id -> block id, saved and synced) and passes them to every parse, client and server; `Blueprint.missing` lists all unknown ids, replaced or not. `ReplaceBlockPacket` swaps in the wall form for wall signs/torches. The picker is `BlockPickerScreen.everyBlock` (the normal one only has full cubes). The materials list's scrollbar must stay inside the list or vanilla ignores clicks on it. Check: `-Pebonly=drone-replace` with AE2 in `neoforge/run/mods`. Speed comes from AE2 upgrade cards (`construction/AccelCards`: ids and factors, `Upgrades.add` at common setup; the block entity is an `IUpgradeableObject`, so AE2's card items install themselves; the screen's card column sends `StationCardPacket`): a carded station may send that many times the base drones within `construction/ServerLoad`'s milliseconds (`CYCLE_LOAD`) whatever the server's load. Clearing cost is mostly loot modifiers, then ME inserts: `clearingDrops` reuses single-block drops of `#shapewright:plain_terrain` with cards, and `holdStores`/`flushStores` batch the landing loop's inserts. Only `VISUAL_DRONES_PER_TICK` launch packets go out per tick. Stock is `StationLogistics.available` (a simulated extract when the network's list shows too few), never the cached list alone: MEGA bulk cells list 0 of forms they can hand out. `BulkCellGameTests` needs a megacells jar in `neoforge/run-gametest/mods`. The list's search box reads JEI's syntax (`utilities/ItemQuery`, unit tested; `MaterialSearch` supplies the text per AE key and caches it) and `Show` filters on stored/remaining/craftable, all client side; `drone-replace` covers both. The Schematics tab picks through `SchematicLibraryScreen` (its second constructor takes the entry source and an "unavailable" reason; the station adds `.schematic` files and the size limit); check: `-Pebonly=drone-picker` with AE2 in `neoforge/run/mods`. Wand: `client/WandControls` implements common `buildpipeline/ExternalAnchor` (set through `ExternalAnchor.Holder`), so `KeyBindings` hands it the radial-menu key and the nudge keys while a linked wand is held, and draws the tool bar through `BuildHud.toolBar`; moves are predicted with `clientPredictPlacement` and sent as `PlaceBlueprintPacket` (absolute offset + rotation, server clamps and `forceSync`s). Before and during a build the preview is ghost blocks: `client/renderer/StationGhosts` builds a `BigGhost.Model` per blueprint and rotation on a worker (relative to station + offset, so a move rebuilds nothing) and common `render/GhostPreview` draws it with `BigGhostMesh` and `PreviewMotion`; the wireframe is skipped then unless `ghostBlocks` is off (`drone-hologram` turns it off to measure the outline). During a build `GhostPreview.setHideBuilt` makes `BigGhostMesh` scan its blocks against the world (`SCAN_PER_FRAME` a frame) and remake changed sections (at most every `REBUILD_NANOS`), so each ghost goes as its block lands; it is drawn at `BUILDING_GHOST_SIZE` and the station screen's Preview button hides it for that build only (`clientHideHologram`, client side). Ranges: `hologramRange` (client) for the preview; drones are culled per drone in `DroneStationRenderer` (`droneRange`, behind-camera, cargo only within `cargoRange`), the BER view distance is 1024, and launches go to players within `droneSyncRadius` + the flight distance. Drone landings schedule `BuildAnimations.schedule`. Check: `-Pebonly=drone-wand` with AE2 in `neoforge/run/mods`. Builds: a cancelled break/place event (claims, Lootr) skips the spot (`SKIP_REFUSED`, counted in `refusedSkips`) instead of halting; fluids are cleared like blocks, flowing ones included, drained with `BUILD_FLAGS` (no neighbour updates) and stored via `StationLogistics.storeFluid`. Check: `-Pebonly=drone-fluids` (OP-override build into a flooded box with a refused chest). Before a solid block lands, `pushEntitiesOut` moves living things/armor stands/vehicles just outside `buildArea()` (`freeSpotOutside`), and a player in the way makes the delivery hover (`playerInTheWay`). Check: `-Pebonly=drone-entities`. Both are options from the screen (`StartBuildPacket` drainFluids/moveMobs -> `setBuildOptions`, saved on the station); the screen remembers them and the obstacle mode in the client config's `build` section. Check: `-Pebonly=drone-keep` (Keep + Leave, and the ghost going during the build). Edges: `construction/EdgeBlend.plan` (at `finishSurvey`, CLEAR mode only, width from `StartBuildPacket.edgeWidth`, capped by `maxEdgeWidth`) lists cuts (per column top-down) and dirt fills outside the box; phases `EDGE_CUT` (after CLEAR) and `EDGE_FILL` (after BUILD), appended to `BuildPhase` because the client gets the ordinal; deliveries use cell -1 (no physics pass). Only `EdgeBlend.natural` blocks are cut; a column stops at anything else and its neighbours keep ground up to it. The chunk queue grows by the width. Check: `-Pebonly=drone-edges`. Fluids while clearing (drain on): `breakAsBuilder` removes a block touching fluid quietly (`breakIntoNetwork(..., quiet)`: `levelEvent` 2001 + air with `BUILD_FLAGS`) and drains a waterlogged block's own water; after CLEAR a `SWEEP` phase (`tickSweep`) puts cells with unwanted fluid back on `toClear` and clears again, at most `MAX_SWEEP_ROUNDS`. Check: `-Pebonly=drone-leaks`.
- Tests: `.\gradlew.bat :neoforge:runGameTestServer` (game dir `neoforge/run-gametest`, AE2 + Patchouli on the gametest source set only). `-PwithKubeJS` adds KubeJS and its script; `-PbigSchematic=<file>` runs the big-schematic perf test and writes `neoforge/run-gametest/swtest-bigschematic.txt`. Verify the no-AE2 case with `:neoforge:runServer` (the main runtime has no AE2).
