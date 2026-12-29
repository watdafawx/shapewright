## 5.19.77

Update the client.

- Fixed: Shapewright hid the hotbar, health and XP bar behind other mods' screens that use Fox UI (for example Fox's Tweaks' Item Magnet and Magnetar screens), and could blur the world behind them. Only Shapewright's own screens do that now.

## 5.19.76

Update the client.

- Block swaps made in the Shape Generator's Materials tab are now remembered per schematic, so they are still there after you rejoin and pick the schematic again. "Reset swaps" forgets them.

## 5.19.75

Update the server and the client.

- Wright's Hammer has a new 3D model: a copper-bound mallet with a pulsing blueprint core.
- **Drone Station: "Clear conflicts"**, a new "Blocks in the way" setting. It removes only what stands where the schematic puts a block and leaves the world alone where the schematic has air. "Clear them" is now called "Clear everything": it empties the whole box. (In Shape mode, "Replace Blocks And Air" already clears only conflicts.)
- **The Personal Drone Array builds like a station.** With it worn in survival, a shape or schematic becomes a job: it takes materials from your inventory and, through your wireless terminal, your ME network, asks AE2 to craft what is missing and places blocks as they arrive. It keeps the build's chunks loaded, so you can walk off. The 2,000-block survival cap doesn't apply ("Drone Array Block Limit" in Server Settings, 1,048,576 by default; 0 turns these builds off).
- Progress shows above the hotbar. Sneak + right-click an unlinked Architect's Wand to pause or resume; `/shapewright array stop` cancels; undo takes back what was built. The job is saved with the world and carries on when you are back.
- Fixed: a double slab, candles, pickles and the like were charged as one, and undoing a broken double slab gave a second slab away.
- Fixed: a build could use up a filled shulker box, or another stack with its own data, as a plain block.

## 5.19.74

Update the server and the client.

- A Drone Station's preview no longer stays on screen after the station is broken, or comes back after you switch the preview off and walk away.
- The Architect's Wand works anywhere within wand range of the schematic, not only of the station. Before, moving a big schematic from more than that range away from its station was silently put back.

## 5.19.73

Update the client.

- **Resizable windows:** drag an edge or the bottom right corner of the Shape Generator, Block Palette, Surface Designer, Equation Studio, Anchored Preview, Undo History, Schematic Library and Materials screens. Right-click an edge to go back to the default. Each screen remembers its size, separately from its GUI scale.
- **owo-lib is no longer needed.** Every screen is drawn with the bundled Fox UI. You can remove owo-lib if no other mod uses it.
- **NeoForge only** from now on: there is no Fabric download any more.
- Long menus and dropdown lists, such as styles and saved designs, scroll instead of spreading into columns.
- A long group title in the Shape Generator's library no longer cuts off its count.

## 5.19.63

Update the client. Your theme, Frosted Glass and GUI scale choices are kept.

- **New Frosted Glass look:** buttons, fields and lists keep AE2's own shapes under glass, with see-through faces and the light-blue selection with dark text. Secondary text stays readable over a bright world, as do the picked block slot in the World Editor and the Drone Station's status line.
- **Display menu (the cog):**
  - Dragging the GUI scale slider works; it only took clicks before.
  - The click that closes the menu no longer reaches the screen underneath, so it can't drop a stack you are holding.
- **Fox UI 1.4.0:** the display menu, popovers and per-screen GUI scale now come from the bundled Fox UI, shared with Fox's Tweaks and Botany Gardens.

## 5.19.62

**Update both client and server.** The Drone Station network protocol changed (`15`).

- **Drone Station Materials tab parity:**
  - **Swap any block** in the schematic for another block (preserving shared blockstate properties like facing/half/axis) with a **Reset** button to restore originals.
  - **AE2 autocrafting** directly from the Materials tab: per-row **Craft** button and **Craft (N)** action bar button to start crafting jobs on the station's ME network.
  - **JEI / EMI bookmarks** (**BM / Unbookmark**) and **Create Clipboard** export for missing materials.

## 5.19.61

**Update both client and server.** The Drone Station network protocol changed (`14`). The Personal Drone Array requires NeoForge, AE2, and Curios.

- **Personal Drone Array (Curios):** wearable pair of floating AE2-style drone satellites in their own `drone_array` Curios slot (keeps backpacks and armor free). Deploys construction drones from your shoulders during animated Shapewright builds, with smooth trailing, rotating cores, retractable launch bays, and unobscured 1st-person view.
- **Unlinked Architect's Wand shortcut:** while wearing the Personal Drone Array, right-clicking an unlinked Architect's Wand opens the Shape Generator (linked wands still control their Drone Station).
- **Improved AE2 wireless terminal lookup:** checks AE2's real connection, range, and power state across inventory and Curios slots (including AE2WTLib universal terminals), skipping unlinked or unpowered terminals instead of stopping at the first one.

## 5.19.60

**Update both client and server.** The Drone Station network protocol changed. These features require NeoForge and AE2.

- **Open Station** from the Architect's Wand toolbar, or use Alt + right-click with any tool. Sneak + right-click a station to link it.
- **Remote access** works beyond view distance, up to 256 blocks from the station by default. The station chunk loads temporarily. If your session expires while the chunk is unloaded, visit the station to renew access.
- **New textures and animations** give the station a recessed launch bay, vented sides, a rear port and a split hatch. Station lights animate during builds, the wand crystal pulses, and drones have animated thrusters.
- **Faster drone rendering** skips off-screen drones, reuses lighting and sprite data, and simplifies distant cargo. Visual limits adapt to low FPS without changing build speed. Set `maxVisibleCargo` in `shapewright-drones-client.toml` to adjust the default of 32 carried blocks per station, or use 0 to hide cargo.

## 5.19.59

Update the client; the server can stay on 5.19.58.

- **All previews stay clear past render-distance fog:** pushed shader fog back while drawing every ghost preview (shapes, themed rooms, copy/paste, big ghosts, and Drone Station), so far towers on large builds no longer wash out into fog at low render distance.
- **Drone Station — preview survives unloaded station chunks:** cached the active ghost preview on the client by station position so flying past 10 chunks from the station block no longer hides the preview while inspecting large builds.

## 5.19.58

Update both the server and the client.

- **Drone Station — Preview Opacity slider:** added a `⚙` settings button next to **Preview** that opens a popover with a draggable **Preview Opacity** slider (`10%–100%`), saved in `shapewright-drones-client.toml`.
- **Drone Station — Long-range Architect's Wand & preview:** wand range is now measured to the nearest edge of the loaded schematic instead of only the station block, and default range limits were raised (`maxWandDistance` 256, `maxInteractDistance` 256, `maxOffsetHorizontal` 128) for large builds.

## 5.19.57

Update both the server and the client.

- **Schematic Library — remembers last folder:** the schematic picker now remembers the last folder filter you chose between openings and across restarts (falling back to All if that folder no longer exists).
- **5 rebuilt themed rooms (non-dome silhouettes, watertight shells, full FramedBlocks & modded deco palettes):**
  - **Riftline Power Complex** (`mix_power`): asymmetric cantilevered power megastructure with angled mega-trusses, skybridges, Extreme Reactors, Mekanism fission/fusion, Powah and MekMM bays.
  - **Faultline Bastion** (`draconic_core`): armored containment bastion in BetterBlockZ gunmetal/titanium & Infused Obsidian around a sunken Tier-8 Draconic Energy Core crater and Fusion Crafting bay.
  - **Suncomb Conservatory** (`bees_hive`): six interlocking hexagonal solarpunk apiary pavilions with stepped copper-and-honeycomb roofs and flowering terraces.
  - **Crimson Crater Bastion** (`neovitae_sanctum`): armored hip-roofed obsidian & bloodstone bastion with five tapered obelisks descending into an octagonal Tier-6 Blood Altar crater.
  - **Split-Core Complex** (`mekanism_lab`): three leaning titanium-and-gunmetal Mekanism towers linked by glass sky-tubes around a glazed SPS atrium, Induction Matrix, Thermal Evaporation Plant and 5× ore processing line.

## 5.19.56

Update both the server and the client.

- **Drone Station Framed Blocks & AE2 cable support (NeoForge):** Sponge `.schem` schematics now keep their `framedblocks:framed_tile` camo covers and `ae2:cable_bus` cable parts when built by a Drone Station, instead of placing bare wooden frames.
- **Themed Rooms — Export `.schem` button:** export any themed room straight to `schematics/shapewright/<id>.schem` with real machine blocks stamped into their guide spots (instead of placeholder glass) and Framed Blocks / AE2 covers preserved for Drone Stations or other builders.
- **3 new themed rooms:**
  - **Astral Orrery Citadel** (`magi_n1`) and **Astral Orrery Citadel (Alloy)** (`magi_n1b`): cruciform magitech mega-hubs for Occultism, Forbidden & Arcanus, Ars Nouveau, Neo Vitae, Iron's Spellbooks, EvilCraft, Mahou Tsukai, Reliquary and Apotheosis, in arcane stone and BetterBlockZ/Chipped alloy palettes.
  - **Grand Star Observatory** (`ars_observatory_v2`): a multi-dome Ars Nouveau observatory with a watertight coffered night-sky vault, framed armillary sphere, star-map floor and flanking pavilions.

