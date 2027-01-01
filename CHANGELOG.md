# Changelog

## 1.4.0

- First version for Minecraft 1.21.1, on NeoForge and Fabric.
- New waiting queue: when no spawn point is ready, players wait on the loading or death screen, first come, first served, instead of freezing the server.
- New setting: `queueWait` (15 seconds by default, 0 turns the queue off).
- With `spawnRadius` below 128, the queue is not used.

## 1.2.2

- Fixed two rare cases where the same spawn point could be given to several players: when two points were very close to each other, which needs a small spawn radius, and when the game moved the player up because something was in the way.

## 1.2.1

- Spawn points are checked again before use: after a change of spawn radius, world border or world spawn, old points outside the new area are no longer used.
- With a spawn radius of 0, players appear in the column of the world spawn, not somewhere else in its chunk.
- Fixed a crash with an extremely large spawn radius.
- Spawn points are now found in superflat worlds.
- Coming back from the End now marks the point as used.
- Java arguments outside the limits are corrected and reported in the log: 0 to 20 points, radius 0 to 16.
- The number of points never goes above `maxPoints`, even when `minPoints` is higher.
- Chunks are released when players appear in Adventure mode, where the points are not used.
- A chunk that never finishes loading no longer blocks a point: after 10 minutes, another place is used.
- A point is no longer used if lava, water, fire or another dangerous block was put on it.
- If the saved points cannot be read when the server starts, for example because another program is using the file, they are no longer erased. The mod reads them again later.
- A saved point is no longer lost when the server stops while this point is being prepared again.
- If another program is using a file when the points or the settings are saved, the old file is kept and the mod tries again a few seconds later.
- A saved point too close to another one is now kept for later. Before, it was forgotten.
- If the settings file cannot be read, it is no longer replaced with the default settings, and `/spawnpoints set` changes nothing.
- Forge: a server with this mod no longer looks incompatible to players who do not have it.

## 1.2.0

- Now available for Minecraft 1.20.1, on Forge and Fabric, with the same features and settings.
- The number of points now adapts to the players online and to the processor threads: 1 by default, up to 5.
- New `/spawnpoints` command for operators: a chart of the rule, with buttons to change it.
- New config file, used without a restart: `config/instant-spawn-points.toml`.
- Extra points are unloaded 5 minutes after players leave, and used again later.
- Java arguments from 1.1.0 still work.

## 1.1.0

First public release.

- Keeps two safe spawn points ready, with the terrain already generated.
- Prepared points are kept after a server restart.
