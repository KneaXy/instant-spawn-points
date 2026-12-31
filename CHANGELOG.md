# Changelog

## 1.3.1

- New: when many players die together and no point is ready, each one waits on the death screen until a point is prepared, then appears with the terrain already there. First come, first served. Clicking again does not change the order.
- This wait is 15 seconds at most by default. Change it with `respawnWait`, or use 0 to turn it off.
- Players with a bed, or with a point already prepared, do not wait.
- While players are waiting, the server works harder to prepare points, so its TPS can drop more during that time.

## 1.3.0

- Now available for Minecraft 1.12.2, on Forge.
- Aims to keep 2 to 8 spawn points ready by default, depending on the players online.
- Prepared points are remembered after a server restart, and checked again before use.
- Settings: `config/instant-spawn-points.cfg`, used without a restart.
- Avoids a Forge 1.12.2 bug that can disconnect players joining a busy server. This can be turned off.
- When several players join at the same instant, they enter one after another, to avoid Forge login errors. The wait can be changed or turned off.
- The `/spawnpoints` command is not available in this version.
