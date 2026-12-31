# Changelog

## 1.3.0

- Now available for Minecraft 1.12.2, on Forge.
- Aims to keep 2 to 8 spawn points ready by default, depending on the players online.
- Prepared points are remembered after a server restart, and checked again before use.
- Settings: `config/instant-spawn-points.cfg`, used without a restart.
- Avoids a Forge 1.12.2 bug that can disconnect players joining a busy server. This can be turned off.
- When several players join at the same instant, they enter one after another, to avoid Forge login errors. The wait can be changed or turned off.
- The `/spawnpoints` command is not available in this version.
