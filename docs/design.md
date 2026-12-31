# AFAICS: design and production plan

AFAICS ("as far as I can see") is a separate mod that replaces Voxy: distant terrain that keeps shader packs, draws fast, looks close to the real chunks and behaves like real land far away. First written 29 December 2026 from what we learnt on Voxy, Neo-Voxy, Distant Horizons (DH), Farland and wgaccel's own generator, then checked against the source of Iris, DH and Voxy and against the shader packs on this computer.

**Decided (29 December 2026):** its own mod in its own repository, and a full replacement for Voxy, not a companion.

Steps 1 to 3 have passed, in measurements and in game. Step 4 is built and measured in FreeTerraForged; in game the user finds the results very nice; Conquest is not tried. The rest is not built. **(read)** means found in the code but not run; **(to prove)** marks what the design stands or falls on.

## The short version

1. **Two kinds of land.** Voxels from the game's own chunks to about 1,000 blocks, then a smooth surface with a forest layer. Past that distance a block is smaller than a pixel, so drawing blocks only gives moire.
2. **DH's shader interface, for everything.** Every pack here that supports Voxy also supports DH, so one interface covers them all, and it lets far slopes be lit smoothly.
3. **Store what the land is made of, not its colour.** A far cell keeps shares ("60% grass, 30% stone, 10% snow"). The player's own game turns them into colours.
4. **One owner for each piece of land.** Every tile records where it came from, and a worse source never replaces a better one.
5. **It works without wgaccel,** from the chunks the player has visited. wgaccel is a generator that fills in the rest through a small public interface.

## What goes wrong today, and why

| Seen in game | Cause | Answer |
|---|---|---|
| Moire, thin lines that shimmer | Regular 1-block steps smaller than a pixel | Averages and smooth ground far away |
| Snow or thin plants gone far away | A coarse voxel keeps one block out of eight | Shares kept, not a winner |
| Visible borders between rings | Neighbouring levels with different heights and colours | Heights blended between levels, coarse levels averaged from finer ones |
| Sea higher or lower at a border | The water surface follows voxel size | Water is a separate layer with its true height |
| 16-block horizon looks like big cubes | Voxels are the only shape available | The horizon is a surface |
| Holes after teleport or rejoin | Land is taken in only when a chunk loads | A record of what is missing, asked for again; the surface lies under the voxels, so a gap shows land, not sky |

**Where blocks become smaller than a pixel** depends on the screen, so the mod works out the change-over distance:

| Screen height | 60° view | 70° | 90° |
|---|---|---|---|
| 1080 | 935 blocks | 771 | 540 |
| 1440 | 1,247 | 1,028 | 720 |
| 2160 | 1,871 | 1,542 | 1,080 |

At 4,096 chunks and 1440 lines, a pixel covers about 64 blocks. No single block can be the right choice there; only an average can.

## Shader packs

**What packs support.** This computer's Prism instances hold 171 different pack files, but many are versions of the same pack (at least 22 are Solas). Grouped by hand into 35 packs, looking at the newest version of each:

| Newest version supports | Packs |
|---|---|
| Both DH and Voxy | 14: BSL, Bliss, Bloop, Complementary Reimagined and Unbound, Eclipse, Helian, Mellow, Noble, Photon, Photon-GAMS, Revelation, Solas, Sundial Lite |
| DH only | 13 |
| Voxy only | 0 |
| Neither | 8 |

**Packs treat the two as alternatives.** With both announced, Bliss stops on purpose with an error and Photon switches its DH part off. So the mod announces DH only, and stays off with a clear message when Voxy, Neo-Voxy or DH itself is installed.

**How to stand in for DH.** Iris asks one of its own classes, `DHCompat`, for everything DH-related: distance, matrices, depth textures. That class only answers when DH is installed. The rest is open to other mods: reading the pack's `dh_terrain` and `dh_water` programs, translating them and making their framebuffers are public methods **(read)**. So we answer in that class's place and announce `DISTANT_HORIZONS`. **(to prove: this is step 1)**

- **Smooth slopes work.** The five packs checked (BSL, Complementary, Photon, Solas, Mellow) pass the slope smoothly from vertex to pixel. Iris itself only offers six directions here, so we replace the small function that fills it.
- **Both kinds of land use the same programs:** voxels send one of six directions, the surface sends its real slope.
- **Material numbers:** DH has 15 (leaves, grass, stone, snow, water, light sources...). Each block is mapped to one.
- **Near land is plainer than Voxy's.** On 1.21.1, DH's interface carries one colour per face, not the block's texture. Iris for 26.1 adds textures, and some packs use them. Between 200 and 1,000 blocks a block is about 1 to 5 pixels wide at 1440p, so this may hardly show. **(to prove: judged in step 1)**
- **Depth must run forwards** (1.0 = sky) on 1.21.1 and 26.1: packs test for exactly that. It is precise enough if the near limit is far out:

| Near limit | Error at 16,000 blocks | At 65,536 blocks |
|---|---|---|
| 16 blocks | 1 block | 16 blocks |
| 100 | 0.15 | 2.6 |
| 1,000 | 0.02 | 0.25 |

- **One adapter for each Iris generation.** `DHCompat` is identical on Iris's 1.21.1 and 26.1 branches. On the 26.3 branch this part is rewritten: Iris plugs into DH as its renderer, depth is reversed and Vulkan is possible.

**Without a shader pack** we use our own shader: block colours, the game's light, haze that fades into the sky.

**If the near land looks too plain on 1.21.1,** the fallback is to implement the interface packs offer for Voxy ourselves (they receive a texture colour per pixel). It would only serve the 14 packs above, and only six directions of light.

## How the land is stored

### Near: voxels

- Sections of 32 × 32 × 32 with a palette, at 1 block per voxel, then 2.
- Only what can be seen from outside is meshed. Closed caves are kept out of the mesh.
- Taken from chunks as they load, save or change, and from a generator.
- Partial blocks and snow layers keep their height, so Conquest's ground does not turn into full blocks.

### Far: surface tiles

A tile is a grid of cells. Each cell holds, in about 24 bytes:

- ground height: average, lowest and highest;
- up to three kinds of ground with their shares. A kind is a block and a biome, listed once per tile;
- forest: share, canopy height, kind of leaves;
- share of snow;
- water: height, depth class, ice or not;
- light given off at night.

**Why kinds and not colours:** a server has no textures, so it cannot know colours; a resource pack or season mod then changes the look without redoing any land; and packs ask for a material number, which a colour cannot give.

The player's game turns kinds into a colour for the tops and one for the sides. Colours are averaged as light, not as stored numbers, or mixed areas come out too dark.

