# AFAICS

*As Far As I Can See.*

Distant land for Minecraft, out to 57,000 blocks, with or without a shader pack. It replaces Voxy and Distant Horizons rather than running beside them.

> [!WARNING]
> **This is a beta.** It is new and has been tested on one computer (Windows, AMD RX 9070 XT). Back up your worlds first. When you report a problem, please attach `logs/latest.log`.

> [!NOTE]
> This mod is made with Claude, an AI, by Arona.

## What you see

| Distance | What is drawn |
|---|---|
| Up to your render distance | The game's own chunks |
| The next 128 blocks | The same land with real grass and flowers |
| To about 800 blocks | Real blocks, trees and buildings |
| To 1,200 blocks or more | Blocks twice as large; further when you zoom in, 1,660 at most |
| To 57,000 blocks | A smooth surface with mountains, forests, rivers and seas |

- **Calm far land.** The smooth surface avoids most of the flickering stripes (moire) that far blocks make.
- **Shader packs** light the far land with their own programs, if they support Distant Horizons.
- **Quick to come back.** The land is kept on disk: after the first visit it is there within seconds.
- **Your changes show.** What you build or dig appears in the far land within about half a second.

## What it needs

| Minecraft | Loader |
|---|---|
| 1.21.1 | NeoForge 21.1 |
| 26.1.2 | Fabric, with Fabric API |

It is a client mod: a server does not need it. Your graphics driver has to support OpenGL 4.3 or the same features as extensions. That rules out macOS.

Optional:

- **[Worldgen Accelerator](https://github.com/Arona74/wgaccel) 0.76.2 or later** makes land that nobody has explored yet, in FreeTerraForged and Conquest ReTerraForged worlds. Without it you only see explored land.
- **Iris and Sodium** for shader packs.
- **Mod Menu** on Fabric, to open the settings.

Remove Voxy and Distant Horizons first. With either of them installed, AFAICS switches itself off and says so in the chat.

## Where it works

| World | What you see |
|---|---|
| FreeTerraForged (tried on 1.21.1), singleplayer, with Worldgen Accelerator | All land to 57,000 blocks. Rough land in about half a minute, all details after 2 to 3 minutes |
| Conquest ReTerraForged (26.1.2), singleplayer, with Worldgen Accelerator | The same, but the furthest land takes about 5 minutes the first time |
| Any other world, singleplayer | Explored chunks out to about 800 blocks, also those from before you installed the mod |
| Servers | The chunks you have seen yourself since you installed the mod, out to about 800 blocks |
| The Nether | No far land |

Times are from the test computer, for a first visit.

## Installing

1. Take the jar for your Minecraft version from the [releases](https://github.com/Arona74/AFAICS/releases) and put it in your `mods` folder.
2. For FreeTerraForged or Conquest ReTerraForged, do the same with [Worldgen Accelerator](https://github.com/Arona74/wgaccel/releases).
3. Remove Voxy and Distant Horizons.
4. Join a world. While a lot of land is missing, a line in the corner says how much is there.

## Settings

You find them in three places:

- Video Settings, under **AFAICS**, with Sodium 0.8 or later
- the **Config** button in the list of mods (NeoForge) or in Mod Menu (Fabric)
- a key of your choice: "Far land settings" in the game's controls

| Setting | What it does | At first |
|---|---|---|
| Far land | On or off, without starting the game again | On |
| Distance | 7,000, 14,000, 28,000 or 57,000 blocks | 57,000 |
| Large blocks | Blocks of 2 between the real blocks and the smooth surface | On |
| Real grass | How far beyond the game's chunks small plants are drawn, 0 to 256 blocks | 128 |
| Haze | How far away land melts into the sky, 8,000 to 160,000 blocks, or none. Without a shader pack only | 80,000 |
| World curve | The far land bends down as on a round planet, 100% (the Earth's) to 10,000% | Off |
| Threads | How many processor threads make the land | Half of them, 8 at most |
| Show progress | The line in the corner | On |

If the game runs slowly while land is being made, use fewer threads. To save graphics memory, choose a shorter distance.

They are kept in `config/afaics.properties`.

## Shader packs

A pack has to support Distant Horizons. Tried so far: Complementary Unbound, BSL, Photon, Solas, Bliss, Helian and Mellow. If a pack has no support, no far land is drawn with it and the chat says so.

## Known problems

- With Photon and Bliss, grassy ground beyond the real grass looks too brown, and the steps of hills show as dark lines.
- Far plants cast no shadows.
- In Conquest without a shader pack, thick haze ends in a bright line at the horizon.
- Past about 1,800 blocks, rock and snow are a quick guess until you come nearer.
- Not tried yet: NVIDIA and Intel graphics, Linux, servers on 26.1.2, and Distant Horizons installed at the same time.

## Files and disk space

Far land is kept in the `afaics` folder of your world, about 100 to 200 MB. For servers it is in `afaics/servers` in the game folder.

You can delete these folders while the game is closed. Generated land is made again; land on servers comes back when you see it again.

## For developers

- [Building and testing](docs/building.md), and how your mod can make far land for its own worlds
- [Design and measurements](docs/design.md)

## Licence

MIT, see [LICENSE](LICENSE). Iris (LGPL 3) is called and hooked while the game runs; none of its code is included. No code of Voxy or Distant Horizons is used.