## 5.19.55

Update the client; the server can stay on 5.19.54.

- **Connected textures in previews (NeoForge):** blocks whose texture joins up with their neighbors, such as those of Rechiseled, Chipped or Connected Glass, do so in previews too: while you build, paste or move, and in the 3D views of the Shape Generator, the Surface Designer, the Themed Rooms and the Block Palette. Before, each showed its own border. Shapes so big that the 3D view simplifies them still show plain blocks.
- **Block Palette, the picked blocks (Advanced):** drag one to move it, scroll over one to use more or less of it, and right-click one to pin it, so suggestions keep it. Two new buttons sort them from dark to light and reverse them.
- **Block Palette, suggestions (Advanced):** tick "From search" to only get blocks your search shows. Suggestions also prefer blocks about as smooth or as busy as the first one.
- **Stained glass in the Block Palette's 3D room** is see-through now.

## 5.19.54

Update both the server and the client.

- **Themed rooms tell you which machine goes where:** the Themed Rooms screen lists every machine a room has places for, with how many. Point at one and its places light up in the 3D preview. In the world, the empty spots near you are outlined, in the locked preview and in rooms you build from now on. Look at one to see its name, mod and size; the outline goes once something stands there. It works with and without the colored glass. Turn it off in the Themed Rooms screen, or with a key you can set under Controls. Only the player who places a room sees its guide.
- **21 new themed rooms for Applied Energistics 2 and its addons** (Neo ECO AE Extension, Advanced AE, Extended AE, Extended AE Plus, MEGA Cells and more). They are built with many decoration mods; blocks from mods you do not have are swapped for similar ones.
  - **Gigantic:** Aegis Monolith, Sounding Whale, Ember Exchange and Veridian Rift Citadel, up to 227 x 163 x 275 blocks. They have corridors behind the machines and free bays to grow into.
  - **Large:** The Singularity, Singularity Prime, AE2 Nova, ME Data Center and Certus Citadel.
  - **Smaller:** Ion Slipway, Violet Orrery, Ember Fault, Manta Relay, Dataspine, Astrolabe, Cryo Monolith, Skybronze Vault, Polar Cascade, Tidal Array, Ember Stack and Night Bloom.
  - In Dataspine, Astrolabe, Cryo Monolith and Skybronze Vault some machines still need a cable from you.
- **Schematics keep AE2 cables and Framed Blocks covers:** cables are placed with their color and kind, and framed blocks with the block they are covered in. Both are in the materials list, and undo gives them back.
- **Less memory for themed rooms:** rooms you looked at no longer all stay in memory.
- **Themed Rooms list:** the scrollbar is drawn properly now.
- **Warnings about a room can be read in full:** missing mods and the server's block limit come first now, and the description makes room for them. Point at a shortened description to read all of it.
- **Quantum Gate rebuilt at the front:** a pale hall, three ring arches and a lit stripe in the floor now lead to the gate, instead of a dark corridor.
- **Themed rooms work in survival:** a room has its own block limit there too, the new "Max Blocks Per Themed Room" for survival in the server settings, and is no longer cut off at 64 blocks per side. You still pay for every block. "Set into the ground" now digs natural ground for a room in survival as well, if breaking is allowed.
- **Undo in survival:** fences, glass panes and walls that joined up with their neighbors stayed behind and were not refunded. They are now.

## 5.19.53

Update both the server and the client.

- **Eight themed rooms rebuilt from scratch:** Storehouse, White Lab, Sealed Library, Processing Plant, Data Cathedral, Quantum Gate, Machine Hall and Reactor Silo. They were mostly one big hall with flat walls. Now each is a building to walk through: side rooms, galleries, bridges, sunken floors and cellars, with an outside that follows the inside.
- **The Nexus is much bigger:** the Power Station, the Energy Core and the Ossuary mob farm are now wings of the mega base, next to the five rooms it had, and there is a second domed hall. Under the concourse runs a subway with three stations and a working minecart line. It is 344 x 472 blocks and about 642,000 blocks in one build.
- **Walls with depth:** the other rooms got pilasters, recessed panels, framed windows and ledges, inside and out, instead of flat walls.
- **New themed room, The Ossuary:** a mob farm for Draconic Evolution, Hostile Neural Networks, Mob Grinding Utils, Industrial Foregoing and Ars Nouveau, 101 x 159 blocks. You walk in through a horned skull, along a ribcage with four Data Center shells. Seven spawner cells stand round one glass kill chamber. The floors of six become Ars warp portals: throw in a warp scroll made inside the chamber, with 9,000 source in the jar below. The wither skeleton cell uses a pair of Draconic portals. From the middle of the deck you are close enough to all seven spawners. The chamber does not hold a Wither.
- **New themed room, the Energy Core:** for Draconic Evolution, 83 x 88 blocks. A round hall built around the largest energy core: the core block already hangs in the middle, with the space for its sphere kept free. Place the four 3 x 3 stabilizers by hand, set the core to tier 8 and press Assemble Core. Twelve pylons stand around it, with a lit foot behind each for your power link (a Flux Networks point or plug, a cable or a crystal): the purple side takes power in, the orange side gives it out. A new pylon gives power; click its sphere to make it take power in.
- **Themed rooms have real entrances:** each has a gateway of its own, made for what is inside.
- **Max Blocks Per Themed Room is now 1,000,000** (it was 500,000), so the Nexus fits. Servers still on the old default move up by themselves; any other value stays as you set it.
- **Missing machine markers:** in 16 rooms some of the colored glass that shows where machines go was left out. It is all there now.
- **Reactor silo:** the way in ended three blocks above the gallery, so you could not walk back out. Stairs lead down now.
- **Animated mod icon:** the mod list and launchers such as Hopper now show the animated Shapewright icon instead of the old one.

## 5.19.49

Update both the server and the client.

- **New themed room, the Power Station:** for Powah, Mekanism Generators, Mekanism: More Machine and Extreme Reactors, 133 x 153 blocks. An Extreme Reactors reactor with two turbines and Mekanism's fission reactor, fusion reactor and industrial turbine are already built; add the fuel, the blades of the Mekanism turbine and the machines marked by colored glass. Once its blades are in, break and replace one block of that turbine so it starts. Six sites for Large Wind Generators stand far enough apart that all of them run.
- **Oritech hall:** its entrance was closed off by a panel of lights. The way in is open now, and the reactor silo has a clearer one too. If you already built the hall, break the 3 x 3 panel behind the door.

## 5.19.48

Update both the server and the client.

- **Themed Rooms:** a new card under Starter designs in the Shape Generator with 22 big ready-made buildings, inside and out. Look at one in 3D, whole or cut open at each level, then place it or edit its blocks first. You get the building; machines, tracks and water are yours to add, and colored glass can mark where they belong. There are rooms for Create, Applied Energistics 2, Oritech, Modern Industrialization, Mekanism, Ars Nouveau, Occultism, Neo Vitae and Productive Bees, two that mix several mods, and two that need no mods. Blocks of a mod you do not have become similar vanilla ones.
- **Quantum Citadel, for AE2 with its addons:** made for Neo ECO AE Extension, Advanced AE, Extended AE and MEGA Cells. It has bays for 24 full-size ECO machines, eight of each kind, around a 7 x 7 x 7 quantum computer, plus room for an assembler matrix and a wall of MEGA storage.
- **The Nexus, a mega base:** a power station, a processing plant, a storage vault, a conclave and a grotto, joined by a glass concourse with a domed core in the middle. Power, items and source each have their own line under its glass floor. It is 270 x 297 blocks and about 336,000 blocks in one build.
- **Lit inside:** the rooms hold invisible light blocks so they are not dark. Survival players cannot get those blocks, so there the lamps are up to you.
- **New server setting:** Max Blocks Per Themed Room (500,000 by default, creative only). The limit for all other builds stays as it was.
- **Dig it in:** schematics have a third setting for clearing the ground. It also digs away the ground where the walls and floors go, so a build can stand in a hillside or have a cellar. Undo brings the ground back.

## 5.19.47

Only the client needs updating.