**Levels.** Each level is 1,024 × 1,024 cells around the player (25 MB) and covers twice the distance of the one before. From 1,000 to 65,536 blocks takes six levels of 4 to 128 blocks per cell: 150 MB on the graphics card. A cell is about 4 pixels wide where its level begins and 2 where it ends.

**Tall builds, arches and floating islands** do not fit a heightfield. They are missing past the change-over at first; later, a tile can carry a few voxel pieces.

### On disk

- One store per world and dimension, one file per region: voxels near, tiles far.
- Each piece has a version, its source and the generator's settings, so a changed mod or preset only redoes what it affects.
- Far tiles are averaged from the voxels where those exist, and come from the generator elsewhere.

## How it is drawn

**Voxels**
- Meshes are built on worker threads, neighbouring faces merged, about 8 bytes a face.
- Hidden sections are skipped on the graphics card using the previous frame's depth; the rest goes out in one call per layer.

**Surface**
- One fixed grid per level, moved around the player; the graphics card reads the heights from the tiles. No mesh is built, so land appears as soon as its tile is sent.
- 512 × 512 points a level: about 2.5 million triangles for six levels. Half of that (256) would leave 16-pixel straight edges on the skyline.
- Averaging lowers mountain tops. The highest height in the cell pulls ridges back up; how much is judged in game.
- Heights and colours blend over the last part of each level.

**Where they meet**
- Game chunks to voxels: packs already fade DH land in around the game's render distance.
- Voxels to surface: the surface continues inwards under the voxels at each cell's *lowest* height, and the voxels fade out over a few chunks with a dither pattern.

**Forests:** real tree voxels near, then a second surface at canopy height with a noisy edge, then only colour and roughness.

**Water:** its own surface at its true height, solid when very far, drawn with the pack's water program.

**World curve:** the same bend in the drawing and in the culling. At Earth's size the drop is 84 blocks at 2,048 chunks and 337 at 4,096.

**Graphics cards:** OpenGL first, for 1.21.1 and 26.1.2, with no vendor extension. Newer Minecraft versions can run on Vulkan, so all graphics calls stay in one package.

## Where the land comes from

Best source first; a worse one never replaces a better one:

1. real chunks, loaded or saved;
2. land sent by a server;
3. a generator's full-detail and medium rings;
4. a generator's horizon.

**The interface for generators** has two parts:

- **sections of blocks** for the near land. wgaccel already writes its rings to an interface of its own, `LodTarget`, with Voxy as one of several users, so the new mod becomes one more;
- **surface cells** for the far land. This part is new.

**What wgaccel's horizon has to change.** Today it asks for a height every 64 blocks and a biome every 128, without rivers or erosion, and picks blocks. To feed the surface it has to:

- ask at the spacing of each level: about 5.0 million heights for six levels, against 4.2 million today, so the time should stay close to today's 11.6 s on the test server **(estimate)**;
- write kinds and shares. The "looks" it already learns per biome, height and slope supply them, and its forest shares too.

Rivers and erosion are missing from the horizon. That matters little far out and shows closer in, so the first levels take their cells from the rings' own columns.

**Travelling** is cheap for the surface: flying at 33 blocks a second needs about 17,000 new cells a second for each direction moved in, and the horizon makes around 350,000. The near voxels are what costs, as with Voxy today.

## Production plan

Each step ends with something to look at and a rule for stopping. The two riskiest questions, shaders and moire, come first because they are also the cheapest to answer.

**Where:** this repository, MIT, with wgaccel's layout (`common`, `neoforge`, `fabric`, one folder per Minecraft version). The generator interface lives there. wgaccel gets a small class that implements it, added only when the performance work in progress is committed.

**Target first:** Minecraft 1.21.1 NeoForge with FreeTerraForged, then 26.1.2 Fabric with Conquest.

### Step 1: shader test

No real land: a coloured plane 60,000 blocks wide with some smooth hills, and a field of voxel steps from 200 to 1,000 blocks away.

- Packs: Complementary Unbound, BSL, Photon; then Solas and Bliss. Also without a pack.
- **Passes if:** no shader error; the land joins the game's chunks at the right height; fog, clouds and water are correct in front of and behind it; no smearing when turning; day, sunset, night and rain look right; the voxel steps are not too plain next to real chunks.
- **If it fails:** ask the Iris developers for an interface, or try the packs' Voxy interface. If neither works, stop.

**Results (29 December 2026, NeoForge 1.21.1, Iris 1.8.14-beta.1, 1080p, RX 9070 XT).** Judged on pictures taken by `run-test.sh` in a flat world, not yet by a player:

| Pack | Shader errors | Picture |
|---|---|---|
| none | none | Right in all six scenes |
| Complementary Unbound r5.10.1 | none | Right |
| BSL v10.1.8 | none | Right; hides land far above the world's height limit (below) |
| Photon v1.4 | none | Right |
| Solas V3.9 | none | Right |
| Bliss (unstable) | none | Right; its fog after rain is its own, the same without our land |

- The scenes are day from the ground and from above, sunset, night, rain and turning. Clouds, haze, water and the sun sit correctly in front of and behind the land, and no smearing shows in the turning picture. Real movement still has to be seen by eye.
- **Cost:** 0.5 to 1.4 ms a frame with Bliss and Complementary (3.8 million triangles, nothing culled, one run each in a hidden window). This compares with no far land at all, not with Voxy.
- **Iris reads its first pack before NeoForge starts mods.** The mod now decides whether it is on at that moment; before, the pack of the last session had no far land until it was reloaded.
- **BSL hides land more than 96 blocks above the world's height:** it takes it for DH's clouds. Real land never gets there.
- **In the real game** (NeoForge 21.1.265, with wgaccel and a resource pack): the finished jar works without a pack, with Photon v1.4 and with Helian v1.3.14. Seen in still pictures so far.
- **Found there:** single-pixel holes where joined faces of different lengths meet, and at the border between steps and smooth land. Fixed in the test land: tops reach 0.04 block under their neighbours, short walls hang down on both sides of the border, and water is one grid with shared corners, because transparent faces must not overlap (about 105 holes a picture before, 0 or 1 after). The near voxels of step 3 need the same care. Coasts of the smooth surface look ragged and dashed, because the colour changes from corner to corner: step 2 needs a finer way to draw the edge between sand and water.
- **Moire on the steps** (seen by the user at 500 blocks and more): the sides of single blocks get thinner than a pixel well before the tops do. Each vertex now also carries the colour and slope of the ground around it, and takes them as a block shrinks from 3 pixels to 1.2 (260 to 640 blocks at 1080p and a 70° view). It is done where the vertex is read, so it works with every pack. The near voxels of step 3 need this too; trees do not have it yet. The user moved around in the game: "moire is gone".
- **Not checked:** switching off beside Voxy or DH, resizing the window, Fabric and 26.1.2.

