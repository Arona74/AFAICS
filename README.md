# AFAICS

*As far as I can see.*

Distant land for Minecraft: blocks near you, a smooth surface far away, lit by your shader pack. It is meant to replace Voxy, not to run beside it.

**Early test version.** In singleplayer it draws real blocks out to about 900 blocks, then a smooth surface out to 57,000 blocks. Woods go on across the surface as colour and low mounds; its first 1,800 blocks are made twice, roughly at once and exactly over the next two minutes. In FreeTerraForged worlds all of it is made for you; in Conquest ReTerraForged worlds it should be too, but that has not been tried yet. In other worlds you see only the chunks you have visited. The plan is in [docs/design.md](docs/design.md).

## What it needs

- Minecraft 1.21.1 with NeoForge 21.1
- [Worldgen Accelerator](https://github.com/Arona74/wgaccel) after 0.76.0, which makes the land
- Optional: Iris with Sodium, and a shader pack that supports Distant Horizons

It switches itself off when Voxy or Distant Horizons is installed: shader packs accept only one mod that draws distant land.

What it keeps of the land is in the `afaics` folder of the world. You can delete that folder while the game is closed: visited chunks come back when you see them again.

## Building

Java 21, and these files in `libs/` (they are not part of this repository):

- `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar`

```
./build.sh
```

The jar is `versions/1.21.1/neoforge/build/libs/afaics-neoforge-<version>+mc1.21.1.jar`.

## Checking shader packs

Put Iris and Sodium in `versions/1.21.1/neoforge/run/mods`, the packs in `versions/1.21.1/neoforge/run/shaderpacks`, then:

```
./run-test.sh "none;SomePack.zip"
```

This opens a flat world in a hidden window, takes six pictures with each pack (`none`: no pack) in `run/afaics-test`, and closes. `SomePack.zip@5` uses the game's day 5; `OFF=1` before the command leaves our land out, `FPS=260` lifts the 60 fps limit. The test land meets the game's own ground only in a superflat world whose top is at height 64.

## Checking real land

Also put FreeTerraForged and Worldgen Accelerator in `run/mods`, and a FreeTerraForged world named `afaics-ftf` in `run/saves`, then:

```
WORLD=ftf FPS=260 ./run-test.sh "none"
```

It waits for the land, takes nine pictures in `run/afaics-test/land`, then measures how much far land changes from frame to frame and what a frame costs. Without a pack it also changes a block, teleports away and back, reloads the textures and rejoins the world, and says how long each takes to be complete. `NEAR=false` leaves the blocks out. `run-voxy.sh` does the same with Neo-Voxy instead, in a world named `afaics-ftf-voxy`.

## Making land for it

A mod can make far land for its worlds: register a `FarLands.Source` (package `com.afaics.api`). It fills tiles with heights, water and kinds of ground. For the blocks near by, `FarLand.blocks()` returns a `BlockLand`, which fills groups of 8 × 8 chunks.

## Licence

MIT, see [LICENSE](LICENSE). Iris (LGPL 3) is called and hooked while the game runs; none of its code is included.
