# AFAICS

*As far as I can see.*

Distant land for Minecraft: blocks near you, a smooth surface far away, lit by your shader pack. It is meant to replace Voxy, not to run beside it.

**Early test version.** In singleplayer it draws real blocks out to about 800 blocks, blocks twice as large out to at most 1,660, then a smooth surface out to 57,000 blocks. The large blocks turn into the surface once they are small on your screen, so they reach further when you zoom in. Rough land is there within half a minute; the large blocks and the exact surface under them follow over the next two minutes. In FreeTerraForged worlds all of it is made for you; in Conquest ReTerraForged worlds too, where the furthest land takes some minutes the first time. All of it is kept with the world (some 100 to 200 MB) and is there within seconds the next time. In other worlds you see the chunks that have been explored, out to about 800 blocks, also those from before you installed this mod. On servers you see the chunks you have visited yourself since then. The Nether has no far land. The plan is in [docs/design.md](docs/design.md).

## What it needs

- Minecraft 1.21.1 with NeoForge 21.1, or Minecraft 26.1.2 with Fabric and Fabric API
- For land nobody has explored: FreeTerraForged or Conquest ReTerraForged, and [Worldgen Accelerator](https://github.com/Arona74/wgaccel) 0.76.2 or later, which makes it (0.76.1 works too, without the large blocks)
- Optional: Iris with Sodium, and a shader pack that supports Distant Horizons

It switches itself off when Voxy or Distant Horizons is installed, and says so in the chat: shader packs accept only one mod that draws distant land.

## Settings

With Sodium 0.8 or later: a page of its own in the game's video settings. Without it, on NeoForge: the **Config** button in the list of mods; on Fabric: the same in Mod Menu. These two are always there. Or give the key "Far land settings" a key in the game's controls (it has none at first). The first line of the page says how things stand.

- **Far land**: on or off, without starting the game again.
- **Distance**: 7,000, 14,000, 28,000 or 57,000 blocks.
- **Large blocks**: on or off.
- **Real grass**: how far beyond the game's chunks small plants are drawn, 0 to 256 blocks.
- **Haze**: without a shader pack, how far away land melts into the sky, 8,000 to 160,000 blocks, or none. Shader packs draw their own.
- **World curve**: the far land bends down as on a round planet, 100% (the Earth's) to 10,000%, also with shader packs. Off at first.
- **Threads**: how many make the land. Automatic is half of the processor's, 8 at most.
- **Show progress**: a line in the corner of the screen while a lot of the land is missing.

They are kept in `config/afaics.properties`.

What it keeps of the land is in the `afaics` folder of the world, and for servers in `afaics/servers` in the game folder. You can delete that folder while the game is closed: visited chunks come back when you see them again.

## Building

Java 21 and Java 25, and these files in `libs/` (they are not part of this repository):

- `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar`
- `iris-fabric-1.11.3+mc26.1.2.jar`
- `modmenu-18.0.0.jar`
- `sodium-neoforge-0.8.13+mc1.21.1.jar`
- `sodium-fabric-0.9.1+mc26.1.2.jar`

```
./build.sh
```

The jars are `versions/1.21.1/neoforge/build/libs/afaics-neoforge-<version>+mc1.21.1.jar` and `versions/26.1.2/fabric/build/libs/afaics-fabric-<version>+mc26.1.2.jar`. `./build.sh -Pmc=26.1.2` builds one version only.

Code for both versions is in `common` and `fabric`; what a version does differently is in `versions/<version>/common`, mostly in the class `platform/Mc`.

## Checking shader packs

Put Iris and Sodium in `versions/1.21.1/neoforge/run/mods`, the packs in `versions/1.21.1/neoforge/run/shaderpacks`, then:

```
./run-test.sh "none;SomePack.zip"
```

`MC=26.1.2` before the command runs the Fabric game instead (folder `versions/26.1.2/fabric/run`); `RUN=<folder>` uses another game folder beside `run`.

This opens a flat world in a hidden window, takes six pictures with each pack (`none`: no pack) in `run/afaics-test`, and closes. `SomePack.zip@5` uses the game's day 5; `OFF=1` before the command leaves our land out, `FPS=260` lifts the 60 fps limit. The test land meets the game's own ground only in a superflat world whose top is at height 64.

## Checking real land

Also put FreeTerraForged and Worldgen Accelerator in `run/mods`, and a FreeTerraForged world named `afaics-ftf` in `run/saves`, then:

```
WORLD=ftf FPS=260 ./run-test.sh "none"
```

It waits for the land, takes nine pictures in `run/afaics-test/land`, then measures how much far land changes from frame to frame and what a frame costs. Without a pack it also changes a block, teleports away and back, reloads the textures and rejoins the world, and says how long each takes to be complete. `NEAR=false` leaves the blocks out, `HALVES=false` the large ones; `ZOOM=1` only takes pictures as through a spyglass. `run-voxy.sh` does the same with Neo-Voxy instead, in a world named `afaics-ftf-voxy`.

## Checking everything around it

```
WORLD=setup RUN=run-bare ./run-test.sh none
```

This changes the window's size, goes to the Nether, the End and back, loads a shader pack (with Iris) and the textures, opens the settings, changes them and joins again, with whatever mods are in `run-bare/mods`. The pictures are in `afaics-test/setup`. `EXPLORE=true OFF=1` first makes some explored land without this mod; `REMOTE=true` acts as if the world were on a server.

## Making land for it

A mod can make far land for its worlds: register a `FarLands.Source` (package `com.afaics.api`). It fills tiles with heights, water and kinds of ground. For the blocks near by, `FarLand.blocks()` returns a `BlockLand`, which fills groups of 8 × 8 chunks. The large blocks come from `FarLand.exact(tile, blocks)`, which gives the exact surface and all blocks of the same place in one go. If your land works out large pieces of country at once and keeps only a few, return true from `FarLand.sweep()`: far tiles are then asked one direction after the other.

## Licence

MIT, see [LICENSE](LICENSE). Iris (LGPL 3) is called and hooked while the game runs; none of its code is included.
