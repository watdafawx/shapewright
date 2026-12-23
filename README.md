<p align="center"><img src="docs/banner.png" alt="Shapewright" width="840"></p>
<p align="center"><img src="docs/icon.gif" alt="Shapewright Icon" width="96"></p>

Shapewright is a building mod for Minecraft 1.21.1 (NeoForge and Fabric). Pick a shape, deform it, preview it in the world and place it in one click. It also has mirrors, arrays, build modes, architectural palettes, a layered room floor designer and a block randomizer. Works in survival mode too.

> **Based on [Effortless Building](https://github.com/Requios/effortless-building-multi) by Requios** (LGPLv3). Shapewright is a fork that has grown into its own mod, with a new id, so it does not replace or conflict with the original.

* **Shape Generator** with 35+ parametric shapes (including **Roof**, **Frustum**, **Catenary Cable**, **Ring**, **Quarter Pipe**, **Ellipse**, **Bezier Tube**, and **Equation**), combine parts (unite, subtract, intersect, exclude), tilt, rotate, and inspect interiors with the **Y-layer slice scrubber**
* **Equation Studio**: visual 2D & 3D formula gallery with 14 built-in presets, Desmos-style tweak sliders, clickable math chips, live 3D preview, and syntax validation
* **Unified Surface Designer (Floor / Wall / Ceiling)**: **Composed Room** layered floor generator (Plain, Weathered, Parquet, Herringbone, Diagonal Tile, Edge Gradient, **Tumbling Blocks**, **Octagon & Dot** + Inset Border, Double Pinstripe, Corner Bosses, Runner, **Greek Key** + Medallion/Octagon/Diamond/Compass + auto-spaced **Hidden Lighting**), oriented wood/pillar parquet export, block-texture canvas preview with scroll-wheel zoom, live survival stock + 1-click **Swap Missing**
* **Modpack- & Survival-Aware Palette Engine**: CIELAB **Architectural (70/20/10)** harmony with material-family pairing across any modpack, `All Blocks` / `Craftable` / `Inventory (+ ME)` source filtering, auto-discovered modded light blocks, and live **hover-to-preview** in the 3D test room
* **Fox UI 1.4.0 (Light, Dark & Frosted Glass)**: AE2-inspired interface with live Light, Dark, and **Frosted Glass** (blurred world, translucent panels) themes plus per-screen GUI scale from the top-right settings cog
* **Smooth Fit**: automatically fits curved shapes with slabs and stairs of your held block (sampled 8×8×8 per block)
* **Modifiers**: twist, taper, shear, wave, bend, grow/shrink, noise, decimate, with a movable origin
* **Docked live-world editing**: lock a preview in the world, nudge/rotate/toggle **Flush Floor** with the anchor toolbar or docked side panel, and see real block textures
* **Place and break** many blocks at once, mirror, array, radial mirror, undo and redo
* **World editor**: fly a free camera, box out a region and fill, replace or delete it (creative and operators)
* **Block palettes**, schematics, pixel art, JSON-extensible designs/themes, randomizer bag
* **Fully supported in survival mode** (with optional AE2 ME network integration)
* **Drone Station** (NeoForge, with AE2): drones build a whole schematic (`.litematic`, `.schem`, `.nbt`, old `.schematic`) from your ME network. From [Applied Automata](https://github.com/Travelboy22/AppliedAutomata) by Travelboy22 (MIT)

## Screenshots

### Equation Studio (2D & 3D)
![Equation Studio 3D Water Ripple](docs/equation-studio-3d.png)
*Equation Studio with 3D isometric preset thumbnails, live 3D Water Ripple preview, Desmos-style Amplitude/Frequency sliders, and clickable math chips.*

![Equation Studio 2D Curves](docs/equation-studio-2d.png)
*Browse 14 ready-made 2D curves and 3D surfaces (Sine Wave, Parabola, Heart, Four-Point Star, Infinity Loop, Water Ripple, Volcano Crater, Rolling Hills, and more) without memorizing formulas.*

### Unified Surface Designer (Floor / Wall / Ceiling)
![Surface Designer Floor tab](docs/surface-designer-floor.png)
*Surface Designer Floor tab: visual style tiles, Brush/Fill/Erase/Pick/Mirror/Grid/Undo/Redo canvas tools, and 5-block palette with lockable swatches.*

![Surface Designer Ceiling tab](docs/surface-designer-ceiling.png)
*Ceiling tab with 2-layer 3D Coffered relief depth (also supports Ribbed Vault, Recessed Dome, Chandelier, Timber Beams, and Skylight).*

### Roofs, Smooth Fit & Shape Modifiers
![Gambrel Roof in the Shape Generator](docs/shapegen-roof.png)
*Gambrel roof in the Shape Generator (supports Gable, Hip, Shed, and Gambrel styles with pitch, overhang, ridge length, and gable end toggles).*

![Twisted, tapered star in the Shape Generator](docs/shapegen-twist.png)
*Star prism with twist 180 and taper, with the gizmo on.*

![Bent and waved arch in the Shape Generator](docs/shapegen-bend.png)
*Arch with bend 90 and wave. The Modifiers section lists what changed.*

![Shape preview with real block textures](docs/shapegen-blocks.png)
*The preview draws the real block textures of your blocks, parts and palette.*

![Palette preview](docs/shapegen-palette.png)
*A palette (noisy gradient from deepslate bricks to grass) shown with its real blocks.*

## Wright's Hammer: living builds

Draw walls, railings, stairs and bridges as lines, then keep editing them: bend them, cut doors and windows, swap style
and material, or take them down for a full refund. Survival friendly, and it pays from your ME network (AE2) too.

Craft it with two iron ingots, a copper ingot and two sticks (iron, copper, iron across the top; sticks down the middle). Hold the menu key (Left Alt) and scroll to switch tools;
Ctrl+scroll changes style, Shift+scroll changes material, Alt+right-click changes how the HUD looks.

## Shape Generator
Open it from Shape mode in the radial menu (hold ALT). The left side lists Shapes, Designs, and Saved templates; the middle holds settings grouped into Design, Shape, Heights, Rotation, Modifiers, and Build; the right side shows a live 3D/slice preview.

**New parametric shapes & tools:**
* **Equation & Equation Studio**: build 2D curves (`Curve`, `Below`, `Above`) or 3D height maps (`Surface`, `Solid`) from formulas like `y = 2sin(x)` or `z = 2cos(sqrt(x^2 + y^2))`. Open **Equation Studio** for a visual preset gallery, `a`/`b` tweak sliders, and clickable math chips, or pick directly from the inline **Examples** dropdown.
* **Surface Designer** (opened from Floor or Box): design multi-block **Floors**, **Walls** (tiled bays, doorways, 3D depth), and **Ceilings** (1–3 layer 3D relief) with the **Smart Palette Generator** (`Random Palette` and `Match Locked` HSL color harmony).
* **Architectural & curve shapes**: **Roof** (Gable, Hip, Shed, Gambrel), **Frustum**, **Catenary Cable**, **Ring / Circle**, **Quarter Pipe**, **Ellipse**, and **Bezier Tube**.
* **Smooth Fit** (`Fit: Off / Slabs / Slabs + stairs`): replaces blocky curved edges with matching slabs and stairs of your held block (works on spheres, ellipsoids, tori, domes, cones, capsules, ramps, ellipses, tubes, and equations).
* **Anchor toolbar & docked side panel**: lock a preview in the world, then hold `Left Alt` and scroll to pick a tool and `Ctrl+scroll` to use it (add `Shift` for 5 blocks): push the side you look at, raise it, put it where you right-click, or turn it. Right-click builds, left-click lets go. Or dock the settings to a side panel with quick nudge buttons.
* **Copy / Paste**: pick the mode on the radial menu, right-click two corners, then right-click where it should go and again to paste. Rotate, flip or switch to **Move** from the anchor toolbar. Survival pays for the blocks (inventory, then ME network).
* **JSON-extensible Designs & Themes**: drop `.json` files in `config/shapewright/designs/` or edit `config/shapewright/floor_themes.json` (hot-reloaded when opening the screen).

**Modifiers** reshape any shape (and every part of it) while keeping its layers, so walls stay solid:

* **Twist**: rotates each layer around an axis, like Blender's twist
* **Taper**: scales layers toward one end
* **Shear**, **Wave**, **Bend**: slide layers sideways, in a ripple, or along an arc
* **Grow / Shrink**: add or remove a shell of blocks
* **Noise** and **Decimate**: rough up or thin out the surface (stable for a given seed)

Choose the deform axis and an origin (start, center, end plus x/y/z offsets). The **Gizmo** tab toggles the red/green/blue axis gizmo at the anchor and a yellow cross at the modifier origin, in the Shape Generator preview.

## Build Modes

Hold ALT to open the radial menu and select a build mode. With a block in hand, right-click to pick the starting position. Aim somewhere else, then right-click again to build the shape.

Build modes can be used to place blocks, break blocks, and interact with certain blocks. When holding a tool, right-clicking will interact with all the blocks in the shape. For example, stripping logs with an axe, pathing with a shovel, tilling with a hoe, and placing liquids with a bucket.

![The radial menu: build modes, start point, filling and quick settings](docs/build-modes.png)

Available build modes:
* Disabled
* Single
* Line
* Wall
* Floor
* Cube
* Diagonal Line
* Diagonal Wall
* Slope Floor
* Circle
* Cylinder
* Sphere

On the right side of the radial menu you can find additional options for each build mode. On the left side you can find buttons for undo/redo, replace options, opening the modifier settings and config screens.

## Build Modifiers

Modifiers can place additional blocks for each block you placed. You can enable any number of modifiers in the modifier settings. Open the modifier settings with the button in the radial menu, or use the keybind (default NUMPAD+).

* Mirror. Place a mirror at a position of a certain size. Each block placed on one side gets mirrored to the other side.
* Array. Copies the block you placed in a certain direction a certain number of times. Useful for repeated builds like tunnels and walls.
* Radial Mirror. Divides an area in slices around a central point. Each slice copies your block placements.

![The modifier settings screen with Mirror, Array and Radial Mirror](docs/modifiers.png)

![A pyramid mirrored across a plane, preview locked](docs/modifier-world.png)

## Randomizer Tool

This item allows you to place random blocks. Configure the tool by shift-rightclicking when in hand. 

* Use it in combination with build modes and build modifiers.
* While placing a shape, you can open the randomizer tool and change its settings. You can preview those settings in realtime!
* Setting the ratio of an empty slot will cause air gaps to appear in your shape.

Crafting recipe: 3 iron ingots, 1 redstone dust, 1 any flower.

## Replace Options
Use the button to the left of the radial menu to cycle through replace options.

* **Replace Only Air**: You can only place blocks where there was air. Replaceables such as short grass and ferns can still be replaced.
* **Replace Blocks And Air**: You can replace blocks and air.
* **Replace Only Blocks**: You can only replace blocks, not air.
* **Filter By Offhand**: You can only replace blocks that match the block in your offhand.

## World editor

* **Selection operations**: Select → Adjust → Operations opens palette replacement (several pairs at once), material-family swaps, water/lava fill, hollow, enclosed-hole fill, gravity settling and snow. Each action uses the selection and mask and takes one undo step. Family swaps infer counterparts from registry names and preserve shared state properties.
Press Right Shift (or the radial menu button) to edit the world from a free camera. Your character stays where it is. It needs creative mode or operator rights.

* **Camera**: WASD flies, Space and Shift go up and down, Sprint is faster. Right drag looks around, middle drag orbits (with Shift it pans), the wheel flies toward the pointer. **F** frames the selection, **Go there** brings your character to the camera.
* **Select**: drag on the ground to draw a box. Drag a face to pull it (Shift moves the whole box, Ctrl starts a new box), Ctrl + wheel pushes a face by one block (Shift: five), arrows and Page Up/Down move the box. Corner and size can also be typed.
* **Wand** (**7**): click a block to take everything like it that touches it. **Same block**, **Same state** or **Any solid**; joined by their sides, corners too, or across a one block gap; **Surface only** takes the top layer of the ground and not the earth under it. Up to 200,000 blocks at a time.
* **Lasso** (**8**): draw a loop on screen to take what is seen inside it. **Depth** (Ctrl + wheel) reaches further behind those blocks. Switch it to **Draw: brush** to paint a selection over blocks instead (Ctrl + wheel sets the size, **Surface only** leaves what is underneath).
* **Adjust** (beside the tools, with **Select**): **Grow** or **Shrink** the selection by a block, or keep only its **Shell**, **Walls**, **Floor**, **Top** or **Edges**, then fill, delete or replace just that.
* **Add and take away**: the button beside the tools sets whether a new pick replaces the selection, adds to it, takes away from it or keeps the overlap, for boxes too. With the wand and lasso, Ctrl adds and Ctrl+Shift takes away.
* **Move** (**9**): pull the red, green and blue arrows or turn the orange ring; see-through blocks show where it will land. **R** turns, **M** mirrors, **U** flips upside down, **C** leaves a copy behind, arrows and Page Up/Down nudge, **Enter** applies. Chest contents and both halves of doors and beds come along. Blocks you may not break or place (claims) stay put.
* **Copy and paste**: **Copy** (Ctrl+C) or **Cut** (Ctrl+X) the selection, then **Paste** (Ctrl+V) puts a see-through copy where you point. Click to set it elsewhere or drag the arrows and ring, **R**, **M** and **U** turn and mirror it, **Enter** pastes. Chest contents come along. The copy stays until you leave the world.
* **Schematics**: **Schematic...** (above the selection) opens the schematic library. Pick a `.schem`, `.litematic` or `.nbt` and carry it like a paste: click to set it down, drag the arrows and ring, **R**, **M** and **U** turn and mirror it, **Enter** places it, one undo takes it back. The file is read on your computer, so the server does not need it. It brings blocks only (no chest contents or command block text), command, structure and jigsaw blocks only for operators in creative, and no more than the editor's block limit.
* **Save**: writes the selection as `.schem`, `.litematic` or `.nbt` into the `schematics` folder, where Shapewright's own schematic list, Litematica and Create can load it. Chest contents are not part of the file.
* **World gen** (beside the tools): **Regenerate** has world gen make the selection again, to repair mined or blown-up ground. Take just the selected blocks or the **Whole chunks** they are in, with the **Same seed** (what was there to begin with, or what your mods generate now) or a **New seed** (something else, which may not meet the land around it), over **All blocks** or **Only gaps**. The mask applies, and one undo takes it back. Mobs do not come back, structure chests get fresh loot, and it works on up to 1,024 chunks at a time, all of which must be loaded (within your view distance).
* **Symmetry** (**Sym** in the top bar): edits are made on the other sides too, mirrored east-west, north-south or both, or turned by a half or by quarters about a line (**Centre** moves it to the selection or what you look at). It works with Fill, Replace, Delete, brushes, paths, Move and Paste, and one undo takes all sides back. The other sides get the same blocks, so on uneven ground a brush's copy does not follow the land there.
* **Entities**: item frames (with what they hold), paintings and armour stands go along with Move, Copy, Cut and Paste, turned, mirrored and flipped with the blocks, each on the same face of the same block. **Delete** and **Cut** take away the ones on and in the blocks they take, and undo puts them back. **Entities** in the Move and Paste panel switches it off. Players, mobs, dropped items and minecarts stay where they are.
* **Stack** (in **Move**): set **Copies** to put down several in a row, each as far on as the first. **Beside** and **Above** step by the selection's own width or height.
* **Slopes**: set **Flatten**'s shape to **slope**, click where the ramp should lead, then drag from the other end. Turn **Steps** on and choose one material to finish gentle ramps with slabs and steeper ones with uphill stairs (and corner stairs where a slope turns); the slab and stairs are found from the block's registry name, including modded families. Also available as **Steps** on **Path** roads.
* **Biome** (in **Adjust**): gives the selection another biome. It changes in cubes of 4 blocks.
* **Count** (in **Adjust**): lists what the selection is made of. Click a block to set it up for **Replace**.
* **Drain** (in **Adjust**): takes water and lava out of the selection, waterlogged blocks included.
* **View** (in the top bar): a **Ruler** (click block after block for each leg's length and x, y, z offsets and the total; **Backspace** takes a point back, **Esc** or **Clear** removes them; nothing is selected or painted while it is on), markers for **Unseen blocks** (barrier, light, structure void), **Full bright** for caves and night (your brightness setting is not touched) and **Block info** (name, position, biome of the block under the pointer). All of it ends when the editor closes.
* **Paint a biome** (**6**, then **Blocks** at the top of the panel until it says **Biome**): pick a biome (or Alt+click the world to take the one there) and drag. It reaches the **Radius** around the pointer and the **Height** up and down from it, or the **Whole height** of the world; the outline shows which cubes of 4 blocks change. One stroke is one undo step.
* **Scatter** (**6**, mode **Scatter**): copy something in **Select** (Ctrl+C), then drag over the ground to sprinkle copies of it. **Spacing** sets how many empty blocks stay between them, **Random turns** and **Random mirror** vary them. Each stands on the ground, only goes into air and plants (so copies never overlap each other or anything built), and is left out where the ground rises more than 2 blocks under it. The mask, **Natural ground only** and **Inside selection** apply. Chests arrive empty, and item frames and armour stands are not scattered.
* **Mix**: **Paint**, paths, and (with the **Mix** button) Fill and Replace can use up to four blocks, each with its share, spread as speckle, patches, ragged patches, cells, rock strata, a bottom-to-top gradient, rings or a checkerboard, at the size you set.
* **Mask** (beside the tools): limit what brushes, Fill, Replace, Delete and paths touch: only (or all but) up to four blocks, between two heights, on ground of a chosen steepness, or only blocks with an open side.
* **Path** (**0**): click points on the ground and a smooth curve runs through them; drag a point to move it, Del removes it, arrows and Page Up/Down or Ctrl + wheel nudge it, **Enter** builds. A **road** lies on the ground: **Cut and fill** levels it to the path's height with a sloped **Shoulder**, otherwise it follows the terrain. A **tube** runs through the air from point to point, with a height and a **Sag** for hanging cables. See-through blocks show the result before you build, orange marks what gets cut. Up to 64 points and 2,000 blocks of length.
* **Edit**: **Fill** (everything or air only), **Replace** one block with another (stairs, slabs and so on keep their facing), **Delete**. Click a block slot to pick from all blocks, or Alt + click a block in the world.
* **Brushes** (keys **2** to **6**, **1** selects boxes again): drag on the ground and it changes as you go. Ctrl + wheel sets the radius.
  * **Flatten** levels to the height you start on. Alt + click a block to lock a height instead. **Flat** is how far it goes, **Smooth** blends with the neighbours, **Natural** gives a soft, ragged edge. Before you click, a grid shows the result (green rises, orange is cut) and the blocks added and taken.
  * **Raise** and **Lower** keep building or digging while held. Switch **Shape** to **3D** to sculpt walls, overhangs and ceilings along their face instead of columns of ground.
  * **Smooth** evens out bumps; switch **Mode** to **roughen** for irregular 3D surfaces with seeded noise (no floating single blocks) or **melt** to wear away sharp corners and spikes.
  * **Paint** repaints the surface with up to three blocks in noise, random, checker or ring patterns.
  * **Natural ground only** (on by default) leaves anything built alone, **Clear plants** takes grass, flowers and trees out of the way, and **Inside selection** keeps a brush within the selected box.
* **Undo**: Ctrl+Z / Ctrl+Y, or the buttons. One stroke or action is one step. A running edit can be stopped, which takes back what it had done.

Edits do not update neighbouring blocks, so undo restores the edited blocks exactly. Grass covered by a fill can still turn to dirt over time, as under any block. The server config sets whether the editor is allowed, the largest box and how fast it works.

## Undo and Redo
Press CTRL+Z to undo and CTRL+Y to redo placing blocks.

## Survival-friendly
Playing this mod in survival mode is fully supported. All actions consume the right number of blocks from your inventory. It is fully configurable, so you can find settings that feel balanced for you. 

Here's a small sample of what you can configure:
* How far away you can place blocks
* The maximum number of blocks placed at once
* The maximum size of the mirror and array
* Whether you can break and replace multiple blocks at once, including if tools are required, if they should use durability, etc. By default, you can break and replace blocks that you placed in the same play session.

The functional settings can be found in the radial menu. On a server, you can only edit functional settings if you are an admin.

![Functional settings: reach, limits, breaking and tool rules](docs/server-config.png)

## Installing
Needs to be installed on both server and client. Requires owo-lib on the client. Optional: Applied Energistics 2 (pull materials from an ME network).

Saved data from the old Effortless Building ids (client config, palettes, shape templates, per-world settings) is moved to the new names the first time you start.

## Building
```
./gradlew build
```
Needs JDK 21. See `AGENTS.md` for architecture notes.

## Credits
* **Effortless Building** by [Requios](https://github.com/Requios): the original mod this is based on. Thanks to everyone who ported it: Grimmauld (1.16), Dashos (fake player fixes) and manapart (1.19).
* Radial Menu inspired by [Chisels & Bits](https://www.curseforge.com/minecraft/mc-mods/chisels-bits) by AlgorithmX2.
* Build Modes inspired by [Linear](https://www.curseforge.com/minecraft/mc-mods/linear) by Tschipp.
* Ellipse, Bezier Tube and Equation shapes and the slab/stair block fitting are new implementations of ideas from [curvegen](https://github.com/Neil-001/curvegen) by Neil-001 (MIT).
* Shapewright by [watdafawx](https://github.com/watdafawx).

## License
LGPL-3.0, same as the original. See `LICENSE`. Significant changes from Effortless Building are listed in the git history.
