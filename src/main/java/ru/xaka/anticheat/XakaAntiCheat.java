package ru.xaka.anticheat;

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
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.Vector;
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
    private final Map<UUID, Integer> followTasks = new HashMap<>();
    private final Map<UUID, Long> lastSwingTimes = new HashMap<>();
    private final Map<UUID, Integer> triggerBotCounts = new HashMap<>();
    private final Map<UUID, Long> lastAlert = new HashMap<>();
    private final Map<UUID, CombatSample> combatSamples = new HashMap<>();
    private final Map<UUID, MoveSample> moveSamples = new HashMap<>();
    private final Map<UUID, Deque<Long>> swingSamples = new HashMap<>();
    private final Map<UUID, RotationSample> rotationSamples = new HashMap<>();
    private final Map<UUID, Integer> aimSnapCounts = new HashMap<>();
    private final Map<UUID, Long> recentPlayerHits = new HashMap<>();
    private final Map<UUID, CheckSession> activeChecks = new HashMap<>();
    private final Map<UUID, Boolean> previousInvulnerable = new HashMap<>();
    private final Map<UUID, Integer> lowKnockbackResponses = new HashMap<>();
    private NamespacedKey caseKey;
    private NamespacedKey actionKey;
    private boolean alertsEnabled = true;
    private File casesFile;
    private YamlConfiguration casesData;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadCases();
        caseKey = new NamespacedKey(this, "case_uuid");
        actionKey = new NamespacedKey(this, "action");
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("Built-in Xaka detection engine enabled: combat, movement and moderation heuristics. No external anticheat required.");
        getLogger().info("XakaAntiCheat enabled. No automatic bans or punishments.");
    }

    @Override
    public void onDisable() {
        saveCases();
        for (UUID moderator : new ArrayList<>(following.keySet())) stopFollowing(Bukkit.getPlayer(moderator), false);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (command.getName().equalsIgnoreCase("checkspawn")) {
            if (!(sender instanceof Player moderator)) {
                sender.sendMessage("Эту команду можно использовать только в игре.");
                return true;
            }
            if (!moderator.hasPermission("xakaac.mod")) {
                moderator.sendMessage(color("&cНедостаточно прав."));
                return true;
            }
            getConfig().set("check-spawn", moderator.getLocation());
            saveConfig();
            moderator.sendMessage(color("&aТочка проверки сохранена на вашей текущей позиции."));
            return true;
        }

        if (command.getName().equalsIgnoreCase("check")) {
            if (!(sender instanceof Player moderator)) {
                sender.sendMessage("Эту команду можно использовать только в игре.");
                return true;
            }
            if (!moderator.hasPermission("xakaac.mod")) {
                moderator.sendMessage(color("&cНедостаточно прав."));
                return true;
            }
            if (args.length != 1) {
                moderator.sendMessage(color("&eИспользование: /check <ник>"));
                return true;
            }
            Location spawn = getConfig().getLocation("check-spawn");
            if (spawn == null || spawn.getWorld() == null) {
                moderator.sendMessage(color("&cТочка не установлена. Сначала используйте /checkspawn."));
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                moderator.sendMessage(color("&cИгрок не найден или не в сети."));
                return true;
            }
            if (target.getUniqueId().equals(moderator.getUniqueId())) {
                moderator.sendMessage(color("&cНельзя вызвать на проверку самого себя."));
                return true;
            }
            if (activeChecks.containsKey(target.getUniqueId())) {
                moderator.sendMessage(color("&cЭтот игрок уже проходит проверку."));
                return true;
            }
            String code = String.format(Locale.ROOT, "%06d", new java.security.SecureRandom().nextInt(1_000_000));
            activeChecks.put(target.getUniqueId(), new CheckSession(moderator.getUniqueId(),
                    moderator.getName(), target.getLocation().clone(), code));
            previousInvulnerable.put(target.getUniqueId(), target.isInvulnerable());
            target.setInvulnerable(true);
            target.closeInventory();
            target.teleport(spawn);
            target.sendTitle(color("&cПРОВЕРКА"), color("&fМодератор: &e" + moderator.getName()), 10, 100, 20);
            target.sendMessage(color("&8&m--------------------------------"));
            target.sendMessage(color("&cВы вызваны на проверку читов."));
            target.sendMessage(color("&7Модератор: &f" + moderator.getName()));
            target.sendMessage(color("&eКод проверки: &6" + code));
            target.sendMessage(color("&7Отправьте модератору этот код личным сообщением:"));
            target.sendMessage(color("&f/msg " + moderator.getName() + " " + code));
            target.sendMessage(color("&cНе сообщайте пароли и коды удалённого доступа к устройству."));
            target.sendMessage(color("&8&m--------------------------------"));
            moderator.sendMessage(color("&aИгрок &f" + target.getName() + " &aвызван на проверку. Код: &e" + code));
            return true;
        }

        if (command.getName().equalsIgnoreCase("uncheck")) {
            if (!(sender instanceof Player moderator)) {
                sender.sendMessage("Эту команду можно использовать только в игре.");
                return true;
            }
            if (!moderator.hasPermission("xakaac.mod")) {
                moderator.sendMessage(color("&cНедостаточно прав."));
                return true;
            }
            if (args.length != 1) {
                moderator.sendMessage(color("&eИспользование: /uncheck <ник>"));
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                moderator.sendMessage(color("&cИгрок не найден или не в сети."));
                return true;
            }
            CheckSession session = activeChecks.get(target.getUniqueId());
            if (session == null) {
                moderator.sendMessage(color("&cЭтот игрок сейчас не проходит проверку."));
                return true;
            }
            if (!session.moderatorId.equals(moderator.getUniqueId()) && !moderator.hasPermission("xakaac.admin")) {
                moderator.sendMessage(color("&cЗавершить проверку может вызвавший модератор или администратор."));
                return true;
            }
            activeChecks.remove(target.getUniqueId());
            target.setInvulnerable(previousInvulnerable.getOrDefault(target.getUniqueId(), false));
            previousInvulnerable.remove(target.getUniqueId());
            if (session.returnLocation.getWorld() != null) target.teleport(session.returnLocation);
            target.sendTitle(color("&aПРОВЕРКА ЗАВЕРШЕНА"), color("&fВы можете продолжить игру."), 10, 60, 20);
            target.sendMessage(color("&aПроверка завершена. Вы возвращены на прежнее место."));
            moderator.sendMessage(color("&aПроверка игрока &f" + target.getName() + " &aзавершена."));
            return true;
        }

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
                new FollowSession(moderator.getGameMode(), moderator.getLocation().clone(), targetId));
        moderator.closeInventory();
        moderator.setGameMode(GameMode.SPECTATOR);
        moderator.setSpectatorTarget(null);
        updateSpectatorCamera(moderator, target);
        int taskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, () -> {
            Player staff = Bukkit.getPlayer(moderator.getUniqueId());
            Player suspect = Bukkit.getPlayer(targetId);
            if (staff == null || suspect == null || !staff.isOnline() || !suspect.isOnline()) {
                if (staff != null) stopFollowing(staff, true);
                return;
            }
            updateSpectatorCamera(staff, suspect);
        }, 1L, 1L);
        followTasks.put(moderator.getUniqueId(), taskId);
        moderator.sendMessage(color("&aСлежка за &f" + target.getName()
                + "&a начата: камера находится рядом и немного позади игрока. &e/ac stop &a— выйти."));
    }

    private void updateSpectatorCamera(Player moderator, Player target) {
        Location targetLocation = target.getLocation();
        Vector behind = targetLocation.getDirection().setY(0).normalize().multiply(-2.6);
        if (behind.lengthSquared() < 0.001) behind = new Vector(0, 0, -2.6);
        Location camera = targetLocation.clone().add(behind).add(0, 1.25, 0);
        camera.setDirection(target.getEyeLocation().toVector().subtract(camera.toVector()));
        moderator.teleport(camera);
    }

    private void stopFollowing(Player moderator, boolean notify) {
        if (moderator == null) return;
        Integer taskId = followTasks.remove(moderator.getUniqueId());
        if (taskId != null) Bukkit.getScheduler().cancelTask(taskId);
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
        activeChecks.remove(quitter.getUniqueId());
        previousInvulnerable.remove(quitter.getUniqueId());
        combatSamples.remove(quitter.getUniqueId());
        moveSamples.remove(quitter.getUniqueId());
        swingSamples.remove(quitter.getUniqueId());
        rotationSamples.remove(quitter.getUniqueId());
        aimSnapCounts.remove(quitter.getUniqueId());
        recentPlayerHits.remove(quitter.getUniqueId());
        lowKnockbackResponses.remove(quitter.getUniqueId());
        lastAlert.remove(quitter.getUniqueId());
        lastSwingTimes.remove(quitter.getUniqueId());
        triggerBotCounts.remove(quitter.getUniqueId());
        for (Map.Entry<UUID, FollowSession> entry : new ArrayList<>(following.entrySet())) {
            Player moderator = Bukkit.getPlayer(entry.getKey());
            if (moderator != null && entry.getValue().targetId.equals(quitter.getUniqueId())) {
                stopFollowing(moderator, true);
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        Player attacker = getAttacker(event.getDamager());
        if (attacker != null && activeChecks.containsKey(attacker.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (attacker == null || !(event.getEntity() instanceof Player victim)) return;

        // Server-side mitigation: cancel only clearly implausible melee hits.
        // The server cannot switch off a client's cheat software; it can reject invalid actions.
        if (getConfig().getBoolean("enforcement.cancel-extreme-attacks", true)) {
            Location eye = attacker.getEyeLocation();
            BoundingBox box = victim.getBoundingBox();
            double hitX = clamp(eye.getX(), box.getMinX(), box.getMaxX());
            double hitY = clamp(eye.getY(), box.getMinY(), box.getMaxY());
            double hitZ = clamp(eye.getZ(), box.getMinZ(), box.getMaxZ());
            Vector nearestHitboxPoint = new Vector(hitX, hitY, hitZ);
            Vector toHitbox = nearestHitboxPoint.clone().subtract(eye.toVector());
            double angle = toHitbox.lengthSquared() < 0.0001 ? 0.0
                    : Math.toDegrees(eye.getDirection().angle(toHitbox));
            int ping = Math.max(0, attacker.getPing());
            double pingAllowance = Math.min(0.65, ping / 250.0);
            double distance = eye.toVector().distance(nearestHitboxPoint);
            double cancelReach = getConfig().getDouble("enforcement.cancel-reach", 4.10) + pingAllowance;
            double cancelAngle = getConfig().getDouble("enforcement.cancel-hitbox-angle", 120.0);

            if (angle > cancelAngle) {
                event.setCancelled(true);
                flag(attacker, "Hitbox/BackHit",
                        String.format(Locale.US, "атака вне направления взгляда: %.1f° (порог %.1f°)",
                                angle, cancelAngle));
                return;
            }
            if (distance > cancelReach) {
                event.setCancelled(true);
                flag(attacker, "Reach/Cancel",
                        String.format(Locale.US, "сервер отменил удар: %.2f блока до хитбокса (лимит %.2f, ping %d ms)",
                                distance, cancelReach, ping));
                return;
            }
        }

        long now = System.currentTimeMillis();
        Long swingAt = lastSwingTimes.remove(attacker.getUniqueId());
        if (getConfig().getBoolean("checks.combat.triggerbot.enabled", true) && swingAt != null) {
            long latency = now - swingAt;
            if (latency >= 0 && latency <= getConfig().getLong("checks.combat.triggerbot.maximum-swing-hit-ms", 90L)) {
                Location eye = attacker.getEyeLocation();
                Vector toVictim = victim.getBoundingBox().getCenter().subtract(eye.toVector());
                double angle = toVictim.lengthSquared() < 0.0001 ? 180.0
                        : Math.toDegrees(eye.getDirection().angle(toVictim));
                if (angle <= getConfig().getDouble("checks.combat.triggerbot.maximum-target-angle-degrees", 4.0)) {
                    int count = triggerBotCounts.merge(attacker.getUniqueId(), 1, Integer::sum);
                    int required = getConfig().getInt("checks.combat.triggerbot.required-fast-hits", 6);
                    if (count >= required) {
                        flag(attacker, "TriggerBot", "повторяющиеся удары через " + latency
                                + " ms после взмаха; угол до цели " + String.format(Locale.US, "%.2f°", angle));
                        triggerBotCounts.put(attacker.getUniqueId(), 0);
                    }
                } else {
                    triggerBotCounts.compute(attacker.getUniqueId(), (id, count) -> count == null ? 0 : Math.max(0, count - 1));
                }
            } else {
                triggerBotCounts.compute(attacker.getUniqueId(), (id, count) -> count == null ? 0 : Math.max(0, count - 1));
            }
        }
        CombatSample previous = combatSamples.get(attacker.getUniqueId());
        if (getConfig().getBoolean("checks.combat.rapid-hits.enabled", false)) {
            long minInterval = getConfig().getLong("checks.combat.rapid-hits.minimum-interval-ms", 85L);
            if (previous != null && now - previous.lastHit < minInterval) {
                flag(attacker, "RapidHits", "интервал между ударами " + (now - previous.lastHit) + " ms");
            }
        }
        if (getConfig().getBoolean("checks.combat.multi-target.enabled", false)) {
            long window = getConfig().getLong("checks.combat.multi-target.window-ms", 450L);
            if (previous != null && now - previous.lastHit <= window
                    && !previous.lastTarget.equals(victim.getUniqueId())) {
                flag(attacker, "MultiTarget", "быстрое переключение между целями в бою");
            }
        }
        combatSamples.put(attacker.getUniqueId(), new CombatSample(now, victim.getUniqueId()));
        recentPlayerHits.put(victim.getUniqueId(), now);

        // Conservative KillAura signal: flag only hits where the target is far outside
        // the attacker's visible direction. This is a review signal, not proof of cheating.
        if (getConfig().getBoolean("checks.combat.killaura.enabled", true)) {
            Location eye = attacker.getEyeLocation();
            BoundingBox targetBox = victim.getBoundingBox();
            double targetX = (targetBox.getMinX() + targetBox.getMaxX()) / 2.0;
            double targetY = (targetBox.getMinY() + targetBox.getMaxY()) / 2.0;
            double targetZ = (targetBox.getMinZ() + targetBox.getMaxZ()) / 2.0;
            org.bukkit.util.Vector toTarget = new org.bukkit.util.Vector(
                    targetX - eye.getX(), targetY - eye.getY(), targetZ - eye.getZ());
            if (toTarget.lengthSquared() > 0.0001) {
                double angle = Math.toDegrees(eye.getDirection().angle(toTarget));
                double maxAngle = getConfig().getDouble("checks.combat.killaura.max-view-angle-degrees", 82.0);
                if (angle > maxAngle) {
                    flag(attacker, "KillAura",
                            String.format(Locale.US, "цель находилась под углом %.1f° от направления взгляда (порог %.1f°)",
                                    angle, maxAngle));
                }
            }
        }

        // Repeated fast camera snaps ending on the attacked target are a review signal.
        if (getConfig().getBoolean("checks.combat.aimbot.enabled", true)) {
            RotationSample rotation = rotationSamples.get(attacker.getUniqueId());
            if (rotation != null && now - rotation.time <= 180L) {
                Location eye = attacker.getEyeLocation();
                Vector toTarget = victim.getBoundingBox().getCenter().subtract(eye.toVector());
                if (toTarget.lengthSquared() > 0.0001) {
                    double aimAngle = Math.toDegrees(eye.getDirection().angle(toTarget));
                    double snap = Math.hypot(rotation.yawDelta, rotation.pitchDelta);
                    if (snap >= getConfig().getDouble("checks.combat.aimbot.minimum-snap-degrees", 35.0)
                            && aimAngle <= getConfig().getDouble("checks.combat.aimbot.maximum-target-angle-degrees", 2.5)) {
                        int count = aimSnapCounts.merge(attacker.getUniqueId(), 1, Integer::sum);
                        if (count >= getConfig().getInt("checks.combat.aimbot.required-snaps", 3)) {
                            flag(attacker, "Aimbot", "повторные резкие доводки при атаке; угол до цели "
                                    + String.format(Locale.US, "%.2f°", aimAngle));
                            aimSnapCounts.put(attacker.getUniqueId(), 0);
                        }
                    } else {
                        aimSnapCounts.compute(attacker.getUniqueId(),
                                (id, count) -> count == null ? 0 : Math.max(0, count - 1));
                    }
                }
            }
        }

        if (getConfig().getBoolean("checks.reach.enabled", true)) {
            // Built-in conservative reach heuristic: measure to the nearest point of the target hitbox.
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


    @EventHandler
    public void onArmSwing(PlayerAnimationEvent event) {
        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        lastSwingTimes.put(player.getUniqueId(), now);
        if (!getConfig().getBoolean("checks.autoclicker.enabled", true)) return;
        Deque<Long> swings = swingSamples.computeIfAbsent(player.getUniqueId(), id -> new ArrayDeque<>());
        swings.addLast(now);
        while (swings.size() > 25) swings.removeFirst();
        if (swings.size() < 20) return;
        long[] intervals = new long[swings.size() - 1];
        Long previous = null;
        int index = 0;
        for (Long timestamp : swings) {
            if (previous != null) intervals[index++] = timestamp - previous;
            previous = timestamp;
        }
        double mean = Arrays.stream(intervals).average().orElse(0.0);
        if (mean < 1.0) return;
        double variance = 0.0;
        for (long interval : intervals) variance += Math.pow(interval - mean, 2);
        double deviation = Math.sqrt(variance / intervals.length);
        double cps = 1000.0 / mean;
        double coefficient = deviation / mean;
        if (cps >= getConfig().getDouble("checks.autoclicker.minimum-cps", 8.0)
                && cps <= getConfig().getDouble("checks.autoclicker.maximum-cps", 18.0)
                && coefficient <= getConfig().getDouble("checks.autoclicker.maximum-interval-variation", 0.035)) {
            flag(player, "AutoClicker", String.format(Locale.US,
                    "ровный интервал взмахов: %.1f CPS, вариация %.3f", cps, coefficient));
        }
    }

    @EventHandler
    public void onVelocity(PlayerVelocityEvent event) {
        Player player = event.getPlayer();
        Long hitTime = recentPlayerHits.get(player.getUniqueId());
        if (!getConfig().getBoolean("checks.combat.knockback.enabled", true)
                || hitTime == null || System.currentTimeMillis() - hitTime > 350L) return;
        Vector expected = event.getVelocity().clone();
        double horizontalSpeed = Math.sqrt(expected.getX() * expected.getX() + expected.getZ() * expected.getZ());
        if (horizontalSpeed < getConfig().getDouble("checks.combat.knockback.minimum-horizontal-velocity", 0.18)) return;
        Location start = player.getLocation().clone();
        UUID id = player.getUniqueId();
        long sampledHit = hitTime;
        Bukkit.getScheduler().runTaskLater(this, () -> {
            Player online = Bukkit.getPlayer(id);
            if (online == null || !online.isOnline() || !Objects.equals(recentPlayerHits.get(id), sampledHit)
                    || !online.getWorld().equals(start.getWorld()) || online.isInsideVehicle()
                    || online.isGliding() || online.isFlying() || online.isSwimming()
                    || online.getGameMode() == GameMode.CREATIVE || online.getGameMode() == GameMode.SPECTATOR) return;
            Vector direction = new Vector(expected.getX(), 0, expected.getZ()).normalize();
            Vector displacement = online.getLocation().toVector().subtract(start.toVector());
            double response = displacement.getX() * direction.getX() + displacement.getZ() * direction.getZ();
            if (response < getConfig().getDouble("checks.combat.knockback.minimum-response-blocks", 0.12)) {
                int count = lowKnockbackResponses.merge(id, 1, Integer::sum);
                if (count >= getConfig().getInt("checks.combat.knockback.required-low-responses", 2)) {
                    flag(online, "AntiKnockback", String.format(Locale.US,
                            "слабая реакция на отбрасывание: %.3f блока по направлению импульса", response));
                    lowKnockbackResponses.put(id, 0);
                }
            } else {
                lowKnockbackResponses.put(id, 0);
            }
        }, 6L);
    }

    private static float normalizeAngle(float angle) {
        angle %= 360.0f;
        if (angle >= 180.0f) angle -= 360.0f;
        if (angle < -180.0f) angle += 360.0f;
        return angle;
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
    public void onCheckCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        CheckSession session = activeChecks.get(player.getUniqueId());
        if (session == null) return;
        String[] parts = event.getMessage().trim().split("\\s+");
        String commandName = parts[0].substring(1);
        if (commandName.contains(":")) commandName = commandName.substring(commandName.indexOf(':') + 1);
        if (!commandName.equalsIgnoreCase("msg") || parts.length != 3
                || !parts[1].equalsIgnoreCase(session.moderatorName)
                || !parts[2].equals(session.code)) {
            event.setCancelled(true);
            player.sendMessage(color("&cВо время проверки разрешено только: &f/msg "
                    + session.moderatorName + " " + session.code));
            return;
        }
        event.setCancelled(true);
        Player moderator = Bukkit.getPlayer(session.moderatorId);
        if (moderator != null) moderator.sendMessage(color("&a[ПРОВЕРКА] &f" + player.getName()
                + " &7подтвердил код: &e" + session.code));
        player.sendMessage(color("&aКод отправлен модератору. Ожидайте завершения проверки."));
    }

    @EventHandler
    public void onCheckChat(AsyncPlayerChatEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckMove(PlayerMoveEvent event) {
        if (!activeChecks.containsKey(event.getPlayer().getUniqueId()) || event.getTo() == null) return;
        if (event.getFrom().getX() != event.getTo().getX()
                || event.getFrom().getY() != event.getTo().getY()
                || event.getFrom().getZ() != event.getTo().getZ()) {
            Location locked = event.getFrom().clone();
            locked.setYaw(event.getTo().getYaw());
            locked.setPitch(event.getTo().getPitch());
            event.setTo(locked);
        }
    }

    @EventHandler
    public void onCheckBreak(BlockBreakEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckPlace(BlockPlaceEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckInteract(PlayerInteractEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckInteractEntity(PlayerInteractEntityEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckDrop(PlayerDropItemEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && activeChecks.containsKey(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && activeChecks.containsKey(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && activeChecks.containsKey(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && activeChecks.containsKey(player.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckSwapHands(PlayerSwapHandItemsEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onCheckHotbar(PlayerItemHeldEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (event.getTo() != null) {
            float yawDelta = Math.abs(normalizeAngle(event.getTo().getYaw() - event.getFrom().getYaw()));
            float pitchDelta = Math.abs(event.getTo().getPitch() - event.getFrom().getPitch());
            if (yawDelta > 0.01f || pitchDelta > 0.01f) {
                rotationSamples.put(player.getUniqueId(), new RotationSample(System.currentTimeMillis(), yawDelta, pitchDelta));
            }
        }
        if (!getConfig().getBoolean("checks.movement.enabled", true)) return;
        if (player.isInsideVehicle() || player.isFlying() || player.isGliding()
                || player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;
        if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()) return;
        if (player.hasPotionEffect(PotionEffectType.SPEED)) return;
        long now = System.currentTimeMillis();
        double dx = event.getTo().getX() - event.getFrom().getX();
        double dz = event.getTo().getZ() - event.getFrom().getZ();
        double dy = event.getTo().getY() - event.getFrom().getY();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        MoveSample previous = moveSamples.get(player.getUniqueId());
        if (getConfig().getBoolean("checks.movement.speed.enabled", false)
                && horizontal > getConfig().getDouble("checks.movement.speed.max-blocks-per-event", 1.15)
                && !player.hasPotionEffect(PotionEffectType.SPEED)) {
            flag(player, "Speed", String.format(Locale.US,
                    "перемещение %.2f блока за событие движения", horizontal));
        }
        if (getConfig().getBoolean("checks.movement.fly.enabled", false)
                && previous != null && now - previous.time < 2500L
                && Math.abs(dy) < 0.015 && horizontal < 0.08
                && !player.isOnGround() && player.getFallDistance() < 0.1f
                && !player.hasPotionEffect(PotionEffectType.LEVITATION)
                && !player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            if (previous.hoverTicks >= getConfig().getInt("checks.movement.fly.hover-events", 18)) {
                flag(player, "Fly", "длительное зависание в воздухе без штатного полёта");
            }
            moveSamples.put(player.getUniqueId(), new MoveSample(now, previous.hoverTicks + 1));
        } else {
            moveSamples.put(player.getUniqueId(), new MoveSample(now, 0));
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

    private record FollowSession(GameMode gameMode, Location location, UUID targetId) {}
    private record CheckSession(UUID moderatorId, String moderatorName, Location returnLocation, String code) {}
    private record CombatSample(long lastHit, UUID lastTarget) {}
    private record MoveSample(long time, int hoverTicks) {}
    private record RotationSample(long time, float yawDelta, float pitchDelta) {}

    private static final class ListHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class CaseHolder implements InventoryHolder {
        final UUID targetId;
        CaseHolder(UUID targetId) { this.targetId = targetId; }
        @Override public Inventory getInventory() { return null; }
    }
}