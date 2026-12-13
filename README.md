# EventRestore

Paper 1.20.1 / Java 17.

## Player commands
- `/event` opens the main menu.
- **Restore** stores the full inventory, armor and offhand, then clears them.
- **Stored** opens the player's private stored-items GUI. Click an item to claim it individually.
- `/event restore` and `/event claim` remain as command shortcuts.

## Admin commands
- `/event admin lock` locks the Stored GUI for regular players. Restore remains available.
- `/event admin unlock` unlocks Stored.
- `/event admin <player>` inspects an online player's saved items.
- `/event admin restore <player>` restores saved items to an online player.

## Configuration
All messages, GUI titles, item names, lore, materials and slots are configurable in `plugins/EventRestore/message.yml`.
The Stored lock state is saved in `config.yml`.

## Build
GitHub Actions builds the JAR automatically. Download it from the workflow Artifacts section.
