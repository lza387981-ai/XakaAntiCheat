package ru.xaka.anticheat;

import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.event.EventBus;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BoundingBox;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

import java.util.*;
import java.io.File;
import java.io.IOException;

public final class XakaAntiCheat extends JavaPlugin implements Listener {
    private final Map<UUID, AlertCase> cases = new LinkedHashMap<>();
    private final Map<UUID, FollowSession> following = new HashMap<>();
    private final Map<UUID, Long> lastAlert = new HashMap<>();
    private NamespacedKey caseKey;
    private NamespacedKey actionKey;
    private boolean alertsEnabled = true;
    private File casesFile;
    private YamlConfiguration casesData;
    private GrimPlugin grimPlugin;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadCases();
        caseKey = new NamespacedKey(this, "case_uuid");
        actionKey = new NamespacedKey(this, "action");
        Bukkit.getPluginManager().registerEvents(this, this);
        if (Bukkit.getPluginManager().isPluginEnabled("GrimAC")) {
            try {
                GrimAbstractAPI api = GrimAPIProvider.get();
                EventBus bus = api.getEventBus();
                grimPlugin = api.getGrimPlugin(this);
                bus.get(FlagEvent.class).onFlagSupplier(grimPlugin, (user, check, verbose, cancelled) -> {
                    UUID playerId = user.getUniqueId();
                    String playerName = user.getName();
                    String checkName = check.getCheckName();
                    String details = verbose.get();
                    double violations = check.getViolations();
                    Bukkit.getScheduler().runTask(this, () -> flag(playerId, playerName, checkName,
                            "GrimAC VL " + String.format(Locale.US, "%.1f", violations)
                                    + (details.isBlank() ? "" : " | " + details)));
                    return cancelled;
                });
                getLogger().info("GrimAC API connected: real detection flags are forwarded to /acList.");
            } catch (Throwable error) {
                grimPlugin = null;
                getLogger().severe("Could not connect to GrimAC API: " + error.getMessage());
            }
        } else {
            getLogger().warning("GrimAC not found. Install GrimAC beside XakaAntiCheat to enable full detection forwarding.");
        }
        getLogger().info("XakaAntiCheat enabled. No automatic bans or punishments.");
    }

    @Override
    public void onDisable() {
        saveCases();
        if (grimPlugin != null && Bukkit.getPluginManager().isPluginEnabled("GrimAC")) {
            try { GrimAPIProvider.get().getEventBus().unregisterAllListeners(grimPlugin); }
            catch (Throwable ignored) { }
        }
        for (UUID moderator : new ArrayList<>(following.keySet())) stopFollowing(Bukkit.getPlayer(moderator), false);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("aclist")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("This command can only be used in-game.");
                return true;
            }
            if (!player.hasPermission("xakaac.mod")) {
                player.sendMessage(color("&cНедостаточно прав."));
                return true;
            }
            openList(player);
            return true;
        }

        if (command.getName().equalsIgnoreCase("ac")) {
            if (!(sender instanceof Player) && args.length > 0 && args[0].equalsIgnoreCase("stop")) {
                sender.sendMessage("This command can only be used in-game.");
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("stop") && sender instanceof Player player) {
                stopFollowing(player, true);
                return true;
            }
            if (!sender.hasPermission("xakaac.admin")) {
                sender.sendMessage(color("&cНедостаточно прав."));
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                sender.sendMessage(color("&aXakaAntiCheat: настройки перезагружены."));
            } else if (args.length == 1 && args[0].equalsIgnoreCase("alerts")) {
                alertsEnabled = !alertsEnabled;
                sender.sendMessage(color("&eУведомления: " + (alertsEnabled ? "&aвключены" : "&cвыключены")));
            } else {
                sender.sendMessage(color("&e/ac reload &7- перезагрузить настройки"));
                sender.sendMessage(color("&e/ac alerts &7- переключить уведомления"));
                sender.sendMessage(color("&e/ac stop &7- прекратить слежку"));
            }
            return true;
        }
        return false;
    }

    private void openList(Player viewer) {
        List<AlertCase> active = cases.values().stream()
                .sorted(Comparator.comparingLong((AlertCase c) -> c.lastAlert).reversed()).toList();
        Inventory inv = Bukkit.createInventory(new ListHolder(), 54, color("&8XakaAntiCheat &7| &fЖалобы"));
        int slot = 0;
        for (AlertCase alert : active) {
            if (slot >= 45) break;
            OfflinePlayer offline = Bukkit.getOfflinePlayer(alert.playerId);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                meta.setOwningPlayer(offline);
                meta.setDisplayName(color("&c" + alert.playerName));
                meta.setLore(List.of(
                        color("&7Причина: &f" + alert.reason),
                        color("&7Обнаружений: &f" + alert.count),
                        color("&7Статус: &eТребует проверки"),
                        color("&aНажми, чтобы открыть дело")
                ));
                meta.getPersistentDataContainer().set(caseKey, PersistentDataType.STRING, alert.playerId.toString());
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }
        if (following.containsKey(viewer.getUniqueId())) {
            inv.setItem(45, item(Material.REDSTONE, "&cПрекратить слежку", List.of("&7Вернуться в прежний режим и место."), "stop"));
        }
        inv.setItem(49, item(Material.BARRIER, "&cЗакрыть меню", null, "close-menu"));
        viewer.openInventory(inv);
    }

    private void openCase(Player viewer, UUID targetId) {
        AlertCase alert = cases.get(targetId);
        if (alert == null) {
            viewer.sendMessage(color("&cЭто дело уже закрыто."));
            openList(viewer);
            return;
        }
        Inventory inv = Bukkit.createInventory(new CaseHolder(targetId), 27,
                color("&8Дело: &f" + alert.playerName));
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta skull = (SkullMeta) head.getItemMeta();
        if (skull != null) {
            skull.setOwningPlayer(Bukkit.getOfflinePlayer(targetId));
            skull.setDisplayName(color("&f" + alert.playerName));
            skull.setLore(List.of(color("&7Причина: &f" + alert.reason),
                    color("&7Количество сигналов: &f" + alert.count),
                    color("&7Детали: &f" + alert.detail),
                    color("&7Последний сигнал: &f" + new java.util.Date(alert.lastAlert)),
                    color("&7Сигнал требует проверки модератором.")));
            head.setItemMeta(skull);
        }
        inv.setItem(4, head);
        inv.setItem(11, item(Material.ENDER_EYE, "&aНачать слежку",
                List.of("&7Перейти в режим наблюдателя", "&7и следить за игроком."), "follow"));
        inv.setItem(15, item(Material.LIME_DYE, "&aЗакрыть дело",
                List.of("&7Убрать игрока из списка жалоб."), "close"));
        inv.setItem(22, item(Material.ARROW, "&eНазад к жалобам", null, "back"));
        viewer.openInventory(inv);
    }

    private ItemStack item(Material material, String name, List<String> lore, String action) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(name));
            if (lore != null) meta.setLore(lore.stream().map(XakaAntiCheat::color).toList());
            if (action != null) meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof ListHolder) {
            event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || !clicked.hasItemMeta()) return;
            String action = clicked.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
            if ("close-menu".equals(action)) {
                player.closeInventory();
                return;
            }
            if ("stop".equals(action)) {
                stopFollowing(player, true);
                player.closeInventory();
                return;
            }
            String id = clicked.getItemMeta().getPersistentDataContainer().get(caseKey, PersistentDataType.STRING);
            if (id != null) openCase(player, UUID.fromString(id));
        } else if (top.getHolder() instanceof CaseHolder holder) {
            event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || !clicked.hasItemMeta()) return;
            String action = clicked.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
            if (action == null) return;
            switch (action) {
                case "follow" -> startFollowing(player, holder.targetId);
                case "close" -> {
                    cases.remove(holder.targetId);
                    saveCases();
                    player.sendMessage(color("&aДело закрыто. Игрок удалён из списка."));
                    openList(player);
                }
                case "back" -> openList(player);
            }
        }
    }

    private void startFollowing(Player moderator, UUID targetId) {
        Player target = Bukkit.getPlayer(targetId);
        if (target == null) {
            moderator.sendMessage(color("&cИгрок сейчас не в сети."));
            moderator.closeInventory();
            return;
        }
        if (moderator.getUniqueId().equals(targetId)) {
            moderator.sendMessage(color("&cНельзя следить за собой."));
            return;
        }
        stopFollowing(moderator, false);
        following.put(moderator.getUniqueId(),
                new FollowSession(moderator.getGameMode(), moderator.getLocation().clone()));
        moderator.closeInventory();
        moderator.setGameMode(GameMode.SPECTATOR);
        moderator.setSpectatorTarget(target);
        moderator.sendMessage(color("&aСлежка за &f" + target.getName()
                + "&a начата. Открой &e/acList &aи нажми «Прекратить слежку» либо введи &e/ac stop&a."));
    }

    private void stopFollowing(Player moderator, boolean notify) {
        if (moderator == null) return;
        FollowSession session = following.remove(moderator.getUniqueId());
        if (session == null) {
            if (notify) moderator.sendMessage(color("&eВы сейчас ни за кем не следите."));
            return;
        }
        moderator.setSpectatorTarget(null);
        moderator.setGameMode(session.gameMode);
        if (session.location.getWorld() != null) moderator.teleport(session.location);
        if (notify) moderator.sendMessage(color("&aСлежка прекращена."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player quitter = event.getPlayer();
        stopFollowing(quitter, false);
        for (Map.Entry<UUID, FollowSession> entry : new ArrayList<>(following.entrySet())) {
            Player moderator = Bukkit.getPlayer(entry.getKey());
            if (moderator != null && moderator.getSpectatorTarget() != null
                    && moderator.getSpectatorTarget().getUniqueId().equals(quitter.getUniqueId())) {
                stopFollowing(moderator, true);
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        Player attacker = getAttacker(event.getDamager());
        if (attacker == null || !(event.getEntity() instanceof Player victim)) return;
        if (getConfig().getBoolean("checks.reach.enabled", true)) {
            // Measure to the nearest point of the target hitbox, not its center.
            Location eye = attacker.getEyeLocation();
            BoundingBox box = victim.getBoundingBox();
            double x = clamp(eye.getX(), box.getMinX(), box.getMaxX());
            double y = clamp(eye.getY(), box.getMinY(), box.getMaxY());
            double z = clamp(eye.getZ(), box.getMinZ(), box.getMaxZ());
            double distance = eye.distance(new Location(victim.getWorld(), x, y, z));
            int ping = Math.max(0, attacker.getPing());
            double pingAllowance = Math.min(0.65, ping / 250.0);
            double limit = getConfig().getDouble("checks.reach.base-distance", 3.15) + pingAllowance;
            if (distance > limit && distance < 6.0) {
                flag(attacker, "Reach", String.format(Locale.US,
                        "расстояние до хитбокса %.2f; допустимый порог с учётом ping: %.2f; ping %d ms",
                        distance, limit, ping));
            }
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private Player getAttacker(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player) return player;
        return null;
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (!getConfig().getBoolean("checks.movement.enabled", true)) return;
        Player player = event.getPlayer();
        if (player.isInsideVehicle() || player.isFlying() || player.isGliding()
                || player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;
        if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()) return;
        if (player.hasPotionEffect(PotionEffectType.SPEED)) return;
        double dx = event.getTo().getX() - event.getFrom().getX();
        double dz = event.getTo().getZ() - event.getFrom().getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double limit = getConfig().getDouble("checks.movement.max-horizontal-blocks-per-tick", 1.25);
        if (horizontal > limit) {
            flag(player, "Movement", String.format(Locale.US, "аномальное горизонтальное перемещение %.2f блока за тик", horizontal));
        }
    }

    private void flag(Player player, String reason, String detail) {
        flag(player.getUniqueId(), player.getName(), reason, detail);
    }

    private void flag(UUID playerId, String playerName, String reason, String detail) {
        long now = System.currentTimeMillis();
        long cooldown = getConfig().getLong("alerts.minimum-alert-interval-seconds", 4) * 1000L;
        Long previous = lastAlert.get(playerId);
        if (previous != null && now - previous < cooldown) return;
        lastAlert.put(playerId, now);

        AlertCase alert = cases.computeIfAbsent(playerId,
                id -> new AlertCase(id, playerName, reason, now));
        alert.playerName = playerName;
        alert.reason = reason;
        alert.detail = detail;
        alert.count++;
        alert.lastAlert = now;

        saveCases();
        if (alertsEnabled && getConfig().getBoolean("alerts.notify-staff", true)) {
            String message = color("&8[&cXakaAC&8] &f" + playerName
                    + " &7подозрение: &c" + reason + " &8(" + alert.count + ")");
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("xakaac.mod")) staff.sendMessage(message);
            }
        }
    }

    private void loadCases() {
        casesFile = new File(getDataFolder(), "cases.yml");
        if (!casesFile.exists()) return;
        casesData = YamlConfiguration.loadConfiguration(casesFile);
        for (String key : casesData.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                String name = casesData.getString(key + ".name", "Unknown");
                String reason = casesData.getString(key + ".reason", "Unknown");
                AlertCase alert = new AlertCase(id, name, reason,
                        casesData.getLong(key + ".last-alert", System.currentTimeMillis()));
                alert.detail = casesData.getString(key + ".detail", "");
                alert.count = casesData.getInt(key + ".count", 1);
                cases.put(id, alert);
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Skipping invalid case UUID in cases.yml: " + key);
            }
        }
    }

    private void saveCases() {
        if (casesFile == null) return;
        if (casesData == null) casesData = new YamlConfiguration();
        casesData = new YamlConfiguration();
        for (AlertCase alert : cases.values()) {
            String key = alert.playerId.toString();
            casesData.set(key + ".name", alert.playerName);
            casesData.set(key + ".reason", alert.reason);
            casesData.set(key + ".detail", alert.detail);
            casesData.set(key + ".count", alert.count);
            casesData.set(key + ".last-alert", alert.lastAlert);
        }
        try {
            casesData.save(casesFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save cases.yml: " + ex.getMessage());
        }
    }

    private static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private static final class AlertCase {
        final UUID playerId;
        String playerName;
        String reason;
        String detail;
        int count;
        long lastAlert;
        AlertCase(UUID playerId, String playerName, String reason, long now) {
            this.playerId = playerId;
            this.playerName = playerName;
            this.reason = reason;
            this.lastAlert = now;
        }
    }

    private record FollowSession(GameMode gameMode, Location location) {}

    private static final class ListHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class CaseHolder implements InventoryHolder {
        final UUID targetId;
        CaseHolder(UUID targetId) { this.targetId = targetId; }
        @Override public Inventory getInventory() { return null; }
    }
}