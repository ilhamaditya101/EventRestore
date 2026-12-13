# EventRestore

Paper 1.20.1 / Java 17.

## Player commands
- `/event` opens the main menu.
- **Restore** stores the full inventory, armor and offhand, then clears them.
- **Stored** opens the player's private stored-items GUI. Click an item to claim it individually, or use the Claim All button to claim every item that fits.
- `/event restore` and `/event claim` remain as command shortcuts.

## Admin commands
- `/event admin lock` locks the Stored GUI for regular players. Restore remains available.
- `/event admin unlock` unlocks Stored.
- `/event admin <player>` inspects an online player's saved items.
- `/event admin restore <player>` restores saved items to an online player.
- `/event admin kits` opens the kit editor. Place kit items anywhere in the editor except the Save Kit and Auto Equip controls. Armor is detected by item type wherever it is placed. Click Save Kit (slot 49). Toggle Auto Equip (slot 51) to choose whether armor is equipped automatically.
- `/event admin kits reset` clears the one-time claim history so every player can claim the kit again.

## Kits
- The Kits button is in the main menu at slot 13.
- Players can claim the kit only once per UUID.
- The entire inventory, armor and offhand must be empty before claiming. The kit does not configure or give an offhand item.
- Kit contents and claim history are stored in `kits.yml`.

## Configuration
All messages, GUI titles, item names, lore, materials and slots are configurable in `plugins/EventRestore/message.yml`.
The Stored lock state is saved in `config.yml`.

## Build
GitHub Actions builds the JAR automatically. Download it from the workflow Artifacts section.
