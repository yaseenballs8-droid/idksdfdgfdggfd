package com.adminbarrels;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * AdminInfiniteBarrels
 *
 * ONLY affects Barrels (no chests, shulker boxes, hoppers, etc).
 * Only players holding the "infinitebarrels.admin" permission (grant via
 * LuckPerms) can create, toggle, or forcibly remove an infinite barrel.
 *
 * Usage:
 *   Look directly at a placed Barrel, run /infinitebarrel to toggle it
 *   into (or out of) infinite mode. Whatever item sits in a slot gets
 *   topped back up to a full stack the instant any is removed, whether
 *   via the GUI or a hopper pulling from below/beside it.
 */
public final class AdminInfiniteBarrels extends JavaPlugin implements Listener, CommandExecutor {

    private static final String PERMISSION = "infinitebarrels.admin";

    private final Set<String> infiniteBarrels = new HashSet<>();

    private File dataFile;
    private FileConfiguration dataConfig;

    @Override
    public void onEnable() {
        loadData();
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("infinitebarrel") != null) {
            getCommand("infinitebarrel").setExecutor(this);
        }
        getLogger().info("AdminInfiniteBarrels enabled. Tracking " + infiniteBarrels.size() + " infinite barrel(s).");
    }

    @Override
    public void onDisable() {
        saveData();
    }

    // ---------------------------------------------------------------
    // Persistence
    // ---------------------------------------------------------------

    private void loadData() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "barrels.yml");
        if (!dataFile.exists()) {
            try {
                dataFile.createNewFile();
            } catch (IOException e) {
                getLogger().severe("Could not create barrels.yml: " + e.getMessage());
            }
        }
        dataConfig = YamlConfiguration.loadConfiguration(dataFile);
        infiniteBarrels.clear();
        infiniteBarrels.addAll(dataConfig.getStringList("barrels"));
    }

    private void saveData() {
        if (dataConfig == null || dataFile == null) return;
        dataConfig.set("barrels", new ArrayList<>(infiniteBarrels));
        try {
            dataConfig.save(dataFile);
        } catch (IOException e) {
            getLogger().severe("Could not save barrels.yml: " + e.getMessage());
        }
    }

    private String keyOf(Location loc) {
        return loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }

    // ---------------------------------------------------------------
    // Command: /infinitebarrel
    // ---------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("This command can only be used in-game.");
            return true;
        }
        Player player = (Player) sender;

        if (!player.hasPermission(PERMISSION)) {
            player.sendMessage("§cYou do not have permission to do that.");
            return true;
        }

        Block target = player.getTargetBlockExact(5);
        if (target == null || target.getType() != Material.BARREL) {
            player.sendMessage("§cLook directly at a placed Barrel (within 5 blocks) and try again.");
            return true;
        }

        String key = keyOf(target.getLocation());
        if (infiniteBarrels.contains(key)) {
            infiniteBarrels.remove(key);
            saveData();
            player.sendMessage("§eThis barrel is §cno longer§e an infinite item source.");
        } else {
            infiniteBarrels.add(key);
            saveData();
            player.sendMessage("§aThis barrel is now an §linfinite item source§r§a! Items placed in it will never run out.");
        }
        return true;
    }

    // ---------------------------------------------------------------
    // Refill on GUI click (only for Barrels)
    // ---------------------------------------------------------------

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Barrel)) {
            return; // strictly barrels only
        }
        Barrel barrel = (Barrel) event.getInventory().getHolder();
        if (!infiniteBarrels.contains(keyOf(barrel.getLocation()))) {
            return;
        }

        int rawSlot = event.getRawSlot();
        Inventory topInventory = event.getInventory();
        if (rawSlot < 0 || rawSlot >= topInventory.getSize()) {
            return; // click was in the player's own inventory, not the barrel
        }

        ItemStack clickedItem = event.getCurrentItem();
        if (clickedItem == null || clickedItem.getType() == Material.AIR) {
            return;
        }

        final int slot = rawSlot;
        final ItemStack template = clickedItem.clone();
        final int maxStack = template.getType().getMaxStackSize();
        template.setAmount(maxStack);

        Bukkit.getScheduler().runTask(this, () -> {
            if (!(topInventory.getHolder() instanceof Barrel)) return;
            ItemStack current = topInventory.getItem(slot);
            if (current == null || current.getType() == Material.AIR || current.getAmount() < maxStack) {
                topInventory.setItem(slot, template.clone());
            }
        });
    }

    // ---------------------------------------------------------------
    // Refill on hopper extraction (only for Barrels)
    // ---------------------------------------------------------------

    @EventHandler
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (!(event.getSource().getHolder() instanceof Barrel)) {
            return;
        }
        Barrel barrel = (Barrel) event.getSource().getHolder();
        if (!infiniteBarrels.contains(keyOf(barrel.getLocation()))) {
            return;
        }

        final Inventory source = event.getSource();
        final Material movedType = event.getItem().getType();
        final int maxStack = movedType.getMaxStackSize();

        Bukkit.getScheduler().runTask(this, () -> {
            if (!(source.getHolder() instanceof Barrel)) return;
            for (int i = 0; i < source.getSize(); i++) {
                ItemStack item = source.getItem(i);
                if (item != null && item.getType() == movedType && item.getAmount() < maxStack) {
                    item.setAmount(maxStack);
                    source.setItem(i, item);
                }
            }
        });
    }

    // ---------------------------------------------------------------
    // Protection against unauthorized breaking
    // ---------------------------------------------------------------

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.BARREL) {
            return;
        }
        String key = keyOf(block.getLocation());
        if (!infiniteBarrels.contains(key)) {
            return;
        }

        Player player = event.getPlayer();
        boolean isAdmin = player.hasPermission(PERMISSION);

        if (isAdmin && player.isSneaking()) {
            infiniteBarrels.remove(key);
            saveData();
            player.sendMessage("§eInfinite barrel un-registered and broken.");
        } else {
            event.setCancelled(true);
            if (isAdmin) {
                player.sendMessage("§cSneak (crouch) while breaking to remove an infinite barrel.");
            } else {
                player.sendMessage("§cThis barrel is protected.");
            }
        }
    }
}