### Step 2: the far surface with real land

- Six levels, grid, blending, fed by wgaccel's horizon through the new interface. No disk, no forest layer, water as a flat colour. Nothing yet between the game's chunks and 1,000 blocks.
- **Measure** at the same spots as Voxy with today's horizon and `voxySmooth` on: how much the picture changes from frame to frame while moving, frame time, graphics memory, time until complete. A still picture is not a test for moire: earlier fixes looked better in stills and worse in motion.
- **Passes if:** the frame-to-frame change past 1,000 blocks is at most half of Voxy's, at under 1 ms a frame at 1440p on the RX 9070 XT, and it looks better to you. These are targets, not predictions.
- **If not:** stop. The surface is the reason for this mod.

**Results (29 December 2026).** NeoForge 1.21.1, a FreeTerraForged world with seed 0, 1440p, no shader pack, RX 9070 XT. The camera flies 400 blocks high in four directions, by exact steps of 0.55 block a frame; only land past 1,000 blocks is compared. Voxy is Neo-Voxy 0.5.1-beta.1 with wgaccel's horizon and rings to 2,048 chunks and `voxySmooth` at 100.

| | AFAICS | Voxy | Target |
|---|---|---|---|
| Change from frame to frame (of 255) | 0.35 | 1.78 | half of Voxy's |
| Flicker (there and back again) | 0.49 | 3.54 | |
| Pixels flashing | 0.28 % | 3.85 % | |
| Whole frame on the graphics card | 0.38 ms (0.10 without far land) | 2.10 ms | land under 1 ms |
| Complete after joining | 18 s, out to 57,344 blocks | horizon 14 s out to 32,768 blocks; its rings about 100 s | |

- **The missing trees are not why it is calm:** Voxy without trees, plants and structures flickers slightly more (3.96).
- **Graphics memory:** the surface's textures take 96 MB, and two depth textures 28 MB at 1440p. The whole game took 4.2 GB, against 5.7 GB with Voxy and 1.05 GB without far land. Most of the difference appears when wgaccel's eight generator threads start, and is not given back when they are done: something to improve there.
- **Shader packs:** Complementary Unbound, Photon and Solas draw it correctly in pictures. Their numbers say little: their own clouds stand between that camera and the land.
- **What it shows:** heights before erosion, biomes, and blocks with their shares worked out by wgaccel for about 1,300 kinds of place. Colours come from the player's textures. Forests are only a colour.
- **Drawn from the game's own chunks outwards,** not from 1,000 blocks: it costs nothing more and leaves no gap. Under 1,000 blocks it looks blurred; that part belongs to step 3.

**Decided while building it:**

- A cell keeps up to four *kinds of place* with weights, and each kind lists its blocks and their shares, instead of three kinds of ground of its own. A kind learnt better later, or a new resource pack, only repaints.
- Points, not squares: every second point of a level is one of the next. With distance a point moves onto the line between two points of the next level, so no edge shows and nothing jumps when the squares move.
- A level draws 960 of its 1,024 points and hands over at 448 from the camera, so six levels reach 57,344 blocks, not 65,536.
- One point per cell (4.1 million triangles in view), not every second one: it is cheap enough.
- Heights are softened by their neighbours except on peaks: a cliff crossing the grid is a row of teeth otherwise.
- Without a pack, far water must test the game's own depth, or it is drawn over near hills.

**In game:** the user looked at it on 29 December 2026: "looks promising", and step 3 could start.

**Still open:** no far land on servers or in worlds other than FreeTerraForged's and Conquest's; no rivers or erosion, so the land does not meet the real chunks exactly; Conquest not tried; travelling fast over long distances not measured; rock colours of single mountains (granite, limestone) are averaged away.

### Step 3: near voxels

- Taking in real chunks, block changes, meshes, culling, store on disk. Then wgaccel's rings.
- **Passes if:** the whole picture costs no more per frame than Voxy at the same distance, a changed block shows within a second, and nothing is missing after a teleport or rejoin.
- This is the largest step, and the one where Voxy is strongest. Before starting it, we look at step 2's numbers and decide again.

**Results (29 December 2026).** Same world, camera and graphics card as in step 2, 12 chunks of render distance. Blocks reach 880 blocks; all chunks out to 944 are known.

| | AFAICS | Voxy | Target |
|---|---|---|---|
| Whole frame on the graphics card, no pack | 1.02 ms | 2.10 ms | no more than Voxy |
| A changed block shows after | 0.40 to 0.44 s | not measured | under 1 s |
| Missing after a teleport of 5,000 blocks, the way back, a texture reload, a rejoin | nothing | not measured | nothing |
| Past 1,000 blocks: change from frame to frame / flicker / pixels flashing | 0.42 / 0.61 / 0.38 % | 1.78 / 3.54 / 3.85 % | |
| 430 to 1,000 blocks: the same | 5.07 / 9.17 / 9.85 % | 6.79 / 13.2 / 14.3 % | |

- **In game:** the user looked at it on 29 December 2026: "looks right in game".
- **Time until all is there:** first visit 48 s (the surface after 27 s), rejoining 22 s from disk with nothing made again. A teleport to new land takes 34 s, to known land under 4 s.
- **With packs, whole frame:** BSL 3.8 ms, Photon 3.9, Complementary 4.2, Solas 5.0. Voxy was not measured with packs.
- **Size:** 7.4 million faces kept, 2.3 million drawn, 66 MB on the graphics card (130 MB after a texture reload). A chunk takes about 2.5 KB in memory and on disk.
- **Found with packs:** they thin out the game's own chunks near the edge of the view and expect far land behind them. Our blocks were left out up to that edge, so the land had see-through hills and strips of haze. With a pack they now start at 62% of the render distance, at no measurable cost.

**Decided while building it:**

- No dither where blocks meet the surface. Between 640 and 880 blocks the blocks sink into the surface's height and take its colour, in the vertex shader, so it works with every pack.
- Near by, the surface takes its heights and colours from the real chunks, so both agree where they meet.
- Only blocks that light from the sky reaches, or that touch open water, are kept. Dark caves are one filled block. Small plants are not drawn; since 29 December 2026 they colour the ground they stand on (step 5, Conquest).
- One size of block, not two: at 880 blocks one block is still about a pixel.
- Hidden sections are not skipped on the graphics card: sides facing away and sections out of view are, and that was enough.
- Everything is OpenGL 3.2 without extensions.
- Real chunks always win over generated ones. Generated ones carry the version and settings of their generator and are made again when those change.