- **Surface Designer, rebuilt:** four live designs for your size and blocks (Quiet, Framed, Patterned, Ornate), a Simple to Detailed slider, pins that survive a shuffle, separate Design and Paint modes, and a 3D view for walls and ceilings. Every block shows how many it needs, with swaps one click away. Designs can be saved, reopened and changed, and one you closed without saving is kept under Open.
- **Any room size:** floors are made at exactly the size you ask for, from 5 x 5, even or odd. Patterns, frames and lights are centered either way.
- **Weathering looks like wear:** weathered floors get patches of a block close to the base (cracked, cobbled or mossy where there is one) instead of scattered blocks of a contrasting color. The Worn base row under Materials lets you pick another.
- **Palette generator:** pick a building style (Castle, Modern, Medieval, Industrial, Fantasy, Natural) and choose from six palettes drawn as small rooms. Lock blocks, swap one for something similar, keep to what you own, star favorites, or send a palette to the Surface Designer. The old tools are under Advanced.
- **Shape Generator:** a compact shape list with previews on hover, an optional grid, and a library that folds away (Ctrl+F brings it back). Starter designs, favorites, recent shapes and saved presets, Basic and Advanced settings, and handles in the preview to drag a shape bigger or smaller.
- **Fox UI 1.2.0:** readable text in the Dark theme, and Frosted Glass now blurs the world behind menus and hides the HUD.

## 5.19.46

Only the client needs updating.

- **Woven wood floors:** Parquet and Herringbone floors (and the Parquet and Herringbone fields of Composed Room) now lay blocks that have a grain (logs, stripped logs, basalt, pillars, bamboo blocks) along their plank: basketweave squares alternate east-west and north-south, and each herringbone plank turns against its neighbors, so the pattern shows in the wood itself.
- **Survival stock in the Surface Designer:** a thin bar under each palette swatch shows how much of that slot's blocks you have (inventory plus a linked ME network), and its tooltip reads have / need. A Stock line sums it up, and **Swap Missing** swaps every unlocked slot you are short of for the closest-coloured block you have enough of.
- **Floor for a room:** other screens can open the Surface Designer sized to a room, with the room's most common wall block locked as the trim (the next one as the base) and the rest of the palette matched to them.
## 5.19.45

Only the client needs updating.

