# Castle-MC (CustomOrePlugin)

Paper plugin that adds **custom ores** with custom textures, world generation, and custom drops.

## Features

- Custom block textures via note-block states (ItemsAdder `REAL_NOTE` style)
- Custom drop item textures via `custom-model-data`
- Auto-generates ore veins in new chunks
- Fortune / Silk Touch support
- Auto-sends resource pack when players join
- Does not replace terracotta/mushroom textures globally

## Requirements

- Paper **26.1.2** (Minecraft 26.1.2)
- Java **25**
- Open firewall port for the resource pack (default `8163`) if players join remotely

## Build

```bash
cd CustomOrePlugin
mvn clean package
```

Copy `target/CustomOrePlugin.jar` ? server `plugins/` folder, then restart.

## Commands

| Command | Description |
|---------|-------------|
| `/customore list` | List ores |
| `/customore reload` | Reload config + rebuild pack |
| `/customore pack` | Re-download resource pack |
| `/customore give <ore> [player] [amount] [drop\|block]` | Give drop or ore block |

## How textures work

Custom ores are **note blocks** with unique `instrument` + `note` (same idea as ItemsAdder `REAL_NOTE`).
Only those states look like ores; normal note blocks stay vanilla.

| Ore | Instrument | Note | Drop CMD | Block item CMD |
|-----|------------|------|----------|----------------|
| mythril | CUSTOM_HEAD | 1 | 1001 | 2001 |
| firestone | CUSTOM_HEAD | 2 | 1002 | 2002 |
| moonstone | CUSTOM_HEAD | 3 | 1003 | 2003 |

### Edit textures

After first run, edit files in:

`plugins/CustomOrePlugin/resourcepack/assets/customore/textures/`

| File | What it is |
|------|------------|
| `block/mythril_ore.png` | Ore block in the world |
| `item/mythril_ingot.png` | Drop item icon |
| (same pattern for firestone / moonstone) | |

Use **16�16** (or 32�32) PNGs. Then run `/customore reload` and `/customore pack`.

### Config example

```yaml
resource-pack:
  enabled: true
  port: 8163
  host: "127.0.0.1"   # your public IP/domain for online players
  require: false

ores:
  mythril:
    display-name: "&bMythril Ore"
    block: LIGHT_BLUE_TERRACOTTA
    drop:
      material: PAPER
      custom-model-data: 1001
      name: "&bMythril Ingot"
      amount: 1
      fortune: true
```

## Notes

- Generation only affects **new chunks**.
- Host terracotta blocks will all look like the custom ore while the pack is on � don�t use those colors for builds.
- Delete `plugins/CustomOrePlugin/resourcepack/` then reload if you want to restore bundled default textures.

## Permissions

- `customore.admin` � commands (default: op)
- `customore.mine` � custom drops (default: true)
