# Changelog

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