- **Three classic floor patterns in Composed Room:** two new fields, **Tumbling Blocks** (stacked 3D cubes: light tops, mid left faces, dark right faces) and **Octagon and Dot** (Victorian octagons in grout with a dot where four meet; hidden lights sit in the octagon centers), and a new frame, **Greek Key** (a 5-block meander along the walls, mirrored at each wall's middle, with a square boss in every corner; rooms under 23 blocks get the Inset Border instead).
- These patterns are never thinned out to keep the floor calm: the cube shading, the dots and the key stay, and only the optional detail (bands, focal size) is trimmed around them.
- **No glazed terracotta in generated palettes:** its arrow faces fought every floor pattern, so the palette generator now leaves it out.

## 5.19.44

Only the client needs updating.

- **AE2 look, exactly:** buttons, panels, fields, slots, scrollbars, switches and tick boxes now use AE2's own shapes and colours, and the Dark theme uses AE2 Darkmode's. Done, Use Floor, Build it and other main buttons no longer have a green outline and green bar under them: they are ordinary AE2 buttons.
- **Selection is one colour:** picked tabs, tools, toggles and tiles light up in AE2's light blue instead of an outline with a bar under it. Floor style tiles were ringed in gold and palette swatches in blue: both now use blue. Hotbar slots in use on the Palette screen are tinted blue instead of green, and the layer slider fills in blue instead of gold.
- Popovers no longer cast a drop shadow, and sliders no longer get an outline on hover.

## 5.19.43

Only the client needs updating.

- **Surface Designer:** rebuilt on the Fox UI kit. The Floor / Wall / Ceiling tabs and the Brush / Fill / Erase / Pick tools are connected strips, Undo and Redo are icon buttons that grey out when there is nothing to step, sizes use the kit's stepper (wheel, Shift for bigger steps), dropdowns show the drawn chevron and Advanced is a collapsible header. The five palette swatches sit under the canvas with the block picker, lock, block source, Random / Match and themes, so the palette is in view at 1080p without scrolling. Every style tile shows its name on hover.
- **Composed Room is the default floor:** it is the first tile, and its Field, Frame, Focal Point and Hidden Lighting controls replace Outline. Randomize picks a new set of layers.
- **Palette source:** Random and Match can take their blocks from all architectural blocks, only craftable blocks, or only what is in your inventory.
- **Canvas:** cells show the block's own texture once they are 6 px or bigger. The wheel zooms 1x to 4x around the cursor, a middle drag pans, and 0 fits the grid again.
- **Palette screen:** the block grid and the suggestions leave out TNT, ores, unbreakable and functional blocks by default. A dropdown next to the search box switches to craftable blocks, your inventory, or every scanned block. The suggestion modes sit in a 3 x 3 grid.

## 5.19.42

Only the client needs updating.

- **Shape Generator:** the Shapes / Designs / Saved and 3D / Top / Front / Side tabs are connected strips, Undo and Redo are icon buttons that grey out when there is nothing to step, section headers use the kit's chevron header, and dropdowns (including Export) show the drawn chevron. Mirror X, Y and Z are one row of X / Y / Z toggles.
- **Layer slider:** under the preview, drag along the slider to show the build up to a layer (look inside a hollow shape, or at each step of stairs). The "All" button shows every layer again.
- **Palette:** the All blocks / Favorites / Presets tabs are one strip, the suggestion modes sit in an even grid, and the suggestion count and band width use the kit's stepper.
- **Architectural palettes:** a new Architectural suggestion builds palettes by the 70/20/10 rule. It picks a calm base, a close-value secondary like a weathered twin, a trim with strong light/dark contrast and a matched accent. Suggestions now prefer blocks of the same material or mod, so Create, Chipped or Quark blocks pair with their own family.
- **Palette generator works with any modpack:** blocks are chosen by their properties rather than a vanilla name list. Accents can use any modded light block, not only the six vanilla lights. The generator can also limit itself to craftable blocks, blocks in your inventory, or a single mod.
- **Composed Room floor style:** builds a room floor from four layers: a calm field (plain, weathered, parquet, herringbone, diagonal tile or edge gradient), a frame (inset border, double pinstripe, corner bosses or runner), a focal point (medallion, octagon, diamond or compass) and optional hidden lights. Lights sit on an even grid 5-6 blocks apart to keep the room mob-proof. The style fills any rectangular room and keeps details in proportion, so small rooms stay calm. Long rooms get one focal point per bay.

## 5.19.41

Only the client needs updating.

- Bundles Fox UI 1.1.0.
- **Frosted Glass:** a switch in the settings gear, under Light / Dark, makes every screen's panels, lists, buttons and fields see-through glass in either theme. Text stays readable over bright and dark worlds.
- Dropdown buttons show a drawn chevron instead of a font arrow.

## 5.19.40

- Bundles [Fox UI 1.0.0](https://github.com/watdafawx/Fox-UI/releases/tag/v1.0.0). No separate library download is needed.
- All screens now share the same controls, including the Drone Station and World Editor. The settings gear opens theme and scale options. Ctrl-click switches themes and Shift-click cycles the screen scale. Headers and scrollbars have improved spacing. The old Look option now applies only to the in-world HUD.
- The interface takes inspiration from Applied Energistics 2 by Team AppliedEnergistics and the AE2 Darkmode 1.4 resource pack. Both are optional.

## 5.19.39

Only the client needs updating.

- **New GUI icons:** AE2's eight-tooth settings gear and the padded icon sheet, drawn white on light and dark buttons like AE2's. The display cog is never smaller than 15 px.
- **Aligned headers:** on the Palette, Floor Designer, Equation Studio and Materials screens the buttons, search box and cog now share one height and line up. The Drone Station and editor lists no longer put their right-hand text under the scrollbar, and long list-window titles end in "...".

## 5.19.38

Only the client needs updating.

- **Every screen uses the shared GUI kit.** The AE2 look (with AE2 installed it uses AE2's own textures), kit buttons, switches, sliders, scrollbars, fields and item slots, on every screen: Modifiers, Materials, Schematic Library, Shape Generator, Equation Studio, Palette, Floor Designer, Undo History, Anchor View, Pixel Art, Block Picker, Randomizer, the radial menu, the config screens, the Drone Station and the World Editor with its list windows.
- **Light and Dark themes**, picked from a gear button at the top right of each screen. Ctrl + click flips the theme, Shift + click steps the GUI scale.
- **A GUI scale for each screen** (Game, Auto or a fixed size), kept in `config/shapewright-screen-scale.properties`.
- The old "Look" choice for menus is gone from the client config; it only skins the in-world HUD now.

## 5.19.37

Only the client needs updating.

- **Copy keeps the tool you picked.** A paste no longer switches back to Position, and the next copy starts with the same tool.
- **Disable drops a held copy**, so its tools and preview leave the screen. An anchored shape still stays.

## 5.19.36

Update the server. Update the client too for the new wording; an older one still joins.

- **World Editor: Go there works in survival.** Flight from armor or curios (the `creative_flight` attribute) now counts, and you arrive flying. With a jetpack, or no flight at all, you arrive with 30 seconds of Slow Falling, so you can start the jetpack without fall damage. In survival it won't put you inside blocks.

## 5.19.35

Update the server and the client (both, or the client is refused).

- **Block lists search like JEI.** The block picker, the palette's block grid, Materials, and the World Editor's Analyze and Biomes windows read `@mod`, `#tag`, `$tooltip`, `&id`, `%tab`, `-exclude`, `a|b` and `"two words"`. A plain word looks at the name, id and tooltip. The web editor's block picker reads `@mod`, `&id`, `#category`, `-` and `|`.
- **Scrollbars you can drag** on the block picker, the palette grid, Materials and the World Editor's list windows.
- **Right-click a search box to clear it.**
- **World Editor: fill and replace from a palette.** Click **Fill with** or **Replace with**, then **Palette…**: hotbar slots or picked blocks, every pattern, your favorites and the presets, as in build modes. Picking a single block again takes the palette off the slot.
- The web editor's block picker no longer stops at 600 blocks; more load as you scroll.

## 5.19.34

Update the server and the client (both, or the client is refused).

- **The World Editor has its own undo history.** Undo, Redo, History and Ctrl+Z / Ctrl+Y inside the editor only ever touch editor edits. Outside it they only touch your builds. So to take back an editor edit, do it from the editor.
- **No other mod's undo goes off in the editor.** The editor takes its undo and redo keys before anything else hears them.
- **Editor edits are faster to write.** Each block no longer reads and notifies its neighbours (writing 17,000 blocks went from 35 ms to 8 ms in a test world).

## 5.19.33

Update the server and the client.

- **Drone Station takes acceleration cards.** It has 4 card slots beside its screen, like AE2's machines: click a card you carry to put it in (shift + click for all), click an installed card to take it out. Shift + right-clicking the station with a card or with empty hands works too. Cards multiply. AE2 Speed Card x2 each (4 = x16), ExpandedAE Greater Acceleration and AE2 Overclocked cards x8, InsaneAE Turbo x8, Overclock x64, Hypersonic x512, Warp x4096. A station without cards builds as before.
- **Load button** (next to Build): how much of each server tick a carded station may use, even on a busy server. Low 5 ms, Medium 10 ms, High 20 ms (`cardLoadLowMs`, `cardLoadMediumMs`, `cardLoadHighMs` in the server config). A very strong card just fills that and never more; at most `maxDronesPerTick` (128) either way.
- **Clearing is cheaper.** Drops go into the ME network once a tick per item instead of once a block. With cards, plain stone, dirt, sand and logs also skip the pack's loot modifiers, the biggest cost of clearing.
- At high speeds only some of the drones are shown flying.
- The big **OP override** button is gone. Creative players and operators hold Ctrl + Shift and **Build** turns into it.
- **Drone Station with MEGA Cells bulk cells.** A bulk cell with a compression card shows 0 blocks (or nuggets) although they can be taken out of its ingots. The station read that 0 and kept crafting more. It now counts what the network can actually hand out, in the Materials list too.

## 5.19.31

Only the client needs updating.

- **Drone Station: search the Materials list.** It works like JEI's search: words match the name or tooltip, `@mod`, `#tag`, `$tooltip`, `&id`, `%creative tab`, `-word` to leave out, `a|b` for either. Right-click clears it, Ctrl+F jumps to it.
- **Show button** next to it: All, Missing (the ME network doesn't have enough), Craftable (missing, but there is a pattern) or No pattern (you have to get it yourself).

## 5.19.30

Update the server and the client.

This release adds the **World editor**: press Right Shift, or use the new radial menu button, to fly a free camera and edit the world from the air. It is for creative players and operators, and one undo takes a whole action back, chest contents included.

### Selecting

- Drag a box on the ground, pull its faces or type its corner and size.
- **Wand** and **Lasso** pick by touching blocks, a loop on screen or painting; picks can be added, taken away or intersected.
- Grow, shrink, or keep only the shell, walls, floor, top or edges. **Count blocks** lists what is inside.

### Editing a selection

- Fill, replace and delete. Swap several blocks or a whole wood or stone family.
- Fill with water or lava, drain it, hollow out, fill enclosed holes, let loose blocks fall, lay snow, or give it another biome.
- **Regenerate** a selection or whole chunks (up to 1,024) with the same seed or a new one.

### Moving and copying

- **Move** with arrows and a ring: turn, mirror, leave a copy or stack up to 32.
- **Copy, cut and paste** (Ctrl+C, Ctrl+X, Ctrl+V) with a see-through preview. Frames, paintings and armour stands come along.
- Save a selection as `.schem`, `.litematic` or `.nbt`, and place a schematic from the library.

### Brushes and paths

- **Flatten, Raise, Lower, Smooth and Paint** (keys 2 to 6), with a preview of what will change.
- Flatten makes slopes between two points; Raise and Lower work on any face (cliffs, overhangs, caves); Smooth can roughen or melt.
- Paint also has **Biome** and **Scatter** modes.
- **Paths** (key 0): smooth roads and tubes through the points you click, with cut and fill, shoulders and sag.
- Ramps and roads can be finished with slabs and stairs.
- **Block mixes**, **masks** and **symmetry** (mirror or rotate every edit about a line).

### Seeing what you do

- **View** button: ruler, markers for barrier, light and structure void blocks, full bright, and a readout of the block under the pointer.

## 5.19.9

Update the server and the client.

- **Drone Station: replace blocks this game doesn't have.** A schematic from a newer Minecraft or with mods you don't have lists those blocks at the top of the Materials tab. Click one to pick the block the drones build instead; it keeps the facing, half and so on. "None" leaves it out again, and the station remembers your picks for the next schematic.
- Drone Station materials list: the scrollbar can now be dragged and clicked, and holding Alt scrolls a page at a time.
- **Shape Generator schematics** list blocks this game doesn't have at the top of Materials, with the same Swap. They are now left out until you swap them; before, they were filled with your held block (pick "Held block" to get that back).
- Both previews show a purple-and-black missing block where a block will be left out, and count the missing blocks.

## 5.19.8

Only the client needs updating.

- Web: schematics up to 268M cells (air included) open; the old limit was 16.7M.
- A schematic wider or taller than your build size limit now previews whole. Only the part inside the limit is built, and the preview says how many blocks that is.

## 5.19.7

Update the server and the client.

- **Copy / Paste.** A new mode on the radial menu. Right-click one corner of a box, then the opposite corner (Ctrl + scroll makes it taller). The copy follows where you right-click, and a second right-click pastes it. Paste as many as you like; left-click lets go.
- **Turn and mirror before pasting.** Hold Alt and scroll to pick Rotate or Flip, then Ctrl + scroll to use it.
- **Move instead of copy.** Switch the Copy / Move tool to move the real blocks, chest and machine contents included.
- **Copy / Paste works in survival.** A copy costs its blocks, from your inventory first and then your ME network, and chests come out empty. Moving costs nothing but only takes blocks you are allowed to break (by default, ones you placed). Undo and redo work on both.
- **The whole mod now looks like Minecraft.** Menus, settings, the radial menu and the in-world HUD use real Minecraft buttons and panels. The HUD is one short row above the hotbar. The look you pick (Vanilla, Cartographer, Workbench or Bare) applies to all of it.
- **Clear icons for the anchored shape tools.** Move, Lift, Position, Rotate, Flip, Copy / Move, Edit and View now have their own pictures (arrows, a target, a turning arrow, a mirror, a pencil on a plan, a magnifier) instead of a piston, ladder, compass and so on. They are in the mod's icon sheet, so a resource pack can restyle them.
- **Every message now shows in the HUD, not the action bar.** Undo and redo results, "Break N blocks? Left-click again to confirm", why blocks were skipped (world border, not placed by you, too hard, protected), the big-preview size and limit, "Preview unlocked", and the copy and paste results used to print over the tool row. They are now one line in the HUD's own text, in the hammer's HUD too.
- **No more giant axis gizmo in the world.** The red/green/blue arrows (and the yellow modifier cross) drawn over a shape being placed, sometimes dozens of blocks long, are gone. The Gizmo tab in the Shape Generator still shows them in its preview.
- **Fixed: missing block icons.** In big modpacks (seen in All the Mods 10) the HUD slots for blocks, such as the hammer's Wall, Fence, Stairs and Bridge tools, were empty.
- **Tidier radial menu.** The side buttons are grouped under History, Tools and Settings.
- **Anchored shapes: left-click no longer throws your work away.** Once you have moved, turned or edited a shape, letting go of it takes a second left-click.
- **Anchored shapes: chests and machines open as usual.** Right-clicking one used to build the shape instead. Sneak to build against it.
- **Anchored shapes: running out of blocks keeps the shape.** It builds what you can pay for, and the rest stays anchored until you restock.
- **Anchored shapes: you can see what you need.** The HUD shows the block count and what you are short of, and says which mouse button does what.
- **The Move tool pushes the top and bottom too**, not only the sides.
- **Edit and Overview open with a right-click.**
- Left-click lets go of a shape even when the server has survival breaking turned off.
- The nudge buttons are named by direction instead of X-, X+ and so on.
- Fixed: a black bar across the bottom of Functional Settings, and the Gizmo button running off screen when editing a schematic at small window sizes.

## 5.19.2

Update the server and the client.

- **Wright's Hammer: builds you can keep editing.** A new tool (two iron, one copper, two sticks) for drawing walls, railings, stairs and bridges as lines. Whatever you draw stays editable: grab a handle to bend, stretch or raise it, cut doors and windows into walls, flip through styles and materials on the finished thing, or take it down. Ctrl+Z undoes.
- **Works in survival.** You pay only the difference an edit makes: from your inventory first, then your ME network through a wireless terminal. Taking something down gives back exactly what was paid, to where it came from. Blocks you broke by hand, and anything built in creative, are never refunded. An edit you can't afford changes nothing.
- **AE2 autocrafting.** When something is missing and your network has a pattern for it, press Enter to craft it.
- **Walls** (brickwork, battlements, piled stones, colonnade, timber frame), **railings** (post and rail, stone, log, lamp posts, balustrade), **stairs** (solid, floating, red runner, railed, grand) that clear their own headroom, and **bridges** (stone arches, trestle, rope).
- Respects claim and protection mods, the block limit, and the survival breaking settings. Only the builder (or an operator) can edit a build.
- **Small HUD that stays out of your other mods' way.** One short row above the hotbar (above any extra rows of hearts or armour), nothing at the top or sides. It shows only what you are doing: switching tools, picking a style or material, what a shape costs, or what you are short of. Hold Alt for help.
- **Four HUD looks:** Vanilla (default), Cartographer, Workbench and Bare. Switch with Alt + right-click, or in Visual Settings. Modpacks can set `hudLook` in `config/shapewright-client.json` (`vanilla`, `parchment`, `workbench` or `bare`).

## 5.18.0

Update the server.

- **Much faster builds without hurting TPS.** A station used to send out 2 drones every 2 ticks (about 20 blocks a second). It now also sends out as many more as fit in a small slice of each server tick, counting the time their blocks take to land, and backs off on its own when the server gets busy. Measured on a 16,384-block build: about 1,870 blocks a second, with the server tick under 9 ms. A time wand on the station no longer drags TPS down: all its extra ticks share the same slice. New server settings in `[drones]`: `tickBudgetMs` (default 5 of a tick's 50 ms; 0 = the old fixed rate), `maxDronesPerTick` (128) and `lagThresholdMs` (40: at this average tick time only `dronesPerLaunch` go).
- **Edges meet the build's floor.** On a schematic with air under its edges (an air border, or a floor a few layers up) the slope dug down to the bottom of the box and left a trench round the build. The slope now meets the land at the build's floor; an edge with a cellar under it uses the floor, not the cellar.

## 5.17.9

Update the server.

- **No more block-breaking particles from drones.** Every block a drone broke sent breaking particles and a sound to everyone nearby, which cost a lot of frames on big clears. Drones now break blocks without them; the drone carrying the block home already shows it. Server setting `breakEffects` (default off) turns them back on.
- **Hide Preview stays hidden.** Walking away from a building station and coming back brought its preview back on; it now stays hidden for the rest of that build.

## 5.17.8

Update the server too.

- **Natural edges round a build.** A new "Edges" button on the Drone Station screen ("Sharp", or "Slope" 4 / 8 / 16 / 32 blocks; default Slope 8) gets rid of the sheer walls a box-shaped schematic leaves. Within that distance of the build, higher ground is cut down into a slope that meets the build, and lower ground is filled up towards the build's floor with dirt from the network (grass on top where grass was). The slope is slightly bumpy so it doesn't look machine-made. It only works with "Blocks in the way: Clear them".
- **The slope only touches natural ground**: earth, stone, sand, snow, ores, plants and trees. Your Drone Station, ME cables, chests, machines and anything you built are left alone, along with the ground they stand on, so nothing ends up floating or undermined. Claims and protected blocks are skipped as usual.
- Server setting `maxEdgeWidth` (default 32, 0 turns edges off).
- **Fluids no longer flood a cleared area.** With "Fluids: Drain", a block next to water or lava is removed without disturbing it, so the fluid no longer pours into the cleared area. Waterlogged blocks, kelp and seagrass no longer leave their water behind: it goes into the network. After clearing, the drones check the area for fluid that got in anyway and clear it, up to three rounds ("CHECKING FOR FLUIDS" on the station). Water pressing on the build from outside stays where it is; it doesn't spill in.

## 5.17.7

Update the server too.

- **Fluids and mobs are now choices on the Drone Station screen.** "Fluids: Drain / Keep" leaves water, lava and oil where they are when you want them in the build. "Mobs: Move out / Leave" lets blocks land on whatever stands there. Both default to the old behaviour.
- **The station screen remembers its choices.** "Blocks in the way", Fluids and Mobs are kept across restarts in `shapewright-drones-client.toml`. Before, "Blocks in the way" went back to its default every time.
- **The ghost preview stays up during a build.** It no longer switches to the cyan outline, and each ghost block disappears as its real block lands (one broken again comes back). "Hide Preview" on the station screen hides it for the rest of that build, for you only.
- **Bigger schematics and their drones show from further away.** The preview is drawn up to 512 blocks away, or your render distance if that's further (`hologramRange`). Drones are drawn up to 256 blocks from you rather than 160 from the station (`droneRange`). The server also sends them to players near the far side of a big build.
- **More frames with many drones.** Drones behind you or beyond `droneRange` are skipped, and the block a drone carries is drawn only within 48 blocks (`cargoRange`). Drawing those blocks cost the most.
- **Faster builds by default.** The defaults are now 2 drones per launch (was 1) and speed 1.0 (was 0.8). An existing server keeps the values in its `shapewright-drones-server.toml`; raise `dronesPerLaunch` and `droneSpeed` there.

## 5.17.6

Update the server too.

- **Drones no longer bury animals and mobs.** When a solid block is about to land where an animal, mob, armor stand, boat or minecart stands, it is moved to the nearest free spot just outside the build area, so it neither suffocates nor ends up walled in. The end-of-build message says how many were moved. Dropped items already pop out of blocks by themselves.
- **Drones wait for players.** A drone whose block would land on a player hovers until they step aside, and tells them so above the hotbar.

## 5.17.5

Update the server too.

- **One protected block no longer stops the whole build.** A block the server won't let the drones break or place (a Lootr chest, a claim, spawn protection) stopped everything with "you don't have permission to break blocks there". The drones now leave that spot alone and carry on, and the end-of-build message says how many were left and where the first one is.
- **Fluids in the build area are drained.** Water, lava, oil and other modded fluids where the schematic has air (or another block) are cleared, flowing fluid included, instead of being left inside the finished build. Each source block goes into the ME network as a bucket of that fluid. They are removed without block updates, so the water around the area doesn't flood straight back in while the drones work. (Fluids in the schematic itself were already placed from the network's fluid storage.)

## 5.17.4

Update the server too.

- **Big schematics can be moved round their station again.** The 64-block range (`maxOffsetHorizontal` / `maxOffsetVertical`) counted from the schematic's corner, so anything wider than 64 blocks hit "Limited to 64 blocks..." even right next to the station, and Position couldn't centre it there. The range now counts from the schematic's nearest edge, so a schematic may sit around or beside its station, and up to 64 blocks away from it. Turning a schematic keeps it within range too.

## 5.17.3

Update the server too.

- **Architect's Wand: "You can't use this Drone Station here." spam.** A wand linked before a restart (or over an hour ago) could no longer move the schematic, and every scroll added that line to chat. Holding the linked wand now asks claim mods again, the way clicking the station does, and carries on; a refusal shows once above the hotbar instead of in chat.
- The wand also works from its full range (`maxWandDistance`, 128 blocks) instead of being silently ignored past the station's 64-block interaction range.

## 5.17.2

Update the server too (new network message).

- **Architect's Wand works like Shapewright's anchored shapes.** Sneak + right-click a Drone Station links the wand. Then, holding it: hold the build menu key (Left Alt) and scroll to pick Move, Lift, Position or Rotate, Ctrl+scroll uses the tool (+Shift for 5 blocks), and the anchor nudge keys move the schematic too. Move pushes the face you look at, Position right-click drops the schematic's bottom middle on the block you look at (Ctrl: in the air), and right-click otherwise opens the station from where you stand. The old two-click anchor is gone.
- **Ghost-block preview**: before a build, the schematic shows as see-through blocks with the same glide and swing as Shapewright's preview, instead of only lines (the 392 x 262 x 392 Mars Outpost runs at about 80 fps). `ghostBlocks` in `config/shapewright-drones-client.toml` switches back to the line outline.
- **Blocks grow into place** as each drone lands, like Shapewright's build animation.

## 5.17.1

- **Drone Station schematic picker**: the Schematics tab now shows the loaded schematic with a picture, its size and block count, and "Choose schematic..." opens the schematic library: search, folders (sub-folders of `schematics/` and the other library folders), picture cards, and a large rendered preview when you hover a card. Old MCEdit `.schematic` files are listed too; files over the server's size limit are greyed out with the reason.
- The schematic library's hover now shows a large rendered preview instead of just the name.

## 5.17.0

Update the server too. NeoForge only, and only with Applied Energistics 2 installed: without AE2 nothing changes and the game runs as before.

- **Drone Station** (merged in from [Applied Automata](https://github.com/Travelboy22/AppliedAutomata) by Travelboy22, MIT). An AE2 machine that builds a whole schematic with drones, taking the blocks from your ME network (and auto-crafting what is missing), with a live hologram preview, three obstacle modes and an OP override. Comes with the Architect's Wand, and a Patchouli guide book when Patchouli is installed.
- **Any schematic file**: Litematica `.litematic`, WorldEdit/Sponge `.schem` (v1, v2, v3), structure block / Create `.nbt` and old MCEdit `.schematic` files (from before 1.13, converted to today's blocks). Blocks the game doesn't know (from a newer Minecraft or a missing mod) are left out and listed when the file loads.
- **Huge schematics**: the limits went from 256 blocks per side and 2 MB files to 1024 per side, 32 MB files and 16 million blocks (all server config). Schematics are kept in `<world>/data/shapewright/schematics/` instead of inside the block, so huge ones don't bloat the world save; empty space costs nothing in memory.
- **Fast hologram**: the preview outline is uploaded to the graphics card once instead of being redrawn every frame, so a schematic with a million lines no longer drops the frame rate (the 392 x 262 x 392 Mars Outpost: about 1,430 fps with the preview against 68 before). It also shows when the station block itself has never been on screen, which used to hide the whole hologram of a tall build.
- Drone Station settings: `<world>/serverconfig/shapewright-drones-server.toml` and `config/shapewright-drones-client.toml`. KubeJS scripts get the `ShapewrightDroneEvents` events and the `ShapewrightDrones` binding.

## 5.16.15

- **The materials list no longer counts your held block.** A schematic's water, fire and other blocks without an item showed up as whatever you were holding (thousands of clipboards, for example). Building leaves them out, and now the list does too.

## 5.16.14

Update the server too: it now works out what to craft and writes the clipboard.

- **Bookmark missing** (Materials screen, with JEI): puts every missing block into JEI's bookmarks, so you can see them next to your inventory or terminal. Click again to drop the ones you have gathered. Your own bookmarks are never removed.
- **To clipboard** (with Create): writes the missing blocks and amounts onto a Create clipboard with tick boxes. It only writes on an empty clipboard or one it made before.
- **One Craft missing click is enough.** Crafting one block often uses up another the build needs (gravel for concrete powder, planks for stairs), so items kept coming back as missing after every click. Craft missing now orders those replacements too, including for blocks you had enough of before.
- Craft missing is no longer limited to 64 kinds of block per click.

## 5.16.12

Update the server too: it reports what is already being crafted.

- **Craft missing stops re-ordering.** A craft that was still making its ingredients did not count as crafting, so the same items were offered, and ordered, again. They now show as **Crafting** from the moment the job starts.
- **The count is right without scrolling.** Only the rows on screen were kept up to date, so **Craft missing (n)** changed as you scrolled. Every row is now refreshed while the Materials screen is open.

## 5.16.11

Update the server too: it sends the craft requests to AE2.

- **AE2 Craft works.** Craft and Craft missing in the Materials screen reported "missing ingredients" for everything, even with all the ingredients in the network, because AE2 was never shown your patterns. They now start the crafting job like the terminal does.

## 5.16.10

Update the server too.

- **Crop a schematic.** Press **Crop** under the preview to show a box around the schematic and drag the dot on a face (in a Top, Front or Side view, an edge) to cut that side away. What is cut shows dimmed; only what stays in the box is built, exported and counted in Materials. Handy for taking one build out of a schematic that holds several. The cut is kept per side in the new **Crop** settings (blocks cut from each side) and saved with the design; **Reset crop** brings the whole schematic back.
- **Huge previews show every block.** A build too big to work out each frame used to show real blocks only near its anchor, with the rest as orange faces. Now all of it is made a little each frame (so nothing freezes) and the part in view is drawn nearest first. When the frame rate falls under about 45 per second, fewer of the far blocks are drawn (plain orange faces stand in), and they come back when it recovers. **Max Block Previews** is now the number always drawn when in view.
- **Clear inside (schematics).** A new **Clear inside** setting under Building removes the ground from the schematic's empty spaces when it is built, so rooms and tunnels buried in terrain come out empty instead of full of rock. It looks only between the lowest and highest block of each column, so nothing above a roof or beside the build is touched. Natural ground, ores, plants and trees go; water, chests and anything built stay. In survival it needs breaking allowed and gives the drops; Undo puts the ground back.
- **AE2 column no longer stops at the block limit.** The Materials screen showed at most your max blocks per build (for example 31 st + 16 = 2000) as what the ME network holds, so it asked AE2 to craft items the network already had in bulk and reported "missing ingredients". It now shows the real amount, and Craft only asks for what is truly short.

## 5.16.6

Client only: servers on 5.16.5 keep working.

- **Export no longer replaces other schematics.** The name box kept the last schematic's name after you picked another, so the next export wrote over it. The box now follows what you pick, and a name already taken by a different build gets `_2`, `_3`...
- A schematic is suggested under its own name, without the `Schematic ` prefix or a cut-off file extension.

## 5.16.5

Update the server too: it decides what gets built.

- A **turned schematic keeps its saved blocks**, with stairs, logs, doors and other facings turned to match, instead of switching to the held block. Missing blocks show red. Angles between quarter turns use the nearest facing.
- Saved blocks also follow a moved **anchor point**, which left them out of place before.

## 5.16.4

The world preview and the anchored controls now work like Create's schematics. Client only: servers on 5.16.2 or 5.16.3 keep working.

- **Solid, complete preview**: full blocks that connect, shade and cull like built ones, with biome colors, and one box around them instead of an outline per block. Missing items are tinted red. Preview size, opacity and count are still in Client Config; saved settings that were still at the old defaults move to the new ones.
- **Animated**: the preview glides when it moves and swings round when it turns.
- **Anchored controls**: hold the radial menu key (Left Alt) and scroll to pick a tool, **Ctrl+scroll** to use it (add Shift for 5 blocks). `Shift` + that key opens the radial menu while anchored. Shift+scroll no longer moves the shape.
- **Move** pushes the side you look at. **Position** (new) puts the shape where you right-click; hold Ctrl and scroll to pick a spot in the air. The separate Left / Right tool is gone; the arrow keys still work.

## 5.16.3

- **Export** now saves to the game's `schematics` folder, so Create's schematic table and Litematica see the file without moving it. Files exported earlier stay in `config/shapewright/schematics` and still load.
- A name that is in several schematic folders now means the file changed last, so a re-export replaces what the Shape Generator shows.
- Create's upload copies (`schematics/uploaded/<player>/`) are no longer listed as extra schematics.

## 5.16.2

New:
- **Builds grow into place**: blocks appear one batch at a time from the ground up, each one growing into its spot (in the spirit of Building Gadgets). **Animate Builds** in Server Config turns it off.
- Breaking more than 30,000 blocks at once asks for a second left-click on the same spot first.
- **Much higher block limits**: *Max Blocks Placed* in Server Config now goes up to 2,000,000 (defaults unchanged: 2,000 survival, 50,000 creative). Preparing a very large build still pauses the server before the first block appears (about 14 s at 2 million blocks on a Ryzen 9 5900X).
- **Preview for huge builds**: above 30,000 blocks the in-world preview is prepared in the background (bounding box, tinted faces, the nearest blocks) and one click builds it. Not for shapes that follow the ground or use modifiers.
- Very large schematics now open: builds over 2 million blocks show a coarse preview with their real size, marked **too big to build** (they cannot be built, exported or listed in Materials). Trying to use one says why.

Changed:
- Schematics are read in the background: the Shape Generator opens at once and shows **Loading…** until the preview is ready. The schematic list is read at game start.
- Large builds preview smoothly: above 80,000 blocks the 3D view draws bigger cubes (materials and export still use every block).
- Undo and redo of more than 5,000 blocks are spread over several ticks too; undoing a build that is still being placed stops it. Undo history keeps at most 4,000,000 blocks (always the latest operation).
- Starting a large build is faster.
- Network protocol bumped to version 5 (client and server must both update).

Fixed:
- Slice views of builds wider than the preview no longer spill out of it.
- A schematic file that cannot be read is no longer read again on every use.
- The red tint on blocks that will not be placed was invisible.
- Stopping a server while a large build was still being placed lost the rest of it, even though survival players had already paid for those blocks. It is now finished before the world saves.

## 5.16.1

Fixed:
- A dropdown with many long entries (the Shape Generator's schematic **File** list with a large library) covered the whole screen. It is now a scrolling list under the button that opens at the current choice; shortened names show in full on hover.
- The Shape Generator is much faster with big schematics and large libraries: opening one no longer freezes for a second or more, the schematic folders are re-read in the background instead of stalling the screen, and the 3D preview no longer drops the frame rate.

## 5.16.0

New:
- **In-game block substitution**: in the **Materials** screen for any schematic using its saved blocks, click **Swap** on a row to replace that block with another (pick **None** to restore, or **Reset swaps** to clear all). Shared blockstate properties (`facing`, `half`, `type`, `axis`, `waterlogged`, etc.) are preserved across preview, Materials list, Export, and server builds.
- **3-way schematic format conversion (`.schem` ↔ `.litematic` ↔ `.nbt`)**: the Shape Generator's **Export ▼** menu now writes Litematica `.litematic` in addition to `.schem` and `.nbt`, and the web editor now exports Sponge `.schem` in addition to `.nbt` and `.litematic`.

Changed:
- Network protocol bumped to version 4 (client and server must both update to 5.16.0).

## 5.15.0

New:
- **AE2 autocraft requests in Materials screen**: when you have a linked AE2 wireless terminal, missing blocks with an autocrafting pattern now show a per-row **Craft** button (or **Crafting** when AE2 is already making enough), plus a **Craft missing (N)** button to queue all craftable missing materials at once into your ME network's crafting CPUs.

Changed:
- Network protocol bumped to version 3 (client and server must both update to 5.15.0).

## 5.14.30

New:
- **Automatic isometric thumbnails**: schematics without a preview image on disk (`.schem`, `.litematic`, `.nbt`) are now rendered automatically on a background thread as shaded 128×128 isometric block previews and saved to `config/shapewright/thumb-cache/` so each schematic only renders once. Large builds are automatically downsampled into a bounded grid so huge files stay fast and light on memory.

## 5.14.29

Fixed:
- Duplicate formats of the same build (e.g. `.litematic` / `.nbt` alongside `.schem`, or `Litematica_*` alongside `WorldEdit_*`) now share the sibling format's preview / pre-rendered `thumbs/<id>.png` in the schematic library.

## 5.14.28

Changed:
- **Faster schematic library thumbnails with caching**: shrunk thumbnails are now cached in RAM across screen opens and on disk in `config/shapewright/thumb-cache` (auto-invalidated when a preview image changes). Cold decode uses subsampled JPEG reading, strided PNG downscaling, and a newest-first multi-threaded queue so visible cards load first when scrolling.
- **Web-parity preview matching**: the in-game library now matches the web editor's preview picker (squashed base-name match, `cover`/`preview`/`thumb`/`main`/`banner` priority, first natural-sorted picture in multi-image folders, and `<library>/thumbs/<id>.png` fallback).

Fixed:
- Clicking **Reload** in the schematic library no longer stops thumbnails from loading until the screen is reopened.

## 5.14.27

New:
- **Schematic library screen**: the Shape Generator's Schematic type has a **Library...** button that opens a picker like the web editor's: cards with a preview picture, search, a folder filter with counts, small / medium / large thumbnails and Reload. Double-click or **Use** picks one. A PNG or JPG next to a schematic (same name, or the only picture in its folder) is its preview.
- The schematic library loads **subfolders** (up to 8 deep). Files in a subfolder are named by their path, e.g. `houses/wood/Cabin`.
- **Litematica `.litematic`** files load like `.schem` and `.nbt` (every region).
- New client setting `schematicFolders` in `config/shapewright-client.json`: extra folders to read schematics from, e.g. `["D:/Minecraft Schematics"]`.

Fixed:
- `.schem` files that fill their box with `minecraft:__reserved__` no longer place those placeholder cells.

Web editor only (no effect in game):
- Dragging big builds keeps up with the mouse: only the dragged parts are rebuilt while you drag.
- With the Classic navigation preset, G / R / T only switch the gizmo tool; the follow-the-mouse G / R / S transform is for the Blender preset.
- Baking a group keeps each member's own blocks.
- Sculpts that are rotated or anchored can be edited in place.
- Groups can be rotated (X / Y / Z) about a movable pivot (Center, Base center, Min or Max corner, plus a block offset). The mod ignores both until it is ported.
- Scale works on every object (sculpt, text and schematic shapes, groups, linked copies) through a Stretch modifier, per axis with the gizmo's axis handles or S then X / Y / Z, with exact Scale / Dimensions boxes and Lock proportions in a new Transform section. Several selected objects now rotate and scale together about one shared pivot. Linked groups and parts keep their own scale as `instanceScale`.

## 5.14.1

Fixed:
- Groups on a Sculpt main shape were dropped when the shape was loaded or built; they are kept now.

## 5.14.0

New:
- **Web editor designs build in game exactly as the web editor shows them.** The Shape Generator now reads and builds everything the web editor saves in a design file or share code:
  - **Modifier stacks** (up to 8 per shape): Mirror, Array, Radial array, Extrude, Hollow, Smooth, Stretch, Taper, Twist, Bend, Shear, Wave, Grow / shrink, Roughen and Decimate, run in order after the shape's own sliders. A step that would get too big is skipped, as in the web editor, and the steps after it still run.
  - **Sculpt** shapes: hand-made block shapes from the web editor's sculpt tools (up to 256 blocks per side).
  - **Groups** of parts (up to 8): the members combine first, then the group gets its own modifiers, mirror, offset and repeat, and joins the build with its own operation. Parts keep their own blocks through the group's modifiers, mirror and repeat, as in the web editor.
  - **Mirror planes** on the main shape, on parts and on groups, including planes through the middle of a block.
  - **Hidden** shapes and groups (left out of the build) and custom **names**.
- The part list shows a part's custom name and its group.

Changed:
- Saved templates, design files, share codes and build packets keep all of the above. Old templates and codes load as before.
- The network format changed: client and server must both run 5.14.0. On NeoForge a mismatched client is refused when it joins.
- A sculpt too detailed to send in one build packet is not sent; a message says so.

## 5.13.0

New:
- **Web bridge**: the Shapewright web app can read your modded blocks from the running game and send schematics to it. A small server listens on `127.0.0.1:47863` (this computer only; the next 5 ports are tried when it is busy). It gives the web app the block list with names, colours and textures, and saves uploaded structure files into `config/shapewright/schematics`, where the Shape Generator finds them.
- Visual Settings: **Web Bridge** on/off, and your **Web Bridge Token** with a **Copy token** button. Uploads need the token; reading blocks does not. Config keys in `config/shapewright-client.json`: `webBridgeEnabled`, `webBridgePort`, `webBridgeToken`, `webBridgeOrigins` (websites allowed to upload; the default `lan` allows any page served from your local network, and you can add other addresses or remove `lan`). Edit it in the same settings screen: **Save** applies it right away, no restart.

## 5.12.0

New:
- **Gizmo moves parts**: in the 3D preview the gizmo sits on the part being edited. Drag a red/green/blue arrow to move it along that axis, or the white middle across the ground. Arrows light up under the mouse.
- **Center in main** buttons (All / X / Y / Z) on every part, and an **Off-center** readout that says whether the offset is centered on the main shape.

Changed:
- The gizmo is smaller and see-through, so the shape under it stays visible.

Fixed:
- Big builds tanked the frame rate: the world outline is now built once per shape, kept on the GPU and redrawn from there each frame, so its cost no longer grows with shape size (works with Sodium and Iris shader packs).
- Menus taller than the screen (Add part) run in columns instead of being cut off at the bottom.

## 5.11.0

New:
- **Shard Ring** shape: a ring of floating crescent blades (End-arena style). Sliders for shard count, size, thickness, curl, tilt, swirl, scatter, height spread and size variation; the Seed modifier picks the layout.
- **Equation Volume mode** (`eq_mode` 5): full 3D formulas in x, y and z. `<` / `>` fill a side, `=` keeps a shell. `size` / `length` / `height` are the half-extents searched.
- Equation functions `noise(x, y, z)` (smooth value noise, -1..1) and `hash(n)` (0..1).
- Four volume presets: Rune Ring Band, Crescent Shard, Crystal Cage, Noisy Rock.

Fixed:
- `atan2` never parsed in formulas (the digit ended the function name).

## 5.10.1

Fixed:
- **Equation Studio**: fixed drag-to-rotate on the 3D preview and dragging on parameter sliders (`canFocus` on mouse click for owo-ui drag routing).
- **Equation Studio**: added scroll-wheel stepping on `Size` and `Scale` controls (Shift/Alt for 5× step).

## 5.10.0

New:
- **Equation Studio** sub-screen (opened from `Equation -> Studio -> Open Studio`): visual 2D & 3D preset gallery with cached top-down and isometric height-shaded thumbnails (`All` / `2D` / `3D`), interactive 3D preview, Desmos-style tweak sliders, clickable math chips, and live syntax validation.
- **14 built-in Equation presets** (also available inline via the `Examples` dropdown) plus a `?` formula quick-guide badge and live parse-error feedback.

Fixed:
- Fixed right-border clipping on text input boxes in the Shape Generator (Formula, Text, and number fields) caused by owo-ui's automatic `EditBox` margins.
- Relabeled Equation size to `Half-width` and hid unused `Height`/`Thickness` controls in Surface/Solid modes.

## 5.9.3

New:
- **Ring** and **Quarter Pipe** basic shapes.
- **Ellipse** (flat or hollow, own radii), **Bezier Tube** (a hollowable tube along a 3-point curve) and **Equation** shapes: type `y = 2sin(x)`, `x^2 + z^2 < 25` and the like, and build the curve, the area below or above it, or the surface.
- **Smooth fit** build setting (`Fit`: off / slabs / slabs + stairs): curved shapes use slabs and stairs of the held block, picked by sampling each block 8x8x8 and choosing the best match. Idea credited to curvegen (MIT) by Neil-001.

Fixed:
- Fitted shapes no longer extend below the anchor.

## 5.7.0

New:
- **Unified Surface Designer (Floor / Wall / Ceiling)**: merged Floor & Wall designers into one screen with a new **Ceiling** tab (`Coffered`, `Ribbed Vault`, `Recessed Dome`, `Chandelier`, `Timber Beams`, `Skylight`) and 1–3 layer 3D relief depth.
- **Expanded Floor & Wall generators**: rectangular `W × D` floors, 3 new floor styles (`Herringbone`, `Parquet`, `Rug / Runner`), optional 2-layer floor relief, tiled wall `Bays` (1–5), `Doorway` toggle, and 3D protruding/recessed wall depth.
- **Smart Palette Generator**: **Random Palette** and **Match Locked** (HSL color-harmony generator using scanned block colors; lock any slots like Base & Primary via right-click or the lock button to harmonize the rest), plus 4 new built-in themes and an in-UI **Save Theme** button.
- **Canvas tools**: Brush, Fill bucket, Eraser, Eyedropper (`Pick`), Grid toggle, Mirror toggle, Undo/Redo (`Ctrl+Z`/`Ctrl+Y`), `1–5` brush hotkeys, and 3D relief shading.
- **Modern flat dark UI overhaul**: unified flat dark panels, cards, buttons, pill switches, visual preset thumbnails, and flat green sliders across Surface Designer, Shape Generator, Block Palette, Modifiers, and Client/Server Settings.

## 5.5.0

New:
- **Wall / Facade Designer** (opened from Box -> `Wall Designer...` in the Shape Generator): generate vertical multi-block architectural wall bays with 6 styles (`Random Facade`, `Medieval Bay`, `Gothic Arch`, `Castle Wall`, `Classical`, `Timber Frame`), open-window and battlement toggles, horizontal mirror paint, and shared JSON-extensible 5-block themes. Saves as a schematic ready for 1-click or Path sizing.
- **Catenary Cable** shape: hanging rope, chain, or suspension bridge cable with configurable half-span, sag, thickness, and asymmetric end height.
- **Docked side-panel nudge & rotate**: quick `X- / X+ / Y- / Y+ / Z- / Z+` (Shift = 5 blocks) and `90° Rotate` buttons right inside the live anchored side panel.

## 5.4.1

New:
- **JSON-extensible Designs**: drop `.json` files into `config/shapewright/designs/` (single design or array) to add or override Designs in the Shape Generator, hot-reloaded whenever the screen opens.
- **JSON-extensible Floor Themes**: customize or add 5-block palettes in `config/shapewright/floor_themes.json`, hot-reloaded whenever the Floor Designer opens.

## 5.4.0

New:
- **Floor Designer** (opened from Floor -> `Floor Designer...` in the Shape Generator): generate multi-block symmetrical floors with 10 styles (**Random Art** procedural composer, Mandala, Floral Mosaic, Sunburst Star, Crescent Emblem, Compass Rose, Ornate Tile, Royal Medallion, Labyrinth, Rose Window, Gradient Fade), 6 outlines (Quatrefoil, Circle, Square, Octagon, Diamond, Scalloped), 5 customizable block slots, 6 curated color themes, and 8-way symmetry touch-up painting. Saves as a multi-block schematic ready to place.
- **Live docked side-panel editor** for anchored shapes: new **Edit Shape** tool in the anchor quick-controls bar (and `Side` / `Full` toggle in Shape Generator) docks settings to the left over the live world so you can fine-tune properties in real time and drag outside the panel to look around.
- 7 new built-in Designs: Gazebo, Cottage Shell, Windmill, Aqueduct Span, Portal Frame, Pagoda Tier, Twisted Spire.

Fixes:
- Editing shape properties while a preview is anchored now updates the anchored preview immediately.
- Switching from a multi-part Design back to a base shape in the Shapes tab now clears the previous design's parts.
- Shape Generator now uses accurate size labels (`Half-width`, `Half-span`, `Radius X`, `Radius`) per shape and hides parameters that have no effect in the current mode.

## 5.3.1

Fixed:
- The shape list in the Shape Generator could not be scrolled to its last rows (they stayed cut off at the bottom).

## 5.3.0

New:
- Two new shapes in the Shape Generator: Frustum (a truncated cone or pyramid with round or 3+ sided base, adjustable top size, wall and caps) and Roof (gable, hip, shed or gambrel roof shell with pitch, overhang, thickness and open or closed gable ends).

## 5.2.0

New:
- The Shape Generator library list has tabs: Shapes, Designs and Saved (your templates). Designs no longer sit at the bottom of a long list. Searching still looks through all three at once.
- The library list scrolls faster with the mouse wheel, and the sidebar is a little wider.

Fixes:
- The "Decimate (%)" modifier label showed "Format error: Decimate (%)".

## 5.1.0

New:
- Optional mc-mcp support: with the mc-mcp mod installed, Export gets "Send to ghost (mc-mcp)", which shows the build as a translucent ghost preview in the world. Nothing changes without mc-mcp.
- Schematic shapes have a "Reload list" button that rescans the schematic folders without restarting.

## 5.0.4

Fixes:
- Crash when opening the Shape Generator or Block Palette preview with Sodium installed ("Not building!"). Flat and textured faces are now drawn in separate passes.

## 5.0.3

Docs:
- README now has screenshots of the radial menu, the modifier settings, a mirrored build preview and the functional (survival) settings.

## 5.0.2

Changes:
- Block Palette screen: the "selected shape" preview now draws real block textures, is zoomed in to fill its panel and no longer shows the axis gizmo.

## 5.0.1

New:
- The Shape Generator's 3D preview now draws the real block textures of your blocks, parts and palette instead of flat colors. Tinted blocks (grass, leaves) keep their tint; with no block chosen it uses the held block.

## 5.0.0

Effortless Building is now **Shapewright** (mod id `shapewright`, by watdafawx), based on Effortless Building by Requios. Because the mod id changed, install it in place of Effortless Building (do not run both). Your saved client config, palettes, shape templates and per-world settings are moved over automatically on first start.

New:
- Shape Generator modifiers: twist, taper, shear, wave, bend, grow/shrink, noise and decimate, with a choice of deform axis and a movable origin (start, center, end plus x/y/z offsets).
- 3D gizmo that shows the anchor and the modifier origin, in the Shape Generator preview and in the world. A "Gizmo" button toggles it. Arms are sized to the shape.
- Up to 128 shape parameters can be synced.

Fixes:
- Shape Generator: clicking a template no longer resets the list scroll position.
