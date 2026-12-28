# KXH Client 1.2

Fabric client mod for Minecraft Java 1.21.11 (Java 21, Yarn mappings).

Use it only in singleplayer or on servers that allow these features. Most public servers ban them.

## Build
Push to GitHub; the `build` workflow uploads `kxh-client-1.2-hotfix.jar`.
Locally (JDK 21, Gradle 9.2.1): `gradle clean build`, output in `build/libs/`.

## Install (Zalith Launcher 2)
1. Create a Fabric 1.21.11 instance (Loader 0.18.4 or newer).
2. Put Fabric API and `kxh-client-1.2-hotfix.jar` in its `mods` folder.
3. Add an on-screen button mapped to **Right Shift** (rebindable in Controls).

## Controls
- Tap a module to toggle it. Long-press, right-click or tap `>` for settings.
- Keybind: tap the Keybind box, then press a key.
- Tap a number box to type a value (open the keyboard, press Enter).
- HUD Editor (next to X): ClickGUI color theme and Horizontal / Vertical layout.
- ESC or `X` closes.

## Modules
- Player: Auto Totem, Auto Tool, Inventory Manager.
- Combat: Aimbot (with Auto Click and Multi Target), Anti Knockback, Auto Weapon, Auto Crystal.
- Visual: Xray Ores, Xray Blocks, Player ESP, Entity ESP, Nametags, Free Cam.
- World: Auto Mine.
- Misc: Coordinates, FPS, Keystrokes, Language, Notifications, Friends, Profiles.

No anti-cheat bypass of any kind.

## Icon
The icon appears where mod lists show mod icons. It does not change a launcher's instance icon.

## Verification status
1.2 has not been compiled or tested in game yet.
