# Base Finder (Meteor Client addon, Minecraft 1.21.11)

Adds a **Base Finder** category with one module that scans the chunks your client has loaded and flags likely player bases.

## Installer exe
`Base-Finder-Injecter.exe` installs everything into `.minecraft\mods` in one go:
- the Base Finder addon jar (replacing older versions),
- Meteor Client 1.21.11 build 86 (bundled inside the exe; replaces any other Meteor jar),
- Fabric API for 1.21.11 (downloaded from Modrinth if missing).
It warns if no Fabric Loader profile for 1.21.11 is installed; `setup.bat` can install that. Keep the exe in this folder: it finds the addon jar in `output\`, and offers to run `setup.bat` if the jar isn't built yet. For a different mods folder: `Install-BaseFinder.exe --mods "C:\path\to\mods"`.

## Use
1. Open the Meteor GUI (Right Shift), go to the **Base Finder** tab, enable **base-finder**.
2. Fly/travel around. Chunks load as you move; nearest ones are scanned first.
3. Finds show up in chat, as red boxes + yellow tracers, and are saved to
   `.minecraft\meteor-client\base-finder\<server>.txt`.

Detection signals (a chunk is flagged if any one hits its threshold, or the combined score reaches `min-score`):
- **Storage** - chests, barrels, shulkers, furnaces, hoppers (`min-storage`)
- **Player blocks** - glass, pistons, observers, mineral blocks, etc. (`min-player-blocks`, editable list)
- **Indicators** - signs, beds, banners, beacons, enchanting tables (`min-indicators`)
- **Entities** - item frames, armor stands, minecarts, so stacked/parked minecarts get caught (`min-entities`)

Tips: render distance is the scan limit, so ride an elytra with a high render distance. Raise `min-storage` / `min-player-blocks` if you get false positives (villages, mineshafts, strongholds); lower them or add torches/doors to `player-blocks` for a more sensitive search.