**Still open:** servers show nothing yet; far forests are a brighter green than the trees in front of them; borders between biome colours on blocks are hard; the surface just past 900 blocks looks soft and blotchy. Not tried: Conquest, Lifeforged, Patrix, flying fast, the game's own renderer without Sodium, the End.

### Step 4: joining it all up

- Voxels to surface without a visible line, forest layer, water and coasts, peaks, snow shares.
- Colours against pictures of the real chunks from the same place.
- **Passes if:** the change-over is hard to find in FreeTerraForged and in Conquest. It will take the most rounds in game.

**Results so far (29 December 2026).** Same world, camera and graphics card as in step 3; no pack unless named.

| | Step 4 | Step 3 | Voxy |
|---|---|---|---|
| Past 1,000 blocks: change from frame to frame / flicker / pixels flashing | 0.76 / 0.92 / 0.62 % | 0.42 / 0.61 / 0.38 % | 1.78 / 3.54 / 3.85 % |
| Whole frame on the graphics card | 1.06 ms | 1.02 ms | 2.10 ms |
| With BSL / Complementary | 3.84 / 4.30 ms | 3.78 / 4.21 ms | |
| A changed block shows after | 0.40 to 0.48 s | 0.40 to 0.44 s | |
| Missing after a teleport, the way back, a texture reload, a rejoin | nothing | nothing | |

More flicker than in step 3: trees and rock now show on the surface. (The packs were measured before the last change to the trees.)

**How it works now:**

- **Two passes.** The quick one guesses kinds of place and has everything out to 57,344 blocks in about 25 s. The exact one then replaces the finest level (760 to about 1,800 blocks) with wgaccel's real columns, nearest first: 936 tiles in about 110 s with 8 threads. They are kept on disk, so a rejoin takes about 17 s. Rougher levels are averaged from exact finer ones.
- **The quick pass gets biomes right** since it runs FreeTerraForged's own erosion filter on its points: without it "plains" stood where there were jagged peaks, meadows and snowy slopes.
- **Trees raise and colour the surface.** Seen at a slant they hide the ground between them and show their shaded sides, so they count for more, and darker, than from straight above. A lone tree raises its point only so far, or it is drawn as a cone.
- Bamboo, huge mushrooms and snow on treetops are trees, not ground.

**Measured against the real blocks** (`COMPARE=kinds` or `exact ./run-test.sh none`; 148 tiles around the origin):

- Exact tiles: colours within about 5 of 255 in the commonest biomes, heights mostly within 3 blocks (in jungle up to 7 too low), tree cover within 0.06. Crowns stand up to 2 blocks too high.
- Quick tiles: biomes and tree cover match in the commonest biomes; snowy peaks are about 20 of 255 too dark, because snow and rock are mixed to grey.
- The same view drawn as blocks and as surface: meadow, rock and snow within 1 to 4 %; dark woods up to 16 % too light in blue; cherry woods were 9 to 15 % too dark, and slightly less since.

**In game (29 December 2026):** the user looked at it with Helian: "very nice results". Their pictures without zoom show no line at the change-over. Zoomed in they do: trees become pointed green tents, their flat triangles show, and rock on cliffs is smeared from top to bottom.

**A third kind of land since (29 December 2026): blocks twice as large**, from 800 to at most 1,660 blocks (`Halves`, `Halver`). Crowns, trunks, rock layers and buildings keep their shape there.

- They come from the run that makes the exact surface: all its columns are kept now, not one in 16. A tile takes about 790 ms of thread time (695 before).
- They turn into the surface where one is between 2.5 and 1.7 pixels wide, so without zoom at about 820 to 1,230 blocks (1440p, 70°), and further out the more the player zooms in. Staying on screen longer (2 to 1.3 pixels) made twice the flicker of step 4's first version.
- They have no water: the surface has it at its true height. Thin snow lies on the large block under it, and a trunk one block wide stays one block wide.
- Small and large blocks change over by squares of 32 blocks. A large block is never lower than the small ones it stands for, and has sides at the squares' edges, so there are no gaps.
- Helian works out slopes from the triangles on the screen and ignores the smooth ones we send. On blocks that is right; on the surface beyond them flat triangles stay.

| No pack, 1440p | With large blocks | Without |
|---|---|---|
| Past 1,000 blocks: change from frame to frame / flicker / pixels flashing | 1.01 / 1.38 / 1.12 % | 0.76 / 0.92 / 0.62 % |
| Whole frame on the graphics card | 1.02 ms | 1.06 ms |
| First visit: all land exact | about 190 s | about 160 s (estimate) |
| Memory for the blocks: graphics card / computer | 130 MB / 48 MB | 66 MB / 32 MB |

**In game (29 December 2026):** the large blocks look right to the user. Step 4 passed.

**Still open:** coasts were not worked on; past about 1,800 blocks rock and snow are still the quick guess.

### Step 5: first release

- 26.1.2 Fabric: works in game (29 December 2026), see below.
- Done and tested on 29 December 2026, not yet seen in game by the user (see "Everything around it"): Nether and End, resizing, changing dimension, reloading packs; settings page, progress, messages; saved chunks of worlds explored before; missing mods; servers with only what the player has seen.

**Fabric 26.1.2 (29 December 2026).** Almost all code is shared (`common/src`); what the versions do differently is in one class for each (`platform/Mc`, `McIris`) and a few mixins. What was new on 26.1.2:

- The game remembers the program and state of its last draw and does not set them again, so everything we change is put back after our pass.
- Terrain is drawn from another place, and the projection with the walking sway has to be taken where the game sends it to the graphics card.

