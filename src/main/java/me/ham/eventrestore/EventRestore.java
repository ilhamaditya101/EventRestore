package me.ham.eventrestore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

public final class EventRestore extends JavaPlugin implements Listener, CommandExecutor {
    private final Map<UUID, StoredInventory> storage = new HashMap<>();
    private final Map<UUID, MenuSession> sessions = new HashMap<>();
    private YamlConfiguration messages;
    private File messageFile;
    private boolean storedLocked;
    private File kitsFile;
    private YamlConfiguration kits;
    private final Set<UUID> kitClaimed = new HashSet<>();

    @Override public void onEnable() {
        getDataFolder().mkdirs();
        saveDefaultConfig();
        storedLocked = getConfig().getBoolean("stored-locked", false);
        messageFile = new File(getDataFolder(), "message.yml");
        if (!messageFile.exists()) saveResource("message.yml", false);
        reloadMessages();
        loadKits();
        loadAll();
        Objects.requireNonNull(getCommand("event")).setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("EventRestore enabled.");
    }

    @Override public void onDisable() { saveAll(); }

    private void reloadMessages() {
        messages = YamlConfiguration.loadConfiguration(messageFile);
    }

    private String raw(String path, String fallback) {
        return messages.getString(path, fallback);
    }
    private String msg(String path) { return color(raw("messages." + path, "&cMissing message: " + path)); }
    private String color(String text) { return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text); }
    private List<String> lore(String path) {
        List<String> lines = messages.getStringList(path);
        List<String> out = new ArrayList<>();
        for (String line : lines) out.add(color(line));
        return out;
    }
    private Material material(String path, Material fallback) {
        Material m = Material.matchMaterial(raw(path, fallback.name()));
        return m == null ? fallback : m;
    }
    private int slot(String path, int fallback) { return messages.getInt(path, fallback); }
    private String title(String path, String fallback) { return color(raw(path, fallback)); }
    private ItemStack button(String path, Material fallback, String defaultName) {
        Material type = material("gui.items." + path + ".material", fallback);
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(title("gui.items." + path + ".name", defaultName));
        meta.setLore(lore("gui.items." + path + ".lore"));
        item.setItemMeta(meta);
        return item;
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player p)) { sender.sendMessage(msg("player-only")); return true; }
            if (!p.hasPermission("eventrestore.use")) { p.sendMessage(msg("no-permission")); return true; }
            openMain(p);
            return true;
        }

        if (args[0].equalsIgnoreCase("admin")) {
            if (!(sender instanceof Player admin)) { sender.sendMessage(msg("player-only")); return true; }
            if (!admin.hasPermission("eventrestore.admin")) { admin.sendMessage(msg("no-permission")); return true; }
            adminCommand(admin, args);
            return true;
        }

        if (!(sender instanceof Player p)) { sender.sendMessage(msg("player-only")); return true; }
        if (!p.hasPermission("eventrestore.use")) { p.sendMessage(msg("no-permission")); return true; }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "restore" -> backupAndClear(p);
            case "claim" -> openStored(p);
            default -> openMain(p);
        }
        return true;
    }

    private void openMain(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, title("gui.main.title", "&8Event Menu"));
        inv.setItem(slot("gui.main.stored-slot", 21), button("stored", Material.CHEST, "&aStored"));
        inv.setItem(slot("gui.main.restore-slot", 23), button("restore", Material.ENDER_CHEST, "&bRestore"));
        inv.setItem(slot("gui.main.kits-slot", 13), button("kits", Material.BUNDLE, "&eKits"));
        sessions.put(p.getUniqueId(), new MenuSession(MenuType.MAIN, inv, null));
        p.openInventory(inv);
    }

    private void backupAndClear(Player p) {
        UUID id = p.getUniqueId();
        StoredInventory old = storage.get(id);
        if (old != null && old.hasItems()) { p.sendMessage(msg("already-stored")); return; }

        PlayerInventory inv = p.getInventory();
        StoredInventory saved = new StoredInventory(
                cloneArray(inv.getStorageContents()), cloneArray(inv.getArmorContents()),
                cloneItem(inv.getItemInOffHand()), p.getName());
        if (!saved.hasItems()) { p.sendMessage(msg("nothing-to-restore")); return; }

        storage.put(id, saved);
        save(id);
        inv.clear();
        inv.setArmorContents(new ItemStack[4]);
        inv.setItemInOffHand(null);
        p.updateInventory();
        p.sendMessage(msg("restore-success"));
        p.closeInventory();
    }

    private void openStored(Player p) {
        if (storedLocked && !p.hasPermission("eventrestore.admin")) {
            p.sendMessage(msg("stored-locked"));
            return;
        }
        StoredInventory saved = storage.get(p.getUniqueId());
        if (saved == null || !saved.hasItems()) { p.sendMessage(msg("no-stored-items")); return; }

        Inventory gui = Bukkit.createInventory(null, 54, title("gui.stored.title", "&8Stored Items"));
        Map<Integer, ClaimEntry> entries = new HashMap<>();
        int[] contentSlots = messages.getIntegerList("gui.stored.content-slots").stream().mapToInt(Integer::intValue).toArray();
        if (contentSlots.length == 0) {
            contentSlots = new int[36];
            for (int i = 0; i < 36; i++) contentSlots[i] = i;
        }
        for (int i = 0; i < Math.min(saved.contents.length, contentSlots.length); i++) {
            if (valid(saved.contents[i]) && contentSlots[i] >= 0 && contentSlots[i] < 54) {
                gui.setItem(contentSlots[i], cloneItem(saved.contents[i]));
                entries.put(contentSlots[i], new ClaimEntry(ClaimKind.CONTENT, i));
            }
        }
        int[] armorSlots = {slot("gui.stored.helmet-slot",45), slot("gui.stored.chestplate-slot",46),
                slot("gui.stored.leggings-slot",47), slot("gui.stored.boots-slot",48)};
        for (int i = 0; i < Math.min(4, saved.armor.length); i++) {
            if (valid(saved.armor[i])) {
                gui.setItem(armorSlots[i], cloneItem(saved.armor[i]));
                entries.put(armorSlots[i], new ClaimEntry(ClaimKind.ARMOR, i));
            }
        }
        int offhandSlot = slot("gui.stored.offhand-slot", 50);
        if (valid(saved.offhand)) {
            gui.setItem(offhandSlot, cloneItem(saved.offhand));
            entries.put(offhandSlot, new ClaimEntry(ClaimKind.OFFHAND, 0));
        }
        gui.setItem(49, button("claim-all", Material.HOPPER, "&a&lCLAIM ALL"));
        sessions.put(p.getUniqueId(), new MenuSession(MenuType.STORED, gui, entries));
        p.openInventory(gui);
    }

    private void claimAll(Player p) {
        StoredInventory saved = storage.get(p.getUniqueId());
        if (saved == null) return;
        int claimed = 0;
        for (int i = 0; i < saved.contents.length; i++) {
            if (valid(saved.contents[i]) && addStoredItem(p, saved.contents[i])) { saved.contents[i] = null; claimed++; }
        }
        for (int i = 0; i < saved.armor.length; i++) {
            if (valid(saved.armor[i]) && addStoredItem(p, saved.armor[i])) { saved.armor[i] = null; claimed++; }
        }
        if (valid(saved.offhand) && addStoredItem(p, saved.offhand)) { saved.offhand = null; claimed++; }
        save(p.getUniqueId());
        if (claimed == 0) p.sendMessage(msg("inventory-full"));
        else p.sendMessage(color(msg("claim-all-success").replace("%amount%", String.valueOf(claimed))));
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> openStored(p));
    }

    private boolean addStoredItem(Player p, ItemStack item) {
        PlayerInventory inventory = p.getInventory();
        Inventory simulated = Bukkit.createInventory(null, 36);
        simulated.setContents(cloneArray(inventory.getStorageContents()));
        if (!simulated.addItem(cloneItem(item)).isEmpty()) return false;
        inventory.setStorageContents(simulated.getContents());
        return true;
    }

    private void claim(Player p, ClaimEntry entry) {
        StoredInventory saved = storage.get(p.getUniqueId());
        if (saved == null) return;
        ItemStack item = switch (entry.kind) {
            case CONTENT -> entry.index < saved.contents.length ? saved.contents[entry.index] : null;
            case ARMOR -> entry.index < saved.armor.length ? saved.armor[entry.index] : null;
            case OFFHAND -> saved.offhand;
        };
        if (!valid(item)) return;
        if (!addStoredItem(p, item)) { p.sendMessage(msg("inventory-full")); return; }
        switch (entry.kind) {
            case CONTENT -> saved.contents[entry.index] = null;
            case ARMOR -> saved.armor[entry.index] = null;
            case OFFHAND -> saved.offhand = null;
        }
        save(p.getUniqueId());
        p.sendMessage(msg("claim-success"));
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> openStored(p));
    }

    private void adminCommand(Player admin, String[] args) {
        if (args.length < 2) { admin.sendMessage(msg("admin-usage")); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "kits" -> {
                if (args.length >= 3 && args[2].equalsIgnoreCase("reset")) {
                    kitClaimed.clear();
                    saveKits();
                    admin.sendMessage(msg("kit-reset-success"));
                } else openKitEditor(admin);
            }
            case "lock" -> {
                storedLocked = true; getConfig().set("stored-locked", true); saveConfig();
                admin.sendMessage(msg("lock-success"));
            }
            case "unlock" -> {
                storedLocked = false; getConfig().set("stored-locked", false); saveConfig();
                admin.sendMessage(msg("unlock-success"));
            }
            case "restore" -> {
                if (args.length < 3) { admin.sendMessage(msg("admin-restore-usage")); return; }
                Player target = Bukkit.getPlayerExact(args[2]);
                if (target == null) { admin.sendMessage(msg("player-not-online")); return; }
                restoreAll(target);
                admin.sendMessage(color(msg("admin-restored").replace("%player%", target.getName())));
            }
            default -> {
                if (args.length >= 2) {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) { admin.sendMessage(msg("player-not-online")); return; }
                    openAdminView(admin, target);
                } else admin.sendMessage(msg("admin-usage"));
            }
        }
    }

    private void loadKits() {
        kitsFile = new File(getDataFolder(), "kits.yml");
        if (!kitsFile.exists()) {
            try { kitsFile.createNewFile(); } catch (Exception ex) { getLogger().warning("Could not create kits.yml: " + ex.getMessage()); }
        }
        kits = YamlConfiguration.loadConfiguration(kitsFile);
        for (String id : kits.getStringList("claimed")) {
            try { kitClaimed.add(UUID.fromString(id)); } catch (IllegalArgumentException ignored) {}
        }
    }

    private void saveKits() {
        List<String> claimed = new ArrayList<>();
        for (UUID id : kitClaimed) claimed.add(id.toString());
        kits.set("claimed", claimed);
        try { kits.save(kitsFile); } catch (Exception ex) { getLogger().severe("Could not save kits.yml: " + ex.getMessage()); }
    }

    private void openKitEditor(Player admin) {
        Inventory gui = Bukkit.createInventory(null, 54, title("gui.kit-editor.title", "&8Kit Editor"));
        for (int i = 0; i < 36; i++) {
            ItemStack item = kits.getItemStack("items." + i);
            if (valid(item)) gui.setItem(i, cloneItem(item));
        }
        for (int i = 0; i < 54; i++) {
            if (i == 49 || i == 51) continue;
            ItemStack item = kits.getItemStack("items." + i);
            if (valid(item)) gui.setItem(i, cloneItem(item));
        }
        String[] armorKeys = {"boots", "leggings", "chestplate", "helmet"};
        for (String key : armorKeys) {
            ItemStack item = kits.getItemStack("armor." + key);
            if (valid(item)) {
                for (int i = 0; i < 54; i++) {
                    if (i == 49 || i == 51) continue;
                    if (!valid(gui.getItem(i))) { gui.setItem(i, cloneItem(item)); break; }
                }
            }
        }
        updateKitEditorControls(gui);
        sessions.put(admin.getUniqueId(), new MenuSession(MenuType.KIT_EDITOR, gui, null));
        admin.openInventory(gui);
    }

    private void updateKitEditorControls(Inventory gui) {
        gui.setItem(49, button("kit-save", Material.EMERALD, "&aSave Kit"));
        gui.setItem(51, button(kits.getBoolean("auto-equip-armor", true) ? "kit-auto-equip-on" : "kit-auto-equip-off",
                kits.getBoolean("auto-equip-armor", true) ? Material.DIAMOND_CHESTPLATE : Material.CHAINMAIL_CHESTPLATE,
                kits.getBoolean("auto-equip-armor", true) ? "&aAuto Equip: ON" : "&cAuto Equip: OFF"));
    }

    private void saveKitEditor(Player admin, Inventory gui) {
        for (int i = 0; i < 54; i++) {
            if (i == 49 || i == 51) continue;
            kits.set("items." + i, null);
        }
        String[] armorKeys = {"boots", "leggings", "chestplate", "helmet"};
        for (String key : armorKeys) kits.set("armor." + key, null);
        for (int i = 0; i < 54; i++) {
            if (i == 49 || i == 51) continue;
            ItemStack item = gui.getItem(i);
            if (!valid(item)) continue;
            String armorType = armorType(item.getType());
            if (armorType != null) kits.set("armor." + armorType, item.clone());
            else kits.set("items." + i, item.clone());
        }
        kits.set("offhand", null);
        saveKits();
        admin.sendMessage(msg("kit-save-success"));
        admin.closeInventory();
    }

    private String armorType(Material material) {
        String name = material.name();
        if (name.endsWith("_BOOTS")) return "boots";
        if (name.endsWith("_LEGGINGS")) return "leggings";
        if (name.endsWith("_CHESTPLATE")) return "chestplate";
        if (name.endsWith("_HELMET") || material == Material.TURTLE_HELMET) return "helmet";
        return null;
    }

    private void claimKit(Player p) {
        UUID id = p.getUniqueId();
        if (kitClaimed.contains(id)) { p.sendMessage(msg("kit-already-claimed")); return; }
        PlayerInventory inv = p.getInventory();
        for (ItemStack item : inv.getStorageContents()) if (valid(item)) { p.sendMessage(msg("kit-inventory-not-empty")); return; }
        for (ItemStack item : inv.getArmorContents()) if (valid(item)) { p.sendMessage(msg("kit-inventory-not-empty")); return; }
        if (valid(inv.getItemInOffHand()) || valid(p.getItemOnCursor())) { p.sendMessage(msg("kit-inventory-not-empty")); return; }

        boolean hasKit = false;
        for (int i = 0; i < 54; i++) if (valid(kits.getItemStack("items." + i))) hasKit = true;
        String[] armorKeys = {"boots", "leggings", "chestplate", "helmet"};
        for (String key : armorKeys) if (valid(kits.getItemStack("armor." + key))) hasKit = true;
        if (!hasKit) { p.sendMessage(msg("kit-not-configured")); return; }

        for (int i = 0; i < 54; i++) {
            ItemStack item = kits.getItemStack("items." + i);
            if (valid(item)) giveKitItem(p, item);
        }
        boolean autoEquip = kits.getBoolean("auto-equip-armor", true);
        for (int i = 0; i < 4; i++) {
            ItemStack item = kits.getItemStack("armor." + armorKeys[i]);
            if (!valid(item)) continue;
            if (autoEquip) inv.setArmorContents(setArmorSlot(inv.getArmorContents(), i, item));
            else giveKitItem(p, item);
        }
        kitClaimed.add(id);
        saveKits();
        p.updateInventory();
        p.sendMessage(msg("kit-claim-success"));
        p.closeInventory();
    }

    private void giveKitItem(Player p, ItemStack item) {
        Map<Integer, ItemStack> leftovers = p.getInventory().addItem(cloneItem(item));
        for (ItemStack leftover : leftovers.values()) p.getWorld().dropItemNaturally(p.getLocation(), leftover);
    }

    private ItemStack[] setArmorSlot(ItemStack[] armor, int slot, ItemStack item) {
        ItemStack[] copy = cloneArray(armor);
        if (slot >= 0 && slot < copy.length) copy[slot] = cloneItem(item);
        return copy;
    }

    private void openAdminView(Player admin, Player target) {
        StoredInventory saved = storage.get(target.getUniqueId());
        if (saved == null || !saved.hasItems()) { admin.sendMessage(msg("no-stored-items")); return; }
        Inventory gui = Bukkit.createInventory(null, 54, color("&4Saved: " + target.getName()));
        for (int i = 0; i < Math.min(saved.contents.length, 36); i++)
            if (valid(saved.contents[i])) gui.setItem(i, cloneItem(saved.contents[i]));
        gui.setItem(49, button("admin-restore", Material.CHEST, "&aRestore All"));
        sessions.put(admin.getUniqueId(), new MenuSession(MenuType.ADMIN, gui, null, target.getUniqueId()));
        admin.openInventory(gui);
    }

    private void restoreAll(Player p) {
        StoredInventory saved = storage.get(p.getUniqueId());
        if (saved == null || !saved.hasItems()) { p.sendMessage(msg("no-stored-items")); return; }
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < Math.min(36, saved.contents.length); i++) {
            if (valid(saved.contents[i])) {
                Map<Integer, ItemStack> left = inv.addItem(cloneItem(saved.contents[i]));
                for (ItemStack overflow : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), overflow);
            }
        }
        ItemStack[] armor = cloneArray(saved.armor);
        for (int i = 0; i < Math.min(4, armor.length); i++) {
            if (!valid(armor[i])) continue;
            if (!valid(inv.getArmorContents()[i])) {
                ItemStack[] current = inv.getArmorContents();
                current[i] = cloneItem(armor[i]);
                inv.setArmorContents(current);
            } else {
                Map<Integer, ItemStack> left = inv.addItem(cloneItem(armor[i]));
                for (ItemStack overflow : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), overflow);
            }
        }
        if (valid(saved.offhand)) {
            if (!valid(inv.getItemInOffHand())) inv.setItemInOffHand(cloneItem(saved.offhand));
            else {
                Map<Integer, ItemStack> left = inv.addItem(cloneItem(saved.offhand));
                for (ItemStack overflow : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), overflow);
            }
        }
        storage.remove(p.getUniqueId());
        save(p.getUniqueId());
        p.updateInventory();
        p.sendMessage(msg("restore-all-success"));
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        MenuSession session = sessions.get(p.getUniqueId());
        if (session == null || e.getView().getTopInventory() != session.inventory) return;

        if (session.type == MenuType.KIT_EDITOR) {
            if (e.isShiftClick() && e.getClickedInventory() != session.inventory) { e.setCancelled(true); return; }
            if (e.getClickedInventory() == session.inventory) {
                int rawSlot = e.getRawSlot();
                if (rawSlot == 49 || rawSlot == 51) {
                    e.setCancelled(true);
                    if (rawSlot == 49) saveKitEditor(p, session.inventory);
                    else {
                        kits.set("auto-equip-armor", !kits.getBoolean("auto-equip-armor", true));
                        updateKitEditorControls(session.inventory);
                        p.sendMessage(msg(kits.getBoolean("auto-equip-armor") ? "kit-auto-equip-on" : "kit-auto-equip-off"));
                    }
                }
            }
            return;
        }

        e.setCancelled(true);
        if (e.getClickedInventory() != session.inventory) return;
        int slot = e.getRawSlot();
        if (session.type == MenuType.MAIN) {
            if (slot == slot("gui.main.restore-slot",23)) backupAndClear(p);
            else if (slot == slot("gui.main.stored-slot",21)) openStored(p);
            else if (slot == slot("gui.main.kits-slot",13)) claimKit(p);
        } else if (session.type == MenuType.STORED) {
            if (slot == 49) claimAll(p);
            else {
                ClaimEntry entry = session.entries.get(slot);
                if (entry != null) claim(p, entry);
            }
        } else if (session.type == MenuType.ADMIN && slot == 49 && session.target != null) {
            Player target = Bukkit.getPlayer(session.target);
            if (target != null) restoreAll(target);
            else p.sendMessage(msg("player-not-online"));
            p.closeInventory();
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        MenuSession session = sessions.get(p.getUniqueId());
        if (session == null || session.type != MenuType.KIT_EDITOR || e.getView().getTopInventory() != session.inventory) return;
        if (e.getRawSlots().contains(49) || e.getRawSlots().contains(51)) e.setCancelled(true);
    }

    @EventHandler public void onClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) {
            MenuSession session = sessions.get(p.getUniqueId());
            if (session != null && e.getInventory() == session.inventory) sessions.remove(p.getUniqueId());
        }
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        sessions.remove(e.getPlayer().getUniqueId());
        save(e.getPlayer().getUniqueId());
    }

    private void loadAll() {
        File dir = new File(getDataFolder(), "players");
        File[] files = dir.listFiles((d,n) -> n.endsWith(".yml"));
        if (files == null) return;
        for (File f : files) try {
            UUID id = UUID.fromString(f.getName().replace(".yml",""));
            StoredInventory s = StoredInventory.load(f);
            if (s != null && s.hasItems()) storage.put(id,s);
        } catch (Exception ex) { getLogger().warning("Could not load " + f.getName() + ": " + ex.getMessage()); }
    }
    private void saveAll() { for (UUID id : new HashSet<>(storage.keySet())) save(id); }
    private void save(UUID id) {
        File dir = new File(getDataFolder(), "players"); dir.mkdirs();
        File f = new File(dir, id + ".yml");
        StoredInventory s = storage.get(id);
        if (s == null || !s.hasItems()) { if (f.exists()) f.delete(); return; }
        s.save(f);
    }
    private static ItemStack[] cloneArray(ItemStack[] a) {
        if (a == null) return new ItemStack[0];
        ItemStack[] out = new ItemStack[a.length];
        for (int i=0;i<a.length;i++) out[i]=cloneItem(a[i]);
        return out;
    }
    private static ItemStack cloneItem(ItemStack i) { return i == null ? null : i.clone(); }
    private static boolean valid(ItemStack i) { return i != null && i.getType()!=Material.AIR; }

    private enum MenuType { MAIN, STORED, ADMIN, KIT_EDITOR }
    private enum ClaimKind { CONTENT, ARMOR, OFFHAND }
    private record ClaimEntry(ClaimKind kind, int index) {}
    private static final class MenuSession {
        final MenuType type; final Inventory inventory; final Map<Integer,ClaimEntry> entries; final UUID target;
        MenuSession(MenuType type, Inventory inventory, Map<Integer,ClaimEntry> entries) { this(type,inventory,entries,null); }
        MenuSession(MenuType type, Inventory inventory, Map<Integer,ClaimEntry> entries, UUID target) {
            this.type=type; this.inventory=inventory; this.entries=entries == null ? new HashMap<>() : entries; this.target=target;
        }
    }
    private static final class StoredInventory {
        ItemStack[] contents, armor; ItemStack offhand; String playerName;
        StoredInventory(ItemStack[] c, ItemStack[] a, ItemStack o, String n) { contents=c; armor=a; offhand=o; playerName=n; }
        boolean hasItems() {
            if (valid(offhand)) return true;
            for (ItemStack i:contents) if(valid(i)) return true;
            for (ItemStack i:armor) if(valid(i)) return true;
            return false;
        }
        void save(File f) {
            YamlConfiguration y = new YamlConfiguration();
            y.set("player-name",playerName); y.set("contents",Arrays.asList(contents));
            y.set("armor",Arrays.asList(armor)); y.set("offhand",offhand);
            try { y.save(f); } catch(Exception ex) { ex.printStackTrace(); }
        }
        static StoredInventory load(File f) {
            YamlConfiguration y=YamlConfiguration.loadConfiguration(f);
            List<?> c=y.getList("contents"), a=y.getList("armor");
            ItemStack[] contents=c==null?new ItemStack[36]:c.toArray(new ItemStack[0]);
            ItemStack[] armor=a==null?new ItemStack[4]:a.toArray(new ItemStack[0]);
            return new StoredInventory(contents,armor,y.getItemStack("offhand"),y.getString("player-name","Unknown"));
        }
    }
}