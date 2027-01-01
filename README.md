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
- If no point is ready, players wait in line instead of freezing the server

## When is it useful?
The larger your `spawnRadius` and the heavier your world generation, the bigger the difference. With the default radius of 10 blocks, the gain is small.

In Minecraft 1.21.1 without world generation mods, we saw no freeze with a radius of 100 blocks or less.

In our tests with Minecraft 1.20.1, a 1,000-block radius and no other content mods, the server usually froze for 1 to 10 seconds when a player appeared. With this mod, it froze for less than 0.8 second.

In our tests with Minecraft 1.16.5 on a heavily modded pack with a 2,500-block radius, the spawn search went from 3.3-7.8 seconds to 0.1 second or less. This only covers the spawn search, not the full login time. Results depend on your hardware and mods.

## Installation
- This branch: Minecraft **1.21.1** with **NeoForge 21.1** or **Fabric** (Fabric API is not needed). Each one has its own file. Other Minecraft versions are on the [CurseForge page](https://www.curseforge.com/minecraft/mc-mods/instant-spawn-points).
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

## Waiting queue (1.21.1)
When many players join or die together, there may not be enough points for everybody. Instead of freezing the server with several vanilla searches, each player waits until a point is ready: on the loading screen when joining, on the death screen when dead. First come, first served.

- The wait is 15 seconds at most by default, then the vanilla search is used. Change it with `queueWait` in the config file (0 to 60 seconds), or use 0 to turn the queue off.
- Players with a bed and returning players do not wait.
- The queue is not used when `spawnRadius` is below 128.

In our tests with 8 simulated players, a 2,000-block radius and no other mods (one run each, on a desktop PC):

| Everybody joins, then everybody dies | Without | With |
|---|---|---|
| Wait to respawn, NeoForge | 1.9 to 32.8 s | 0.1 to 9.2 s |
| Wait to respawn, Fabric | 5.8 to 26.6 s | less than 0.1 to 13.7 s |
| Longest server freeze, NeoForge | 30.6 s | 1.1 s |
| Longest server freeze, Fabric | 11.9 s | 1.5 s |

**Know the limits:** when many players appear together, the terrain further away can still take 10 to 35 seconds to arrive.
## Good to know
- Each point keeps 17 x 17 chunks loaded without ticking them, so the server uses a bit more memory.
- Before a big opening, raise "points at least" so that fewer players have to wait.
- When players leave, extra points are kept for 5 minutes, then unloaded. Their location is remembered for later.
- It is not used in Adventure mode or in worlds without a sky.

## Building

This branch contains the Minecraft 1.21.1 version. The 1.16.5 version is in the `main` branch, and the others are in `1.20.1` and `1.12.2`.

The project does not use Gradle. On Windows, you need PowerShell 7, a JDK (21 to 25), Minecraft 1.21.1 installed and started once with Fabric, and a NeoForge 21.1 server installed in any folder:

```powershell
./build.ps1 -NeoForgeServer "path\to\server"
```

If your game is not in the default CurseForge folder, add `-Install "path\to\Install"`. The files are created in `build`.

- `common`: the mod itself, used by both files
- `neoforge` and `fabric`: what each mod loader needs

The code uses Mojang's official names. NeoForge uses them too. For Fabric, the script translates them with `tools/Remap.java`.
## Reporting a bug

Open an issue with your mod loader version, your mod list and the `logs/latest.log` file. Remove any private information from the log first.

## License

The source code is public, but this is **not** an open source license. See [LICENSE](LICENSE).

You can read the code, change it for your own use, and share the original mod with credit, including in modpacks. Please ask before publishing a modified version or reusing the code in another project.

Designed and tested by KneaXy, with code written by AI tools (Claude and Codex).
