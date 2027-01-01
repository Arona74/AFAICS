# Building and testing AFAICS

For people who want to build the mod, check it, or make far land for their own. The plan and all measurements are in [design.md](design.md).

## Building

Java 21 and Java 25, and these files in `libs/` (they are not part of this repository):

- `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar`
- `iris-fabric-1.11.3+mc26.1.2.jar`
- `modmenu-11.0.5.jar`
- `modmenu-18.0.0.jar`
- `sodium-neoforge-0.8.13+mc1.21.1.jar`
- `sodium-fabric-0.9.1+mc26.1.2.jar`

```
./build.sh
```

The jars are then in `build/libs`: `afaics-neoforge-<version>+mc1.21.1.jar`, `afaics-fabric-<version>+mc1.21.1.jar`, and the same two for `mc26.1.2`. Jars of earlier versions stay there. `./build.sh -Pmc=26.1.2` builds one version only.

Code for all versions is in `common`, `neoforge` and `fabric`. What a version does differently is in `versions/<version>/common`, mostly in the class `platform/Mc`, and for the loaders' starting classes in `versions/<version>/neoforge` and `versions/<version>/fabric`.

## Checking shader packs

Put Iris and Sodium in `versions/1.21.1/neoforge/run/mods`, the packs in `versions/1.21.1/neoforge/run/shaderpacks`, then:

```
./run-test.sh "none;SomePack.zip"
```

`MC=26.1.2` before the command runs that version's game instead (Fabric, folder `versions/26.1.2/fabric/run`; with `LOADER=neoforge` NeoForge, folder `versions/26.1.2/neoforge/run`). `LOADER=fabric` runs Fabric's for 1.21.1 (folder `versions/1.21.1/fabric/run`), with the finished jar and Fabric's own names for the game's classes, as players have it; `RUN=<folder>` uses another game folder beside `run`.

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

## Checking a server

Start a server with the mod (and what its world needs), in offline mode, then:

```
SERVER=localhost:25565 WORLD=setup LIMIT=120 ./run-test.sh none 300
```

The game joins, writes how much land is there and takes a picture every 10 seconds for `LIMIT` seconds, then joins again. The pictures and the last lines are called `server` and `server-again`. To compare with singleplayer, `EXPLORE=true LIMIT=120` instead of `SERVER=…` does the same in a world of its own.

Delete the game folder's `afaics/servers` before a first visit, and the server world's `afaics-server` too for a server that has nothing yet.

## Making land for it

A mod can make far land for its worlds: register a `FarLands.Source` (package `com.afaics.api`). It fills tiles with heights, water and kinds of ground. For the blocks near by, `FarLand.blocks()` returns a `BlockLand`, which fills groups of 8 × 8 chunks. The large blocks come from `FarLand.exact(tile, blocks)`, which gives the exact surface and all blocks of the same place in one go. If your land works out large pieces of country at once and keeps only a few, return true from `FarLand.sweep()`: far tiles are then asked one direction after the other.

## Showing its progress

A mod can show how much of the far land is there: `FarProgress.parts()` (same package, 0.2.2 and later, render thread) gives each part's reach and how much of it is there. While a mod asks for it, AFAICS leaves out its own line in the corner. [Worldgen Accelerator](https://github.com/Arona74/wgaccel) shows it in its LOD panel. `FarSettings.open()` opens the settings page over the open screen.