**Conquest ReTerraForged** (seed 0, the EA-5 pack's mods and 64x textures without Voxy, 1440p, 8 threads):

| | Time after joining |
|---|---|
| All blocks near by (13,312 chunks) | about 90 s |
| Surface out to about 20,000 blocks | about 80 s |
| Surface out to 57,344 blocks | over 180 s, not yet timed to the end |
| A changed block shows | 0.4 to 0.5 s |
| Whole frame without a pack / with Helian | 1.4 ms / 8.7 ms |

- The first point on each of Conquest's continents (some 11,000 blocks wide) takes 1 to 4 s, and the mod keeps only a few continents. Roughest first everywhere made it work 68 continents out 393 times. Such a land now says so (`FarLand.sweep`): the country near by comes first, then rings 16,384 blocks wide, one direction after the other, and one thread asks a little ahead.
- One thread stays out of the far country there, so that changed blocks do not wait, and some make the near land exact meanwhile.
- Water takes its colour from the game's own water model: Conquest's textures give it another one than the biome's.
- Grass standing on Conquest's layers hides the sides of the steps: such sides take most of the top's colour.
- Small plants (grass, heather, shrubs) are not drawn past the ring described below, but colour the ground they hide, averaged over squares of 4 x 4 blocks and their neighbours, in the blocks, the large blocks and the surface. Ground that is mostly bare, like a beach beside a meadow, keeps its own colour.
- With shader packs, grass also shades itself, more so seen against the sun: with the sun behind the camera the blades hide their own shadows. The ground under it is made darker by 40% to 100% of `-Dafaics.shade` (1), after the angle between view and sun, times how much of it the plants hide. One rule for all packs, fitted to Helian, Bliss and Photon. A fixed value (0.7) was tried first and was twice too dark at the user's border with the sun behind the camera.
- The sides of steps under grass are lit like flat ground.
- Ground that ends up looking the same shares one entry in the table of looks: 14,848 instead of 39,007 of at most 65,536 in the test place.

Brightness of our meadow divided by that of the game's own chunks (1 is a perfect match; `GRASS=300,0 ./run-test.sh`, three heights of the sun, two directions):

| Pack | Plants' colour only, sun behind / against | With the shade, sun behind / against |
|---|---|---|
| Helian | 1.4 / 5.8 | 1.1 / 1.5 |
| Bliss | 1.5 / 3.4 | 1.1 / 1.8 (just before the last step) |
| Photon | 2.1 / 2.3 | 1.4 / 1.4 |
| Solas | not measured | 1.6 / 1.2 (just before the last step) |
| Mellow | not measured | 0.8 / 0.8 (just before the last step) |

Without a pack: 1.1 (before the plants 1.7 to 2.4). Photon and Solas are up to 2 times too bright at angles in between. Tried and dropped: announcing such ground to the packs as leaves, so that they let the sun shine through it (Photon and Solas up to 3 times too bright, no better colour).

**Real grass past the border** (`render/Meadow`, since 29 December 2026). In the first 128 blocks past the game's chunks (`-Dafaics.meadow`, 0: none) the plants themselves are drawn, with the game's models, textures and program, or the pack's in its place, so each pack lights them like those in front. They thin out with distance until only the coloured ground is left.

- One patch a chunk, its plants sorted by chance, so that any first part of them is a thinner meadow. At most 4 pairs of faces a plant; faces that look away from the camera are left out until it has gone 20 degrees around them.
- Plants take their colour for their own place: Conquest varies it from block to block.
- What far hills hide stays hidden: the far land's depth is put into the game's while the plants are drawn, then taken out where nothing was drawn (`render/Hidden`). Packs tell far land by the game's depth being empty.
- Packs cut their blocks off at the uniform `far`; it is raised while the plants are drawn.
- Cost at 2560 x 1440 in Conquest, 16 chunks, `BORDER=300,0 ./run-test.sh`: 135 MB (160 set aside) and 136,000 faces in view; 0.1 to 0.2 ms a frame without a pack, 0.3 with Helian and Solas, 0.9 with Mellow, 1.0 with Photon, nothing measurable with Bliss. In a FreeTerraForged world: 27 MB, under 0.1 ms.
- **Still open:** these plants cast no shadows. Past the ring, Bliss and Photon still show the steps of hills as dark lines.

**Far land on disk** (`near/FarTiles`, 29 December 2026). Every tile of the six levels is kept as it was made, and read before anything else at the next visit, without waiting for the land's own programs.

| All far land out to 57,344 blocks | First visit | Later visits |
|---|---|---|
| Conquest | 294 s | 2.4 to 4.4 s |
| FreeTerraForged | 23 s | 2.2 s |

- About 5 to 7 KB a tile: 38 MB for a place in Conquest, 58 MB in FreeTerraForged for two places far apart.
- Kinds of ground go on learning after tiles with them are made, so they have one table of their own, written every 5 seconds if anything changed, and at the end. Their numbers are by chance and never used twice: after a crash a tile may be lost, never painted as something else.
- Another version of the land's mod (or other settings of it): the old land shows at once and is made again piece by piece, after all that is missing.
- Land that is on disk never makes the generator work out its piece of country.
- A world waits until the threads of the last visit have closed its files. Before, going back in within two or three seconds had two sets of threads writing in the same ones.
- Tests: `CHECKED=true` reads back every tile that is written and compares it; `LANDVERSION=2` acts as another version; `KEEP=false` makes all anew.

**Everything around it** (29 December 2026; `WORLD=setup ./run-test.sh`, `test/SetupTest`). One test does what a player may do around the far land, with whatever mods are there: other window sizes, Nether, End and back, a pack (Complementary) loaded and taken out, textures loaded again, settings changed, far land off and on, leaving and joining again.

| Mods | 1.21.1 NeoForge | 26.1.2 Fabric |
|---|---|---|
| None but this one (and Fabric API) | passed | passed |
| Iris, Sodium, wgaccel, no FreeTerraForged | passed | passed |
| Conquest ReTerraForged, all its mods, Helian | - | passed; two later runs ended in a crash of Conquest of the Birds (its maggot particle) |
| FreeTerraForged, wgaccel, no Iris or Sodium | passed | no FreeTerraForged there; Conquest without them: passed (30 December 2026, only the textures loaded again and again) |
| FreeTerraForged, Iris, Sodium, no wgaccel | passed | Conquest without wgaccel: passed (30 December 2026) |
| On a server (NeoForge 21.1.265, the jar there too; 26.1.2: the game's own server) | passed: seen chunks are back after joining again | passed (30 December 2026) |
| Beside Neo-Voxy (1.21.1) or Voxy 0.2.18 (26.1.2) | off, says so in the chat | off, passed (30 December 2026) |
| Beside Distant Horizons 3.3.3 (1.21.1) or 3.4.0 (26.1.2) | off, passed (30 December 2026) | off, passed with Iris 1.11.4; with Iris 1.11.3 this Distant Horizons itself crashes (it calls a method that Iris lacks) |

The crash of Conquest of the Birds and the shader error of Helian in the Nether ("No uniform exists with name: u_RegionOffset") also happen with our land switched off (30 December 2026).

- **Settings** (`Settings`, `render/SettingsPage`): `config/afaics.properties`; page in the loader's list of mods (Mod Menu on Fabric) or behind a key without a default. Changes count when the page is closed; most of them open the world's far land anew, which takes about a second once it is all on disk. Shader packs are loaded again when the distance or the switch changes: they read our distance only then.
- **Sodium's video settings** (`render/SodiumPage`, 30 December 2026): the same settings through Sodium's own interface for other mods (0.8 or later, the same on both versions). Sodium finds the class itself; without Sodium nobody touches it. All pages set `Settings` and then call `FarWorld.changed`, which compares with what was kept.
- **World curve**: after a vertex has its place, it goes down by the square of its distance (`Shaders.INPUT`, `FarView.drop`), so shader packs bend too. The game's chunks and the ring of real plants stay flat. What is out of view is judged by the bent land. The light's direction is not changed.
- **Haze** without a pack: wgaccel's formula for Voxy: blue light is lost first, and the air thins with height. It begins where the game's chunks end. 80,000 blocks at first, about as thick as the plain haze before it.
- **Distance** is the number of levels, 3 to 6 (7,168 to 57,344 blocks). The shader takes the last level from the texture's layers. Without a pack, land that ends nearer than the haze hides it fades into the haze over its last third.
- **Progress**: a line in the corner once more than 200 tiles have been missing for 3 seconds, until none is.
- **Messages** in the chat: Voxy or DH installed, a pack without far land, drawing failed.
- **Worlds nothing makes far land for** (`near/SavedChunks`): finished chunks are read from the world's own files, 1.18 or later, out to the 880 blocks of the near land. About 8 ms of thread time a chunk once, then from our own files. Nothing is written to the world's files, nor are missing region files made (the game would, when asked for such a chunk).
- With few chunks known beyond the game's own, its fog stays and without a pack no far land is drawn: behind the fog it only showed how white that is.
- **Servers**: `afaics/servers/<address>-<hash of the seed>/<dimension>` in the game folder. The hash tells the worlds behind one address apart. A dimension's name may not lead out of the folder.
- The Nether has no far land.
- **Textures loaded again while land is made** (30 December 2026, after the first beta): the game frees its textures' pixels while our threads may be reading them. A square of 8 x 8 chunks then stayed empty until the world was opened again. Threads now wait from before that until the new textures are there (`Colours.shut`, `FarWorld.texturesGo`). `RELOADS=true` loads them six times while land is made: failed at once before, passes on both versions now.
- **Chunks without light:** the game's light comes after a chunk's blocks. A chunk left before that, by teleporting, was kept with all its air dark, which counts as solid: bare dark ground without plants, for good (up to 21 of 28,859 chunks in the test worlds, on both versions). Now a chunk is taken only once its light is there (`render/Taking`), and those kept wrongly are left out when read and made again (`Chunk.dark`).
- **Closing while land is made** (30 December 2026): our threads were interrupted at work. A thread interrupted while it reads a file closes that file for everybody, and Conquest of Arborea's trees are read from its jar: they were then missing until the game was started again. Seen on a server, possible in the game as well. Now only threads that rest or wait are interrupted (`surface/Crew`); when the game or a server stops, it waits for the others (`FarWorld.over`, `FarServer.close`), 1 to 5 seconds in the tests.

### Step 6: servers

- Built on 30 December 2026, not yet seen in game by the user.
- **The player's game asks, the server answers.** `net/RemoteLand` stands where the world's own land stands in singleplayer: it passes each question on and waits. So order, meshes, storage on disk and drawing are the same code, and the nearest land comes first without the server knowing about priority. 16 questions are open at most.
- **The server** (`net/FarServer`, `net/ServerLand`) answers the players in turn with a few threads, sends with a limit for each player and for all, and waits while its ticks take over 45 ms. It refuses land too far from the player. wgaccel needs no change: its land source also works on a server.
- **Its own channel** (`afaics:land`), not wgaccel's: servers without wgaccel send their saved chunks.
- **Kinds are sent as names and block numbers**, never as colours.
- **Blocks nobody can see** are sent as the block beside them (`net/SentBlocks`): smaller, and ores stay secret.
- **Kept on the server's disk:** the surface, and generated blocks in whole squares of 8 x 8 chunks as they are sent (`near/KeptBlocks`). Each square has a stamp of when the world last saved its chunks: once somebody builds there and the world is saved, it is made again. Blocks go by the game's own numbers, so they are also made again when a mod with blocks comes or goes. `keepBlocks=false` turns this off. Saved chunks of other worlds: only 5 minutes in memory (64 MB).
- **What is on disk goes out at once** (`FarServer.read`): a thread of its own looks for it, so it does not wait behind land that is still being made.

First visit with an empty disk, server and game on the same computer, 4 server threads:

| World | Near land there | All land there | Sent | After joining again |
|---|---|---|---|---|
| FreeTerraForged, 1.21.1 NeoForge | not noted | 66 s (singleplayer: 51 s) | 61 MB | 2.3 to 4.6 s |
| Conquest ReTerraForged, 26.1.2 Fabric | 137 s | 87% after 480 s, not run to the end | 133 MB | near land 3.3 s |
| The game's own, saved chunks, 26.1.2 Fabric | about 3 s | (only near land) | 2.9 MB | passed |

In the FreeTerraForged world the number of block faces was within 0.1% of singleplayer.

Teleporting 40,000 blocks away and back three times and visiting the End while land was coming (FreeTerraForged, 1.21.1): all of it was there 45 s after returning, nothing missing and no errors, also after joining again.

A later player with an empty disk, after another has been there and the server was started again (each pair measured the same day; the first visits differ a little from the table above):

| World | Near land, first player | Near land, later player | All land, first player | All land, later player |
|---|---|---|---|---|
| FreeTerraForged, 1.21.1 | 66 s | 25 s | 71 s | 27 s |
| Conquest, 26.1.2 | 160 s | 41 s | 81% after 480 s | 81% after 100 s |

In the FreeTerraForged run 16 x 16 blocks of gold were placed 680 blocks away and saved between the two visits: the later player got them.

**Conquest quicker for the first player** (30 December 2026, AFAICS 0.2.1 and wgaccel 0.76.6; same computer, 4 server threads, empty disks):

| Server | Near land | At 200 s | At 250 s | At 300 s | All land |
|---|---|---|---|---|---|
| Before (0.2.0 and 0.76.5), 7 GB | 174 s | 43% | 65% | not noted | 78% after 480 s |
| Now, 7 GB, two runs | 142 and 156 s | 60 to 76% | 79 to 87% | 88 to 92% | about 7 minutes (one run) |
| Now, 4 GB | 159 s | 57% | 76% | 82% | not run to the end |

- Most of the server's time after near land went into making the near surface exact, a tile many times slower than a far one. Now one question at a time does that while far land is missing (`Surface.refine(most)`), in singleplayer a quarter of the threads.
- Several threads worked out the same towns of Conquest, 2 to 9 s each. Now one does, and the others look at the chunks around (wgaccel, `LodStructures`).
- Conquest keeps 16 continents, tiny islands among them, and rebuilt most of them. wgaccel keeps up to 96, one for each 64 MB the game has beyond 3 GB (`Continents`; `-Dwgaccel.conquestContinents=16` for Conquest's own number). One takes about 25 MB; 40 of them were too many for a server with 4 GB.
- The rough land is the same: about 40 of 5,400 tiles differ in a few heights, as many between two runs of the new version as between the released and the new one.
- Singleplayer: no clear gain (all land after about 5 minutes, as before). FreeTerraForged: as fast as before.
- What is left is Conquest's own work: 148 continents, about 2 s each for the rivers alone.

**Still open:** no land from a game opened to LAN. Changes other players make show only once seen. Not tried: a real network, several players at once.

### Quality presets

Built and measured on 30 December 2026, not yet seen in game by the user. The numbers are in the README's table.

- **One value for each world** (`Quality`): points a side of a level (512, 1,024, 2,048), blocks up to, large blocks up to. All other distances follow from these three. A world keeps the one it was opened with; changing it opens the far land anew.
- **The shaders get them as uniforms**, so shader packs need not be loaded again. High is drawn as before: same flicker, 1.05 ms a frame against 1.03 to 1.22 ms.
- **Low has one level more** (`Quality.levels`), so it still goes 49,000 blocks far. Ultra has one less.
- **Large blocks need the finest level under them.** That limits them to 636 blocks with the coarse surface and 1,660 with the normal one (`Quality.possible`).
- **In Medium large blocks begin at 560 blocks**, where their steps were hard to look at and flickered more than in High. Their faces now soften there as they do at 800 in High.
- **Tiles on disk are the same for all**, so nothing is made twice.
- **Servers** say in their WELCOME how fine they go (`quality` in their settings); the player's game takes less if it has to. Servers of 0.2.0 say nothing and get High at most, and Low there keeps the normal surface. All tried with 26.1.2.
- Conquest on a server with Low, first visit: near land 75 s, all land under 4 minutes (High: about 7).
- **Not measured:** Ultra in Conquest.

### Performance review

30 December 2026, FreeTerraForged 1.21.1, 2560 x 1440, first visits from an empty disk, 8 threads.

| | High before | High now | Ultra before | Ultra now |
|---|---|---|---|---|
| Near blocks there | 49 s | 42 s | 79 s | 68 s |
| All details there | 188 s | 124 s | over 600 s (estimate) | 423 s |
| Frame, no pack | 1.03 to 1.20 ms | 1.05 to 1.08 ms | 2.50 ms | 1.82 ms |
| Frame, Complementary | 4.51 ms | 4.48 ms | 7.78 ms | 6.17 ms |
| Frame, Helian | 4.77 ms | 4.79 ms | 6.51 ms | 5.59 ms |

- **Slow tiles go around the player in bands four tiles wide** (`Together`), no longer strictly by distance. FreeTerraForged makes land in regions of 4 x 4 chunks and keeps 128 of them; a tile needs up to 16. With eight threads all around the player each region was made 4 to 5 times. Now a tile makes about 5 regions instead of 12 (4 is the least), and takes 30 % less time. `TOGETHER=0 ./run-test.sh` is the old order.
- **One thread instead of two stays free** for changed blocks while exact tiles are made. A changed block shows as soon as before (about half a second).
- **A surface level is drawn only up to where it has become the next one** (`Surface.near`), not to the edge of its square. The picture is the same to the pixel in High; it saves 0.1 to 0.2 ms in Ultra and nothing that can be measured in the others.
- **The surface's points are at least 1.6 pixels apart** (`Shaders.SMALLEST`), so in Ultra the fine levels end sooner on small screens and go further out when zoomed in. High and below never have less than their full reach.
- **Ultra's large blocks end at 2,200 blocks, no longer 3,000.** At 1440p they were under a pixel wide out there: they flickered (2.1 before, 1.6 now) and no one could see them. Custom still allows 3,000.
- **Looked at and left:** the game's own thread is idle more than half of the time with our land; what an exact tile still costs is FreeTerraForged's terrain, its biomes and the trees.

### Fabric 1.21.1

30 December 2026. The shared code needed no change; new are Fabric's two starting classes for this version and the build. Iris and Sodium are compiled against with NeoForge's jars, whose classes have the same names. Tested with the finished jar, not in a development game:

- FreeTerraForged 1.0.0084 (built from its source), Sodium 0.8.13, Iris 1.8.14-beta.1, Mod Menu 11.0.5: same pictures as NeoForge, also with Complementary. Near blocks 46 s, all details 125 s, 1.06 ms a frame (NeoForge 42 s, 124 s, 1.05 ms).
- Everything around it (window sizes, Nether, End, packs, textures, both settings pages, qualities, joining again): passed, also with no other mod.
- On a Fabric server with FreeTerraForged: all land after 71 s, 3 s when joining again.
- Mixed loaders: a NeoForge player gets far land from a Fabric server when both have only this mod. With FreeTerraForged and wgaccel NeoForge refuses the connection, in both directions; that is not ours to change.
- Not tried: in a launcher by a player, FreeTerraForged's newest version, Voxy or Distant Horizons beside it.

### NeoForge 26.1.2

30 December 2026. New are NeoForge's two starting classes for this version (1.21.1's moved to `versions/1.21.1/neoforge`) and the build; the shared code and the mixins needed no change. Tested in a development game, on servers with the finished jar:

- Everything around it (window sizes, Nether, End, textures, both settings pages, qualities, joining again): passed, with no other mod and with Sodium 0.9.2, Iris 1.11.4 and wgaccel 0.76.6. With Complementary too, but for the End.
- **The End with Complementary crashes** ("Missing sampler Sampler1", in Iris's shadows of entities), with Iris 1.11.4 and Sodium 0.9.2 as with 1.11.3 and 0.9.1, and also with our land switched off. Not on Fabric. Not ours to change.
- Iris 1.11.3 with Sodium 0.9.2 crashes when a world opens; the two are not made for each other.
- Servers, saved land: NeoForge's with the mod 2.7 s, 1.2 s when joining again; the game's own server without it: seen chunks are back after joining again; a NeoForge player on a Fabric server, both with only this mod: 2.8 s.
- Not tried: land made by wgaccel (no FreeTerraForged or Conquest ReTerraForged for this version and loader was at hand), in a launcher by a player, Voxy or Distant Horizons beside it.

### Our land inside the game's (30 December 2026)

Found by a player in one of the game's own worlds: leaves and plants flickered near by, new chunks flashed, clouds showed through hills.

- **A piece of land made anew forgot that the game already had its chunks**, for up to eight frames: ours was then drawn inside the real ones. Chunks not known as the game's are now looked at in every frame (`NearGpu.map`). While blocks changed all around for six seconds this happened 343 times before, never now; the report counts it ("chunks taken back").
- **After a teleport** marks of an earlier visit were still there, so land was missing for a moment. They are cleared.
- **Plants at the edge**: without a pack, ours are left out wherever the game draws the chunk, not only where its middle is near enough.
- **Fading in** (26.1): the game shows new chunks slowly, 0.75 s, while ours are gone at once, and the sky came through. Where there is far land they come at once (`LevelRendererMixin`, `SodiumFadeMixin`); the player's setting stays as it is.
- **Clouds and rain** come after the far land and did not know its depth. Without a pack it is now put into the game's after the translucent land (`FarRender.after`), at 0.07 ms a frame. Packs do this themselves.
- **Another render distance hid the far land** in worlds where only explored land is shown: it needed 1.3 times as many known chunks as the game shows. Now 150 chunks past the game's own are enough, and it stays until fewer than 50 are left (`Near.wide`).
- **Chunks saved while playing** (by a higher render distance, or Chunky) were only read when the world was opened again. Tiles with unknown chunks are now looked at every five seconds and read again when the game has written their region file (`BlockLand.stamp`).
- **Holes after Chunky:** of 4,225 chunks 977 stayed unknown. The game keeps the finished chunks around the player (51 x 51 at render distance 8) in memory and mostly writes them when the world is closed. `SavedChunks` now takes finished chunks from the game's memory first (`ChunkMapAccessor`), then from disk. Checked with Chunky on 1.21.1 and 26.1.2, NeoForge and Fabric, on 26.1.2 NeoForge with C2ME, ScalableLux and wgaccel: all 4,225 known; same blocks as read from disk, a few light values at chunk sides differ.
- Not ours: closing a world while Chunky still runs can freeze the game at "Saving worlds" (1.21.1 Fabric, 2 of 5 times). The server waits in `ChunkMap.processUnloads` for a chunk that needs the same thread to finish.
- **Land nobody has explored in the game's own worlds** (wgaccel 0.76.6, `NoiseLand`): the ground of single columns is searched in the world's own density at the corners of its cells; looks, trees and near blocks are made as in the other worlds. 26.1.2 NeoForge with C2ME: all land 53 s after opening. 1.21.1 NeoForge: 65% after 45 s; chunks there fill on the processor by default, so the graphics card's program is made for the far land alone (50% without it). On a 26.1.2 NeoForge server with 4 threads: 17% to 50% in 40 s, no errors, not run to the end. Not tried: Amplified and Large Biomes, worlds of datapacks. Nether and End as before.
- **A dark strip in water along the game's last chunks:** one looked through two layers of water. The surface's water went on half a block under the game's and under our blocks'; it is now left out where either has its own (`SurfaceGpu.draw`, `NearGpu.water`). And our idea of which chunks the game draws was up to a chunk short: it is now the game's own rule, or Sodium's (`FarView.drawn`, `section`). Step `water` of the setup test shows the same place without and with it. With packs, which thin out the game's last chunks, both waters are still drawn there.
- **Then chunks flickered when the game took over:** it draws a chunk a few frames after having it ready and near enough, and ours was gone at once; the older, too short distance had hidden that. Ours now goes in the frame in which the game's sections are in its list of drawn ones, or Sodium's (`Drawn`, `NearGpu.ask`), and comes back when they leave it. Flying 12 s at render distance 4 (step `fly`, 26.1.2 with Sodium): 123 chunks would have been missing for up to about 0.2 s. A chunk only partly in the list waits 60 ms (3 of the 123).
- **And when flying backwards:** ours was taken away by whole chunks, once the game had all of a chunk's sections ready. Sodium never builds sections that cannot be seen, so in such chunks ours stayed inside the real ones, near by too, and changed when that section came or went. Sodium also draws some chunks past its distance. Now it goes by sections (16 blocks high), from the list of what is drawn in that very frame and nothing else (`NearGpu.map`, 56 bits a chunk for the shader: `afaicsHidden`); the distance rule is left for packs and for a Sodium whose list cannot be read. Logged in every frame of a flight back and forth (26.1.2, Sodium, 15 s, 375,000 sections in view): never drawn twice, never missing. 0.1 ms of processor time a frame at render distance 4, 0.2 at 24.
- Not solved: plants of mods that move them by what is below (AronaLayers) stand at their usual height in the far land.

### Step 7: later

- Far shadows, village lights at night, voxel pieces for tall builds, the 26.3 generation of Iris, Vulkan.

### How the work splits

After step 1, three parts only meet at the interfaces and can go on side by side: **drawing** (needs the game), **store and meshes** (testable without the game) and **land** (wgaccel, testable on a server). What sets the pace is the number of looks in game, not the writing.

## Risks

- **Iris:** standing in for DH uses Iris's internals. An Iris update can break it, so it stays in one package per Iris generation, with a clean "off" when something is missing. Asking the Iris developers for an official way is worth doing once step 1 works.
- **Matching Voxy near the player:** its culling and streaming are very good and years old. We must equal it there to replace it; the gain is further out.
- **Other mods made for Voxy** (server companions, generators, add-ons) will not work with ours. wgaccel's own features cover generation and later servers.
- **Two kinds of land** mean two code paths and a border between them. The change-over and matching colours decide whether it shows.
- **Packs' own noise:** some packs add a fine grain to DH land, which can shimmer far away. We cannot change it.
- **Conquest:** partial blocks and layers need true heights near and true averages far.

## Licences

| Project | Licence | What we may do |
|---|---|---|
| Voxy, Neo-Voxy | All rights reserved | Nothing copied. Voxel code is written from scratch, not from their source. |
| Iris | LGPL 3 | Call and hook. Copied code would keep that licence, so write our own. |
| Distant Horizons | LGPL 3 | Same as Iris. |
| Zenith Farview | All rights reserved | Nothing copied. Tried 29 December 2026: seems broken with FreeTerraForged. |
| Farland | MIT | Reuse with credit. |
| wgaccel | MIT | Ours. |
