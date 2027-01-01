# AFAICS

*As Far As I Can See.*

Distant land for Minecraft, out to 3,584 chunks (57,000 blocks), with or without a shader pack. It replaces Voxy and Distant Horizons rather than running beside them.

> [!WARNING]
> **This is a beta.** It is new and has been tested on one computer (Windows, AMD RX 9070 XT). Back up your worlds first. When you report a problem, please attach `logs/latest.log`.

> [!NOTE]
> This mod is made with Claude, an AI, by Arona.

## What you see

| Distance | What is drawn |
|---|---|
| Up to your render distance | The game's own chunks |
| The next 8 chunks | The same land with real grass and flowers |
| To about 50 chunks | Real blocks, trees and buildings |
| To 75 chunks or more | Blocks twice as large; further when you zoom in, 104 at most |
| To 3,584 chunks, the horizon | A smooth surface with mountains, forests, rivers and seas |

These are the distances with the quality set to High, see [Quality](#quality).

- **Calm far land.** The smooth surface avoids most of the flickering stripes (moire) that far blocks make.
- **Shader packs** light the far land with their own programs, if they support Distant Horizons.
- **Quick to come back.** The land is kept on disk: after the first visit it is there within seconds.
- **Your changes show.** What you build or dig appears in the far land within about half a second.

## What it needs

| Minecraft | Loader |
|---|---|
| 1.21.1 | NeoForge 21.1, or Fabric with Fabric API |
| 26.1.2 | NeoForge 26.1, or Fabric with Fabric API |

You need it in your own game. A server does not need it, but can have it too: see [On a server](#on-a-server). Your graphics driver has to support OpenGL 4.3 or the same features as extensions. That rules out macOS.

Optional:

- **[Worldgen Accelerator](https://github.com/Arona74/wgaccel) 0.76.2 or later** makes land that nobody has explored yet, in FreeTerraForged and Conquest ReTerraForged worlds, and from 0.76.6 on in the game's own worlds too. Without it you only see explored land.
- **Iris and Sodium** for shader packs. Take two versions made for each other: on NeoForge 26.1.2, Iris 1.11.4 goes with Sodium 0.9.2.
- **Mod Menu** on Fabric, to open the settings.

Remove Voxy and Distant Horizons first. With either of them installed, AFAICS switches itself off and says so in the chat.

## Where it works

| World | What you see |
|---|---|
| FreeTerraForged (tried on 1.21.1), singleplayer, with Worldgen Accelerator | All land to 3,584 chunks. Rough land in about half a minute, all details after 2 to 3 minutes |
| Conquest ReTerraForged (26.1.2), singleplayer, with Worldgen Accelerator | The same, but the furthest land takes about 5 minutes the first time |
| The game's own overworlds (from Worldgen Accelerator 0.76.6 on), singleplayer | All land to 3,584 chunks, after about a minute on 26.1.2; longer on 1.21.1 |
| Any other world, or without Worldgen Accelerator, singleplayer | Explored chunks out to about 50 chunks away, also those from before you installed the mod |
| Servers that have AFAICS too | The same land as in singleplayer, see [On a server](#on-a-server) |
| Other servers | The chunks you have seen yourself since you installed the mod, out to about 50 chunks away |
| The Nether | No far land |

Times are from the test computer, for a first visit.

## Installing

1. Take the jar for your Minecraft version from the [releases](https://github.com/Arona74/AFAICS/releases) and put it in your `mods` folder.
2. To see land nobody has explored, do the same with [Worldgen Accelerator](https://github.com/Arona74/wgaccel/releases).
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
| Horizon | How far the far land goes: 448, 896, 1,792 or 3,584 chunks | 3,584 |
| Quality | How finely the land is shaped: Low, Medium, High, Ultra, or Custom with the next three settings | High |
| Blocks | How far there are real blocks, 20 to 100 chunks | 55 |
| Large blocks | How far there are blocks of 2 after those, 75 to 188 chunks, or none | 104 |
| Smooth surface | Coarse, normal or fine | Normal |
| Real grass | How far beyond the game's chunks small plants are drawn, 0 to 16 chunks | 8 |
| Haze | How far away land melts into the sky, 32 to 10,000 chunks, or none. Under about 100 it is fog. Without a shader pack only | 5,000 |
| World curve | The far land bends down as on a round planet, 100% (the Earth's) to 10,000% | Off |
| Threads | How many processor threads make the land | Half of them, 8 at most |
| Show progress | The line in the corner. With Worldgen Accelerator 0.77.4 or later, its panel shows instead | On |

If the game runs slowly while land is being made, use fewer threads. To save graphics memory, choose a lower quality or a shorter distance.

They are kept in `config/afaics.properties`, where lengths are in blocks (16 a chunk).

### Quality

| | Low | Medium | High | Ultra |
|---|---|---|---|---|
| Real blocks up to (chunks) | 28 | 40 | 55 | 75 |
| Large blocks up to (chunks) | none | 75 | 104 | 138 |
| Smooth surface | Coarse | Normal | Normal | Fine |
| All land there, first visit | 16 s | 30 s | 31 s | 58 s |
| Near blocks there | 26 s | 35 s | 42 s | 68 s |
| All details there | 45 s | 2 minutes | 2 minutes | 7 minutes |
| Graphics memory for the land | 46 MB | 162 MB | 226 MB | 578 MB |
| Time a frame, no shader pack | 0.3 ms | 0.8 ms | 1.1 ms | 1.8 ms |
| Time a frame, Complementary | 2.1 ms | 3.8 ms | 4.5 ms | 6.2 ms |

Measured in a FreeTerraForged world on the test computer at 2560 x 1440. Conquest worlds take longer.

- **Low** has all land much sooner and suits weaker graphics cards. Far trees are only bumps, and the land ends at about 3,000 chunks.
- **Ultra** shows trees and cliffs much further away, most of all through a spyglass.
- What is already on disk is used again when you change the quality.

## On a server

Put the same AFAICS jar in the server's `mods` folder, and Worldgen Accelerator to have land nobody has explored. Players who have AFAICS then get the far land from the server. Players without it can still join. FreeTerraForged needs the same loader (NeoForge or Fabric) on the server and for the players.

- **With Worldgen Accelerator** (FreeTerraForged, Conquest ReTerraForged and the game's own overworlds): all land to 3,584 chunks, also what nobody has explored. In Conquest worlds this is slow for the first player in a place: near land takes 2 to 3 minutes, all land about 7 minutes (with Worldgen Accelerator 0.76.6 and 7 GB of memory for the server; longer with less). The server keeps what it made, so for the next player near land takes about 40 seconds.
- **Other worlds, or without it:** the chunks saved on the server, out to about 50 chunks away.

Each player's game keeps what it was sent, so the land is back within seconds after joining again. What other players build shows in your far land once you have been near it.

Worlds you open to your friends from your own game (LAN) do not send far land.

The server's owner can change these in `config/afaics-server.properties`, then start the server again:

| Setting | What it does | At first |
|---|---|---|
| `on` | Sends far land or not | `true` |
| `threads` | How many processor threads make it. 0: a quarter of them, 4 at most | 0 |
| `playerKBps` | The most kilobytes a second to one player | 2048 |
| `totalKBps` | The most kilobytes a second to all players together | 8192 |
| `keepBlocks` | Keeps the blocks made for one player on disk for the next. `false` saves disk space | `true` |
| `quality` | The finest quality a player may have: `medium`, `high` or `ultra`. Ultra is several times the work for the server | `high` |

A first visit sends about 60 MB to each player, in Conquest worlds more than 130 MB. While the server is behind with its own work, it makes no far land.

## Shader packs

A pack has to support Distant Horizons. Tried so far: Complementary Unbound, BSL, Photon, Solas, Bliss, Helian and Mellow. If a pack has no support, no far land is drawn with it and the chat says so.

## Known problems

- With Photon and Bliss, grassy ground beyond the real grass looks too brown, and the steps of hills show as dark lines.
- Far plants cast no shadows.
- In Conquest without a shader pack, thick haze ends in a bright line at the horizon.
- Past about 110 chunks, rock and snow are a quick guess until you come nearer.
- Not tried yet: NVIDIA and Intel graphics, and Linux.

## Files and disk space

Far land is kept in the `afaics` folder of your world, about 100 to 200 MB. For servers it is in `afaics/servers` in the game folder. A server with AFAICS keeps the land it made in the `afaics-server` folder of its world: about 50 MB for one place in FreeTerraForged worlds, 110 MB in Conquest worlds, and more as players travel.

You can delete these folders while the game is closed. Generated land is made again; land on servers comes back when you see it again.

## For developers

- [Building and testing](docs/building.md), and how your mod can make far land for its own worlds
- [Design and measurements](docs/design.md)

## Licence

MIT, see [LICENSE](LICENSE). Iris (LGPL 3) is called and hooked while the game runs; none of its code is included. No code of Voxy or Distant Horizons is used.
