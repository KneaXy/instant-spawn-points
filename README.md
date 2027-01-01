<img src="logo.png" alt="Instant Spawn Points logo" width="128">

# Instant Spawn Points

**No more waiting for the server to find a place to spawn.**

When a new player joins, or when someone dies without a bed, Minecraft looks for a random safe spot and generates the terrain around it while the player waits. With a large spawn radius or heavy world generation mods, this can take several seconds.

This mod does the work in advance. It keeps **safe spawn points** ready, with the terrain around them already generated. When one is used, the next one is prepared in the background. The number of points **adapts to the players online and to your processor**.

## Features
- Almost instant spawn search for new players and for respawns without a bed
- Follows the `spawnRadius` game rule and the world border
- Avoids oceans, rivers, water and blocked spots
- Beds and respawn anchors keep working as usual
- Returning players stay where they logged out
- Prepared points are kept after a server restart
- If no point is ready, the vanilla search is used

## When is it useful?
The larger your `spawnRadius` and the heavier your world generation, the bigger the difference. With the default radius of 10 blocks, the gain is small.

In our tests on a heavily modded pack with a 2,500-block radius, the spawn search went from 3.3-7.8 seconds to 0.1 second or less. This only covers the spawn search, not the full login time. Results depend on your hardware and mods.

## Installation

This branch is for Minecraft 1.16.5. Other versions: [`1.12.2`](https://github.com/KneaXy/instant-spawn-points/tree/1.12.2), [`1.20.1`](https://github.com/KneaXy/instant-spawn-points/tree/1.20.1) and [`1.21.1`](https://github.com/KneaXy/instant-spawn-points/tree/1.21.1).

- Minecraft **1.16.5** with Forge **36.2.42**
- Put the file in the `mods` folder of your **dedicated server**. Players do not need it.
- It does nothing in single player.

## Settings
Server operators can type `/spawnpoints` in game. It shows a chart with the number of points kept for each number of players and threads, and buttons to change the rule. Changes are used right away.

<img src="chart.png" alt="Chart shown by the /spawnpoints command" width="600">

By default, the mod keeps 1 point, plus 1 more for every 10 players online **and** 3 processor threads, up to 5:

| Players online | Threads | Points |
|---|---|---|
| 3 | 1 | 1 |
| 7 | 2 | 1 |
| 10 | 3 | 2 |
| 20 | 6 | 3 |

You can also edit `config/instant-spawn-points.toml`. No restart is needed.

The Java arguments from version 1.1.0 still work and replace the matching setting: `-Dkneaxyapparition.points=2`, `-Dkneaxyapparition.rayon=8` and `-Dkneaxyapparition.actif=false`. Points go from 0 to 20 and the radius from 0 to 16.

## Good to know
- Each point keeps 17 x 17 chunks loaded without ticking them, so the server uses a bit more memory.
- If many players die within a few seconds, points can run out and the vanilla search takes over. Before a big opening, raise "points at least".
- When players leave, extra points are kept for 5 minutes, then unloaded. Their location is remembered for later.
- It is not used in Adventure mode or in worlds without a sky.

## Building

The project does not use Gradle. On Windows, with PowerShell 7, a JDK (9 to 25) and Forge 1.16.5-36.2.42 already installed and started once:

```powershell
./build.ps1
```

If your game is not in the default CurseForge folder, add `-Libraries "path\to\libraries"`. The file is created in `build`.

The code uses SRG names such as `func_75069_d`, because it is compiled directly against the installed game.

## Reporting a bug

Open an issue with your Forge version, your mod list and the `logs/latest.log` file. Remove any private information from the log first.

## License

The source code is public, but this is **not** an open source license. See [LICENSE](LICENSE).

You can read the code, change it for your own use, and share the original mod with credit, including in modpacks. Please ask before publishing a modified version or reusing the code in another project.

Designed and tested by KneaXy, with code written by AI tools (Claude and Codex).
