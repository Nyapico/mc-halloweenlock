package com.studiodom.halloweenlock;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 免除リスト以外のプレイヤーが、自分の持ち物を「捨てる」「どこかにしまう」のを止める。
 * 取り出す・作業台などで使うのは止めない。
 */
public final class HalloweenLock extends JavaPlugin implements Listener {

    /** 上段がこれらのときは「しまう場所」ではないので止めない（閉じれば手元に戻るもの・自分の持ち物） */
    private static final Set<InventoryType> NOT_STORAGE = EnumSet.of(
            InventoryType.CRAFTING, InventoryType.CREATIVE, InventoryType.PLAYER,
            InventoryType.WORKBENCH, InventoryType.ANVIL, InventoryType.ENCHANTING,
            InventoryType.GRINDSTONE, InventoryType.SMITHING, InventoryType.STONECUTTER,
            InventoryType.LOOM, InventoryType.CARTOGRAPHY, InventoryType.MERCHANT);

    /** 上段を直接触っても「取るだけ」の操作 */
    private static final Set<InventoryAction> TAKE_ONLY = EnumSet.of(
            InventoryAction.NOTHING, InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF,
            InventoryAction.PICKUP_SOME, InventoryAction.PICKUP_ONE, InventoryAction.CLONE_STACK,
            InventoryAction.COLLECT_TO_CURSOR, InventoryAction.MOVE_TO_OTHER_INVENTORY);

    /** 手に持った物を入れられるブロック（入れた物が消える・置かれる） */
    private static final Set<Material> INSERT_BLOCKS = EnumSet.of(
            Material.COMPOSTER, Material.JUKEBOX, Material.CHISELED_BOOKSHELF, Material.DECORATED_POT,
            Material.LECTERN, Material.FLOWER_POT, Material.CAMPFIRE, Material.SOUL_CAMPFIRE);

    private final Set<UUID> exempt = new HashSet<>();
    private boolean enabled;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        enabled = getConfig().getBoolean("enabled", true);
        for (String s : getConfig().getStringList("exempt")) {
            try {
                exempt.add(UUID.fromString(s.trim()));
            } catch (IllegalArgumentException ex) {
                getLogger().warning("exempt の UUID が読めない: " + s);
            }
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("enabled=" + enabled + " exempt=" + exempt.size());
    }

    private boolean locked(HumanEntity p) {
        return enabled && p instanceof Player && !exempt.contains(p.getUniqueId());
    }

    private void deny(HumanEntity p, Cancellable e) {
        e.setCancelled(true);
        if (p instanceof Player pl) {
            pl.sendActionBar(net.kyori.adventure.text.Component.text(
                    "この台では持ち物を捨てたり、しまったりできません",
                    net.kyori.adventure.text.format.NamedTextColor.RED));
        }
    }

    private static boolean isStorage(Inventory top) {
        return top != null && !NOT_STORAGE.contains(top.getType());
    }

    // ---- 捨てる ----

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (locked(e.getPlayer())) {
            deny(e.getPlayer(), e);
        }
    }

    /** 死んでも持ち物を落とさない（落として拾わせる抜け道を塞ぐ） */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        if (locked(e.getPlayer())) {
            e.setKeepInventory(true);
            e.getDrops().clear();
        }
    }

    // ---- しまう ----

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (e instanceof InventoryCreativeEvent || !locked(e.getWhoClicked())) {
            return;
        }
        InventoryAction a = e.getAction();
        // バンドルに入れるのも「しまう」
        if (a.name().contains("INTO_BUNDLE")) {
            deny(e.getWhoClicked(), e);
            return;
        }
        Inventory top = e.getView().getTopInventory();
        if (!isStorage(top)) {
            return;
        }
        int raw = e.getRawSlot();
        boolean inTop = raw >= 0 && raw < top.getSize();
        if (inTop) {
            if (a == InventoryAction.HOTBAR_SWAP) {
                // 手元のスロットが空なら取り出すだけ
                ItemStack hb = e.getHotbarButton() >= 0
                        ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton())
                        : e.getWhoClicked().getInventory().getItemInOffHand();
                if (hb == null || hb.isEmpty()) {
                    return;
                }
                deny(e.getWhoClicked(), e);
                return;
            }
            if (!TAKE_ONLY.contains(a)) {
                deny(e.getWhoClicked(), e);
            }
            return;
        }
        // 下段から上段へ送る shift クリック
        if (a == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            deny(e.getWhoClicked(), e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!locked(e.getWhoClicked())) {
            return;
        }
        Inventory top = e.getView().getTopInventory();
        if (!isStorage(top)) {
            return;
        }
        for (int raw : e.getRawSlots()) {
            if (raw < top.getSize()) {
                deny(e.getWhoClicked(), e);
                return;
            }
        }
    }

    /** 額縁・アレイなど、エンティティに持たせる */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (!locked(e.getPlayer())) {
            return;
        }
        Entity t = e.getRightClicked();
        ItemStack hand = e.getPlayer().getInventory().getItem(e.getHand());
        if (hand == null || hand.isEmpty()) {
            return;
        }
        if (t instanceof ItemFrame || t.getType().name().equals("ALLAY")) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (locked(e.getPlayer()) && !e.getPlayerItem().isEmpty()) {
            deny(e.getPlayer(), e);
        }
    }

    /** コンポスター・ジュークボックス・飾り壺など、手に持った物を入れるブロック */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null
                || !locked(e.getPlayer()) || e.getItem() == null || e.getItem().isEmpty()) {
            return;
        }
        if (INSERT_BLOCKS.contains(e.getClickedBlock().getType())) {
            deny(e.getPlayer(), e);
        }
    }

    // ---- 切り替え ----

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean console = !(sender instanceof Player);
        if (!console && !exempt.contains(((Player) sender).getUniqueId())) {
            sender.sendMessage("このコマンドは使えません。");
            return true;
        }
        String sub = args.length == 0 ? "status" : args[0].toLowerCase();
        switch (sub) {
            case "on", "off" -> {
                enabled = sub.equals("on");
                getConfig().set("enabled", enabled);
                saveConfig();
                sender.sendMessage("[HalloweenLock] " + (enabled ? "有効にしました" : "無効にしました"));
            }
            default -> sender.sendMessage("[HalloweenLock] enabled=" + enabled + " exempt=" + exempt.size());
        }
        return true;
    }
}
