<img src="logo.png" alt="Instant Spawn Points logo" width="128">

# Instant Spawn Points

**No more waiting for the server to find a place to spawn.**

When a new player joins, or when someone dies without a bed, Minecraft looks for a random safe spot and generates the terrain around it while the player waits. With a large spawn radius or heavy world generation mods, this can take several seconds.

This mod does the work in advance. It keeps **safe spawn points** ready, with the terrain around them already generated. When one is used, the next one is prepared in the background. The number of points **adapts to the players online**.

## Features
- Almost instant spawn search for new players and for respawns without a bed
- Follows the `spawnRadius` game rule and the world border
- Avoids oceans, rivers, water and blocked spots
- Beds keep working as usual
- Returning players stay where they logged out
- Prepared points are kept after a server restart
- If no point is ready, the vanilla search is used

## Installation

This branch is for Minecraft 1.12.2. For 1.16.5, see the [`main` branch](https://github.com/KneaXy/instant-spawn-points/tree/main). For 1.20.1, see the [`1.20.1` branch](https://github.com/KneaXy/instant-spawn-points/tree/1.20.1).

- Minecraft **1.12.2** with Forge **14.23.5.2860**
- Put the file in the `mods` folder of your **dedicated server**. Players do not need it.
- It does nothing in single player.

## How it works
Minecraft 1.12.2 generates terrain on the main server thread, so the mod prepares it little by little.

- By default, it aims for 2 points, plus 1 more for every 2 players online, up to 8. A point can be used before all its terrain is ready.
- In Minecraft 1.12.2, `spawnRadius` is the full width of the area: with 20000, players appear up to 10,000 blocks away. The mod follows this.
- Settings are in `config/instant-spawn-points.cfg`. There is no `/spawnpoints` command.
- It also avoids a Forge bug that can disconnect players joining a busy server ("Can't serialize unregistered packet"). You can turn this off with `fixLogin`.
- When several players join at the same instant, they enter one after another. The next player waits until the previous one is in the game, but never more than half a second. A player joining alone does not wait. If players are still disconnected on a slow server, raise `loginGap`.
- When many players die together and no point is ready, each one waits on the death screen until a point is prepared, then appears with the terrain already there. First come, first served. This lasts 15 seconds at most by default: change it with `respawnWait`, or use 0 to turn it off. Players with a bed do not wait.

In our tests on a desktop PC, with the mods from RLCraft and 10 simulated players, this is the usual wait between asking to respawn and receiving the terrain right around the player:

| Situation | Without | With |
|---|---|---|
| Players die one after another | 2.4 to 3.9 s | about 0.5 s |
| Everybody dies at once | about 16 s | usually 4 to 5 s, up to 18 s for the last players |

**Know the limits:** if everybody dies at the same moment on a heavy modpack, points run out and the last players gain little or nothing. While players are waiting, the server works harder to prepare points: in the same test, it went from about 8 to 9 TPS down to about 6.


## Good to know
- It is not used in Adventure mode or in worlds without a sky.

## Building

The project does not use Gradle. On Windows, you need PowerShell 7, a JDK (21 to 25), and Minecraft 1.12.2 started once with Forge 14.23.5.2860:

```powershell
./build.ps1
```

If your game is not in the default Minecraft folder, add `-Install "path\to\folder"`. The file is created in `build`.

The code uses the names Minecraft has while it runs with Forge, such as `func_147326_c`. `tools/Remap.java` prepares a copy of the game with these names, for compiling only. Never share that copy.

- `Apparition.java`: the spawn points
- `Login.java`: the login fix and the login queue
- `Respawn.java`: the respawn queue
- `core/Transformer.java`: the small changes made to Minecraft and Forge

## Reporting a bug

Open an issue with your Forge version, your mod list and the `logs/latest.log` file. Remove any private information from the log first.

## License

The source code is public, but this is **not** an open source license. See [LICENSE](LICENSE).

You can read the code, change it for your own use, and share the original mod with credit, including in modpacks. Please ask before publishing a modified version or reusing the code in another project.

Designed and tested by KneaXy, with code written by AI tools (Claude and Codex).