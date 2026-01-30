package com.advance.clans;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

public class AdvanceClans extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private Connection connection;
    private final Map<UUID, String> playerClans = new HashMap<>();
    private final Map<UUID, String> invites = new HashMap<>();
    private final Map<UUID, Boolean> clanChat = new HashMap<>();
    private final Map<String, Boolean> friendlyFire = new HashMap<>();
    private final Map<String, Boolean> allyFriendlyFire = new HashMap<>();
    private final Map<String, Set<String>> clanAllies = new HashMap<>();
    private FileConfiguration messages;
    private FileConfiguration guiConfig;
    private FileConfiguration settingsGuiConfig;

    private final Map<String, String> colorMap = new LinkedHashMap<>() {{
        put("white", "&f"); put("gray", "&7"); put("dark_gray", "&8"); put("black", "&0");
        put("brown", "&6"); put("red", "&c"); put("orange", "&6"); put("yellow", "&e");
        put("lime", "&a"); put("green", "&2"); put("cyan", "&3"); put("light_blue", "&b");
        put("blue", "&1"); put("purple", "&5"); put("magenta", "&d"); put("pink", "&d");
    }};

    private final Map<String, Set<String>> pendingAllies = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadMessages();
        loadGuiConfig();
        loadSettingsGuiConfig();
        setupDatabase();
        loadCache();
        getCommand("clan").setExecutor(this);
        getCommand("clan").setTabCompleter(this);
        getCommand("forceclan").setExecutor(this);
        getCommand("forceclan").setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);

        int clanCount = 0;
        try (ResultSet rs = connection.createStatement().executeQuery("SELECT COUNT(*) FROM clans")) {
            if (rs.next()) clanCount = rs.getInt(1);
        } catch (SQLException e) { e.printStackTrace(); }
        getLogger().info("Total clans loaded: " + clanCount);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new ClanExpansion(this).register();
        }
    }

    private void loadSettingsGuiConfig() {
        File settingsGuiFile = new File(getDataFolder(), "settingsgui.yml");
        if (!settingsGuiFile.exists()) saveResource("settingsgui.yml", false);
        settingsGuiConfig = YamlConfiguration.loadConfiguration(settingsGuiFile);
    }

    private void loadMessages() {
        File msgFile = new File(getDataFolder(), "msg.yml");
        if (!msgFile.exists()) saveResource("msg.yml", false);
        messages = YamlConfiguration.loadConfiguration(msgFile);
    }

    private void loadGuiConfig() {
        File guiFile = new File(getDataFolder(), "gui.yml");
        if (!guiFile.exists()) saveResource("gui.yml", false);
        guiConfig = YamlConfiguration.loadConfiguration(guiFile);
    }

    public String getMsg(String path) {
        String msg = messages.getString(path, path);
        return ChatColor.translateAlternateColorCodes('&', msg);
    }

    private void setupDatabase() {
        try {
            File dbFile = new File(getDataFolder(), "clans.db");
            if (!dbFile.exists()) {
                getDataFolder().mkdirs();
                dbFile.createNewFile();
            }
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            Statement stmt = connection.createStatement();
            stmt.execute("PRAGMA journal_mode=WAL;");
            stmt.execute("PRAGMA synchronous=NORMAL;");
            stmt.execute("CREATE TABLE IF NOT EXISTS clans (name TEXT PRIMARY KEY, leader TEXT, points INTEGER, color TEXT, badge TEXT, home TEXT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, ff INTEGER DEFAULT 0, ally_ff INTEGER DEFAULT 0)");
            stmt.execute("CREATE TABLE IF NOT EXISTS members (uuid TEXT PRIMARY KEY, clan TEXT, role TEXT DEFAULT 'MEMBER', last_name TEXT)");
            stmt.execute("CREATE TABLE IF NOT EXISTS allies (clan1 TEXT, clan2 TEXT, PRIMARY KEY (clan1, clan2))");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_members_clan ON members(clan)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_clans_points ON clans(points DESC)");
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void loadCache() {
        try {
            playerClans.clear();
            clanAllies.clear();
            friendlyFire.clear();
            allyFriendlyFire.clear();
            
            ResultSet rs = connection.createStatement().executeQuery("SELECT * FROM members");
            while (rs.next()) playerClans.put(UUID.fromString(rs.getString("uuid")), rs.getString("clan"));
            
            rs = connection.createStatement().executeQuery("SELECT name, ff, ally_ff FROM clans");
            while (rs.next()) {
                String name = rs.getString("name");
                friendlyFire.put(name, rs.getInt("ff") == 1);
                allyFriendlyFire.put(name, rs.getInt("ally_ff") == 1);
            }

            rs = connection.createStatement().executeQuery("SELECT * FROM allies");
            while (rs.next()) {
                String c1 = rs.getString("clan1");
                String c2 = rs.getString("clan2");
                clanAllies.computeIfAbsent(c1, k -> new HashSet<>()).add(c2);
                clanAllies.computeIfAbsent(c2, k -> new HashSet<>()).add(c1);
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    public String getClan(UUID uuid) { return playerClans.get(uuid); }

    public String getClanPoints(String clan) {
        if (clan == null) return "0";
        try (PreparedStatement ps = connection.prepareStatement("SELECT points FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return String.valueOf(rs.getInt("points"));
        } catch (SQLException e) { e.printStackTrace(); }
        return "0";
    }

    public String getClanColor(String clan) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT color FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return rs.getString("color") != null ? rs.getString("color") : "&f";
        } catch (SQLException e) { e.printStackTrace(); }
        return "&f";
    }

    public List<String[]> getTopClans(int limit) {
        List<String[]> top = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT name, leader, points FROM clans ORDER BY points DESC LIMIT ?")) {
            ps.setInt(1, limit);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                top.add(new String[]{rs.getString("name"), rs.getString("leader"), String.valueOf(rs.getInt("points"))});
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return top;
    }

    private final Map<UUID, String> allyRequests = new HashMap<>();

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("forceclan")) {
            return handleForceClanCommand(sender, args);
        }
        
        if (!(sender instanceof Player player)) return true;
        if (args.length == 0) {
            openMainMenu(player);
            return true;
        }

        String sub = args[0].toLowerCase();
        UUID uuid = player.getUniqueId();
        String clan = playerClans.get(uuid);

        if (!player.hasPermission(getConfig().getString("permissions." + sub, "clans.use"))) {
            player.sendMessage(getMsg("prefix") + getMsg("no-permission"));
            return true;
        }

        switch (sub) {
            case "create" -> {
                if (args.length < 2) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan create <name>"); return true; }
                if (clan != null) { player.sendMessage(getMsg("prefix") + getMsg("already-in-clan")); return true; }
                createClan(args[1], player);
            }
            case "disband" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Only the leader can disband the clan."); return true; }
                disbandClan(clan, player);
            }
            case "invite" -> {
                if (args.length < 2) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan invite <player>"); return true; }
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan) && !isCoOwner(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Insufficient permissions."); return true; }
                if (isClanMemberFull(clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Your clan is full! (Max: " + getMemberLimit() + " members)"); return true; }
                Player target = Bukkit.getPlayer(args[1]);
                if (target == null) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Player not found."); return true; }
                sendClickableInvite(player, target, clan);
            }
            case "accept" -> {
                String inviteClan = invites.get(uuid);
                if (inviteClan == null) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "No pending invites."); return true; }
                if (clan != null) { player.sendMessage(getMsg("prefix") + getMsg("already-in-clan")); return true; }
                if (isClanMemberFull(inviteClan)) { 
                    player.sendMessage(getMsg("prefix") + ChatColor.RED + "This clan is full! (Max: " + getMemberLimit() + " members)"); 
                    invites.remove(uuid);
                    return true; 
                }
                joinClan(inviteClan, player, "MEMBER");
                invites.remove(uuid);
            }
            case "kick" -> {
                if (args.length < 2) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan kick <player>"); return true; }
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan) && !isCoOwner(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Insufficient permissions."); return true; }
                kickMember(args[1], clan, player);
            }
            case "chat" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                boolean mode = clanChat.getOrDefault(uuid, false);
                clanChat.put(uuid, !mode);
                player.sendMessage(getMsg("prefix") + (mode ? getMsg("clan-chat-off") : getMsg("clan-chat-on")));
            }
            case "sethome" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Only the leader can set home."); return true; }
                setHome(clan, player);
            }
            case "home" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                teleportHome(clan, player);
            }
            case "leave" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Owners cannot leave. Use /clan disband instead."); return true; }
                leaveClan(player, clan);
            }
            case "ally" -> {
                if (args.length < 2) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan ally <add/remove/accept> <clan>"); return true; }
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Only leaders can manage allies."); return true; }
                
                String action = args[1].toLowerCase();
                if (action.equals("add")) {
                    if (args.length < 3) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan ally add <clan>"); return true; }
                    sendAllyRequest(player, clan, args[2]);
                } else if (action.equals("remove")) {
                    if (args.length < 3) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan ally remove <clan>"); return true; }
                    toggleAlly(clan, args[2], player);
                } else if (action.equals("accept")) {
                    acceptAllyRequest(player, clan);
                } else {
                    player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan ally <add/remove/accept> <clan>");
                }
            }
            case "info" -> showInfo(player, clan);
            case "top" -> showTop(player);
            case "point" -> {
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                player.sendMessage(getMsg("prefix") + getMsg("points-updated").replace("%points%", getClanPoints(clan)));
            }
            case "join" -> {
                if (args.length < 2) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan join <name>"); return true; }
                sendJoinRequest(player, args[1]);
            }
            case "cowner" -> {
                if (args.length < 3 || !args[1].equalsIgnoreCase("set")) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan cowner set <player>"); return true; }
                if (clan == null || !isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Only the owner can set co-owners."); return true; }
                setCoOwner(args[2], clan, player);
            }
            case "set" -> {
                if (args.length < 3 || !args[1].equalsIgnoreCase("colour")) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Usage: /clan set colour <name/&code>"); return true; }
                if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return true; }
                if (!isLeader(uuid, clan)) { player.sendMessage(getMsg("prefix") + ChatColor.RED + "Only the leader can change color."); return true; }
                String input = args[2].toLowerCase();
                String code = colorMap.getOrDefault(input, input);
                setClanColor(clan, code, player);
            }
            default -> showHelp(player);
        }
        return true;
    }

    private void sendClickableInvite(Player leader, Player target, String clan) {
        invites.put(target.getUniqueId(), clan);
        leader.sendMessage(getMsg("prefix") + getMsg("invited").replace("%player%", target.getName()));
        
        TextComponent msg = new TextComponent(getMsg("prefix") + ChatColor.GREEN + "You have been invited to join " + ChatColor.AQUA + clan + ChatColor.GREEN + ". ");
        TextComponent accept = new TextComponent(ChatColor.YELLOW + "[CLICK TO ACCEPT]");
        accept.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan accept"));
        msg.addExtra(accept);
        
        target.spigot().sendMessage(msg);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("forceclan")) {
            if (args.length == 1) {
                return Arrays.asList("delete", "remove").stream()
                        .filter(s -> s.startsWith(args[0].toLowerCase()))
                        .collect(Collectors.toList());
            }
            if (args.length == 2) {
                return getAllClanNames().stream()
                        .filter(s -> s.toLowerCase().startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList());
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("remove")) {
                return getClanMemberNames(args[1]).stream()
                        .filter(s -> s.toLowerCase().startsWith(args[2].toLowerCase()))
                        .collect(Collectors.toList());
            }
            return Collections.emptyList();
        }
        
        if (args.length == 1) {
            return Arrays.asList("create", "disband", "invite", "accept", "kick", "chat", "leave", "sethome", "home", "info", "top", "point", "join", "cowner", "set", "ally").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .collect(Collectors.toList());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("ally")) return Arrays.asList("add", "remove", "accept");
        if (args.length == 2 && args[0].equalsIgnoreCase("set")) return Collections.singletonList("colour");
        if (args.length == 2 && args[0].equalsIgnoreCase("cowner")) return Collections.singletonList("set");
        if (args.length == 3 && args[0].equalsIgnoreCase("set") && args[1].equalsIgnoreCase("colour")) {
            return new ArrayList<>(colorMap.keySet());
        }
        return null;
    }

    private void showHelp(Player player) {
        player.sendMessage(ChatColor.AQUA + "--- Advance ClanX Help ---");
        player.sendMessage(ChatColor.YELLOW + "/clan create <name> " + ChatColor.WHITE + "- Create a clan");
        player.sendMessage(ChatColor.YELLOW + "/clan disband " + ChatColor.WHITE + "- Delete your clan");
        player.sendMessage(ChatColor.YELLOW + "/clan invite <player> " + ChatColor.WHITE + "- Invite a player");
        player.sendMessage(ChatColor.YELLOW + "/clan accept " + ChatColor.WHITE + "- Accept an invite");
        player.sendMessage(ChatColor.YELLOW + "/clan kick <player> " + ChatColor.WHITE + "- Remove a member");
        player.sendMessage(ChatColor.YELLOW + "/clan chat " + ChatColor.WHITE + "- Toggle clan chat");
        player.sendMessage(ChatColor.YELLOW + "/clan leave " + ChatColor.WHITE + "- Leave your clan");
        player.sendMessage(ChatColor.YELLOW + "/clan sethome " + ChatColor.WHITE + "- Set clan home");
        player.sendMessage(ChatColor.YELLOW + "/clan home " + ChatColor.WHITE + "- Teleport to clan home");
        player.sendMessage(ChatColor.YELLOW + "/clan ally <add/remove/accept> " + ChatColor.WHITE + "- Manage allies");
        player.sendMessage(ChatColor.YELLOW + "/clan info " + ChatColor.WHITE + "- Clan information");
        player.sendMessage(ChatColor.YELLOW + "/clan top " + ChatColor.WHITE + "- Show leaderboard");
        player.sendMessage(ChatColor.YELLOW + "/clan point " + ChatColor.WHITE + "- Show clan points");
        player.sendMessage(ChatColor.YELLOW + "/clan join <name> " + ChatColor.WHITE + "- Request to join");
        player.sendMessage(ChatColor.YELLOW + "/clan cowner set <player> " + ChatColor.WHITE + "- Set co-owner");
        player.sendMessage(ChatColor.YELLOW + "/clan set colour <name> " + ChatColor.WHITE + "- Set clan color");
    }

    private boolean handleForceClanCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("force.op") && !sender.isOp()) {
            sender.sendMessage(getMsg("prefix") + ChatColor.RED + "You need force.op permission or be a server operator to use this command.");
            return true;
        }

        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Usage: /forceclan <delete/remove> <clanname> [player]");
            return true;
        }

        String action = args[0].toLowerCase();
        String clanName = args[1];

        switch (action) {
            case "delete" -> {
                if (!clanExists(clanName)) {
                    sender.sendMessage(getMsg("prefix") + ChatColor.RED + "Clan '" + clanName + "' does not exist.");
                    return true;
                }
                forceDeleteClan(clanName, sender);
            }
            case "remove" -> {
                if (args.length < 3) {
                    sender.sendMessage(ChatColor.RED + "Usage: /forceclan remove <clanname> <player>");
                    return true;
                }
                if (!clanExists(clanName)) {
                    sender.sendMessage(getMsg("prefix") + ChatColor.RED + "Clan '" + clanName + "' does not exist.");
                    return true;
                }
                String playerName = args[2];
                forceRemoveMember(clanName, playerName, sender);
            }
            default -> sender.sendMessage(ChatColor.RED + "Usage: /forceclan <delete/remove> <clanname> [player]");
        }
        return true;
    }

    private boolean clanExists(String clanName) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT name FROM clans WHERE name = ?")) {
            ps.setString(1, clanName);
            ResultSet rs = ps.executeQuery();
            return rs.next();
        } catch (SQLException e) { e.printStackTrace(); }
        return false;
    }

    private void forceDeleteClan(String clanName, CommandSender sender) {
        try {
            PreparedStatement ps = connection.prepareStatement("DELETE FROM allies WHERE clan1 = ? OR clan2 = ?");
            ps.setString(1, clanName);
            ps.setString(2, clanName);
            ps.executeUpdate();
            
            clanAllies.remove(clanName);
            for (Set<String> allies : clanAllies.values()) {
                allies.remove(clanName);
            }

            PreparedStatement ps2 = connection.prepareStatement("DELETE FROM members WHERE clan = ?");
            ps2.setString(1, clanName);
            ps2.executeUpdate();

            PreparedStatement ps3 = connection.prepareStatement("DELETE FROM clans WHERE name = ?");
            ps3.setString(1, clanName);
            ps3.executeUpdate();

            playerClans.values().removeIf(v -> v.equals(clanName));
            friendlyFire.remove(clanName);
            allyFriendlyFire.remove(clanName);

            sender.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Clan '" + clanName + "' has been force deleted.");
        } catch (SQLException e) {
            sender.sendMessage(getMsg("prefix") + ChatColor.RED + "Error deleting clan: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void forceRemoveMember(String clanName, String playerName, CommandSender sender) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM members WHERE last_name = ? AND clan = ?")) {
            ps.setString(1, playerName);
            ps.setString(2, clanName);
            int updated = ps.executeUpdate();
            
            if (updated > 0) {
                //Admin command: refresh cache
                loadCache();
                sender.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Player '" + playerName + "' has been force removed from clan '" + clanName + "'.");
            } else {
                sender.sendMessage(getMsg("prefix") + ChatColor.RED + "Player '" + playerName + "' is not in clan '" + clanName + "'.");
            }
        } catch (SQLException e) {
            sender.sendMessage(getMsg("prefix") + ChatColor.RED + "Error removing member: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private List<String> getAllClanNames() {
        List<String> clans = new ArrayList<>();
        try (ResultSet rs = connection.createStatement().executeQuery("SELECT name FROM clans")) {
            while (rs.next()) clans.add(rs.getString("name"));
        } catch (SQLException e) { e.printStackTrace(); }
        return clans;
    }

    private List<String> getClanMemberNames(String clanName) {
        List<String> members = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT last_name FROM members WHERE clan = ?")) {
            ps.setString(1, clanName);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String name = rs.getString("last_name");
                if (name != null) members.add(name);
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return members;
    }

    private boolean isLeader(UUID uuid, String clan) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String leader = rs.getString("leader");
                // Check if it's a UUID or name
                if (leader.length() > 16) {
                    return leader.equals(uuid.toString());
                } else {
                    Player p = Bukkit.getPlayer(uuid);
                    return p != null && leader.equalsIgnoreCase(p.getName());
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return false;
    }

    private boolean isCoOwner(UUID uuid, String clan) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT role FROM members WHERE uuid = ? AND clan = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, clan);
            ResultSet rs = ps.executeQuery();
            return rs.next() && rs.getString("role").equalsIgnoreCase("COOWNER");
        } catch (SQLException e) { e.printStackTrace(); }
        return false;
    }

    private int getClanMemberCount(String clan) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) as count FROM members WHERE clan = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return rs.getInt("count");
        } catch (SQLException e) { e.printStackTrace(); }
        return 0;
    }

    private int getClanAllyCount(String clan) {
        Set<String> allies = clanAllies.get(clan);
        return allies != null ? allies.size() : 0;
    }

    private int getMemberLimit() {
        return getConfig().getInt("limits.per_clan_member", 4);
    }

    private int getAllyLimit() {
        return getConfig().getInt("limits.per_clan_ally", 4);
    }

    private boolean isClanMemberFull(String clan) {
        return getClanMemberCount(clan) >= getMemberLimit();
    }

    private boolean isClanAllyFull(String clan) {
        return getClanAllyCount(clan) >= getAllyLimit();
    }

    private void setCoOwner(String name, String clan, Player leader) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            Player target = Bukkit.getPlayer(name);
            UUID targetUUID = target != null ? target.getUniqueId() : Bukkit.getOfflinePlayer(name).getUniqueId();
            try (PreparedStatement ps = connection.prepareStatement("UPDATE members SET role = 'COOWNER' WHERE uuid = ? AND clan = ?")) {
                ps.setString(1, targetUUID.toString());
                ps.setString(2, clan);
                ps.executeUpdate();
                leader.sendMessage(getMsg("prefix") + ChatColor.GREEN + name + " is now a co-owner.");
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void sendJoinRequest(Player player, String clanName) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
            ps.setString(1, clanName);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String leaderName = rs.getString("leader");
                Player leader = Bukkit.getPlayer(leaderName);
                if (leader != null) {
                    leader.sendMessage(getMsg("prefix") + ChatColor.AQUA + player.getName() + ChatColor.GREEN + " wants to join your clan.");
                    
                    TextComponent msg = new TextComponent(getMsg("prefix") + ChatColor.GREEN + "Click to accept: ");
                    TextComponent accept = new TextComponent(ChatColor.YELLOW + "[ACCEPT]");
                    accept.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan invite " + player.getName()));
                    msg.addExtra(accept);
                    leader.spigot().sendMessage(msg);
                }
                player.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Request sent to clan " + clanName);
            } else {
                player.sendMessage(getMsg("prefix") + ChatColor.RED + "Clan not found.");
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void createClan(String name, Player leader) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO clans(name, leader, points) VALUES(?,?,?)")) {
                ps.setString(1, name);
                ps.setString(2, leader.getName());
                ps.setInt(3, 0);
                ps.executeUpdate();
                Bukkit.getScheduler().runTask(this, () -> joinClan(name, leader, "LEADER"));
                leader.sendMessage(getMsg("prefix") + getMsg("clan-created").replace("%name%", name));
            } catch (SQLException e) { 
                leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Name already taken."); 
            }
        });
    }

    private void joinClan(String name, Player player, String role) {
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO members(uuid, clan, role, last_name) VALUES(?,?,?,?)")) {
            ps.setString(1, player.getUniqueId().toString());
            ps.setString(2, name);
            ps.setString(3, role);
            ps.setString(4, player.getName());
            ps.executeUpdate();
            playerClans.put(player.getUniqueId(), name);
            player.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Joined clan " + name);
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void disbandClan(String name, Player leader) {
        try {
            PreparedStatement ps = connection.prepareStatement("DELETE FROM clans WHERE name = ?");
            ps.setString(1, name);
            ps.executeUpdate();
            PreparedStatement ps2 = connection.prepareStatement("DELETE FROM members WHERE clan = ?");
            ps2.setString(1, name);
            ps2.executeUpdate();
            playerClans.values().removeIf(v -> v.equals(name));
            leader.sendMessage(getMsg("prefix") + getMsg("clan-disbanded"));
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void kickMember(String name, String clan, Player leader) {
        Player target = Bukkit.getPlayer(name);
        UUID targetUUID = target != null ? target.getUniqueId() : Bukkit.getOfflinePlayer(name).getUniqueId();
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM members WHERE uuid = ? AND clan = ?")) {
            ps.setString(1, targetUUID.toString());
            ps.setString(2, clan);
            ps.executeUpdate();
            playerClans.remove(targetUUID);
            leader.sendMessage(getMsg("prefix") + getMsg("member-kicked").replace("%player%", name));
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void setHome(String clan, Player leader) {
        String loc = leader.getLocation().getWorld().getName() + "," + leader.getLocation().getX() + "," + leader.getLocation().getY() + "," + leader.getLocation().getZ();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE clans SET home = ? WHERE name = ?")) {
                ps.setString(1, loc);
                ps.setString(2, clan);
                ps.executeUpdate();
                leader.sendMessage(getMsg("prefix") + getMsg("home-set"));
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void teleportHome(String clan, Player player) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT home FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next() && rs.getString("home") != null) {
                String[] parts = rs.getString("home").split(",");
                Location loc = new Location(Bukkit.getWorld(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), Double.parseDouble(parts[3]));
                player.teleport(loc);
                player.sendMessage(getMsg("prefix") + getMsg("teleporting-home"));
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void setClanColor(String clan, String color, Player leader) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE clans SET color = ? WHERE name = ?")) {
                ps.setString(1, color);
                ps.setString(2, clan);
                ps.executeUpdate();
                leader.sendMessage(getMsg("prefix") + getMsg("color-set"));
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void showTop(Player player) {
        player.sendMessage(getMsg("prefix") + ChatColor.AQUA + "Leaderboard:");
        int rank = 1;
        for (String[] entry : getTopClans(10)) {
            player.sendMessage(ChatColor.translateAlternateColorCodes('&', "&e#" + rank++ + " &b" + entry[0] + " &7- &a" + entry[2] + " pts"));
        }
    }

    private void showInfo(Player player, String clan) {
        if (clan == null) { player.sendMessage(getMsg("prefix") + getMsg("not-in-clan")); return; }
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String leader = rs.getString("leader");
                String createdAt = rs.getString("created_at");
                String color = rs.getString("color") != null ? rs.getString("color") : "&f";
                
                List<String> memberNames = new ArrayList<>();
                List<String> coowners = new ArrayList<>();
                int onlineCount = 0;
                try (PreparedStatement ps2 = connection.prepareStatement("SELECT uuid, role, last_name FROM members WHERE clan = ?")) {
                    ps2.setString(1, clan);
                    ResultSet rs2 = ps2.executeQuery();
                    while (rs2.next()) {
                        String name = rs2.getString("last_name");
                        if (name == null) name = "Unknown";
                        UUID mUUID = UUID.fromString(rs2.getString("uuid"));
                        boolean isOnline = Bukkit.getPlayer(mUUID) != null;
                        if (isOnline) {
                            onlineCount++;
                            memberNames.add(ChatColor.GREEN + name);
                        } else {
                            memberNames.add(ChatColor.RED + name);
                        }
                        if (rs2.getString("role").equalsIgnoreCase("COOWNER")) coowners.add(name);
                    }
                }

                player.sendMessage(ChatColor.AQUA + "--- Clan Info ---");
                player.sendMessage(ChatColor.YELLOW + "Clan: " + ChatColor.translateAlternateColorCodes('&', color) + clan);
                player.sendMessage(ChatColor.YELLOW + "Online/Total: " + ChatColor.WHITE + onlineCount + "/" + memberNames.size());
                player.sendMessage(ChatColor.YELLOW + "Owner: " + ChatColor.WHITE + leader);
                player.sendMessage(ChatColor.YELLOW + "Co-Owner: " + ChatColor.WHITE + (coowners.isEmpty() ? "None" : String.join(", ", coowners)));
                player.sendMessage(ChatColor.YELLOW + "Members: " + String.join(ChatColor.WHITE + ", ", memberNames));
                player.sendMessage(ChatColor.YELLOW + "Creation Date: " + ChatColor.WHITE + createdAt);
                player.sendMessage(ChatColor.YELLOW + "Clan Color: " + ChatColor.translateAlternateColorCodes('&', color) + clan);
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void openMainMenu(Player player) {
        String title = ChatColor.translateAlternateColorCodes('&', guiConfig.getString("main_menu.title", "&8Menú de Clan"));
        Inventory inv = Bukkit.createInventory(null, 27, title);

        ItemStack glass = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, glass);

        addItemFromConfig(player, inv, "main_menu.items.info");
        addItemFromConfig(player, inv, "main_menu.items.top");
        addItemFromConfig(player, inv, "main_menu.items.allies");
        addItemFromConfig(player, inv, "main_menu.items.all_clans");
        addItemFromConfig(player, inv, "main_menu.items.settings");

        player.openInventory(inv);
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 1f, 1f);
    }

    public String getAlliesString(String clan) {
        Set<String> allies = clanAllies.get(clan);
        if (allies == null || allies.isEmpty()) return "None";
        return String.join(", ", allies);
    }

    private void leaveClan(Player player, String clan) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM members WHERE uuid = ?")) {
            ps.setString(1, player.getUniqueId().toString());
            ps.executeUpdate();
            playerClans.remove(player.getUniqueId());
            player.sendMessage(getMsg("prefix") + ChatColor.GREEN + "You have left the clan " + clan);
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void sendAllyRequest(Player leader, String myClan, String targetClanName) {
        if (isClanAllyFull(myClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Your clan has reached the ally limit! (Max: " + getAllyLimit() + " allies)");
            return;
        }
        if (isClanAllyFull(targetClanName)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Target clan has reached their ally limit!");
            return;
        }
        try (PreparedStatement ps = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
            ps.setString(1, targetClanName);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String targetLeaderName = rs.getString("leader");
                Player targetLeader = Bukkit.getPlayer(targetLeaderName);
                if (targetLeader != null) {
                    allyRequests.put(targetLeader.getUniqueId(), myClan);
                    targetLeader.sendMessage(getMsg("prefix") + ChatColor.AQUA + "Clan " + myClan + ChatColor.GREEN + " wants to be your ally!");
                    TextComponent msg = new TextComponent(getMsg("prefix") + ChatColor.GREEN + "Click to accept: ");
                    TextComponent accept = new TextComponent(ChatColor.YELLOW + "[ACCEPT]");
                    accept.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan ally accept"));
                    msg.addExtra(accept);
                    targetLeader.spigot().sendMessage(msg);
                    leader.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Ally request sent to " + targetClanName);
                } else {
                    leader.sendMessage(getMsg("prefix") + ChatColor.RED + "The leader of " + targetClanName + " is offline.");
                }
            } else {
                leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Clan not found.");
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void acceptAllyRequest(Player leader, String myClan) {
        String requestingClan = allyRequests.remove(leader.getUniqueId());
        if (requestingClan == null) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "No pending ally requests.");
            return;
        }
        if (isClanAllyFull(myClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Your clan has reached the ally limit! (Max: " + getAllyLimit() + " allies)");
            return;
        }
        if (isClanAllyFull(requestingClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "The requesting clan has reached their ally limit!");
            return;
        }
        try {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO allies (clan1, clan2) VALUES (?, ?)");
            ps.setString(1, myClan); ps.setString(2, requestingClan);
            ps.executeUpdate();
            clanAllies.computeIfAbsent(myClan, k -> new HashSet<>()).add(requestingClan);
            clanAllies.computeIfAbsent(requestingClan, k -> new HashSet<>()).add(myClan);
            leader.sendMessage(getMsg("prefix") + ChatColor.GREEN + "You are now allies with " + requestingClan);
            
            // Notify other leader if online
            try (PreparedStatement ps2 = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
                ps2.setString(1, requestingClan);
                ResultSet rs2 = ps2.executeQuery();
                if (rs2.next()) {
                    Player otherLeader = Bukkit.getPlayer(UUID.fromString(rs2.getString("leader")));
                    if (otherLeader != null) otherLeader.sendMessage(getMsg("prefix") + ChatColor.GREEN + myClan + " accepted your ally request!");
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void acceptAllyFromGui(String myClan, String requestingClan, Player leader) {
        Set<String> pending = pendingAllies.get(myClan);
        if (pending == null || !pending.contains(requestingClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "No pending ally request from " + requestingClan);
            return;
        }
        if (isClanAllyFull(myClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Your clan has reached the ally limit! (Max: " + getAllyLimit() + " allies)");
            return;
        }
        if (isClanAllyFull(requestingClan)) {
            leader.sendMessage(getMsg("prefix") + ChatColor.RED + "The requesting clan has reached their ally limit!");
            return;
        }
        pending.remove(requestingClan);
        try {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO allies (clan1, clan2) VALUES (?, ?)");
            ps.setString(1, myClan); ps.setString(2, requestingClan);
            ps.executeUpdate();
            clanAllies.computeIfAbsent(myClan, k -> new HashSet<>()).add(requestingClan);
            clanAllies.computeIfAbsent(requestingClan, k -> new HashSet<>()).add(myClan);
            leader.sendMessage(getMsg("prefix") + ChatColor.GREEN + "You are now allies with " + requestingClan);
            
            try (PreparedStatement ps2 = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
                ps2.setString(1, requestingClan);
                ResultSet rs2 = ps2.executeQuery();
                if (rs2.next()) {
                    Player otherLeader = Bukkit.getPlayer(UUID.fromString(rs2.getString("leader")));
                    if (otherLeader != null) otherLeader.sendMessage(getMsg("prefix") + ChatColor.GREEN + myClan + " accepted your ally request!");
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private void toggleAlly(String clan, String targetClan, Player leader) {
        if (clan.equalsIgnoreCase(targetClan)) return;
        try {
            Set<String> allies = clanAllies.getOrDefault(clan, new HashSet<>());
            if (allies.contains(targetClan)) {
                PreparedStatement ps = connection.prepareStatement("DELETE FROM allies WHERE (clan1 = ? AND clan2 = ?) OR (clan1 = ? AND clan2 = ?)");
                ps.setString(1, clan); ps.setString(2, targetClan);
                ps.setString(3, targetClan); ps.setString(4, clan);
                ps.executeUpdate();
                clanAllies.get(clan).remove(targetClan);
                if (clanAllies.containsKey(targetClan)) clanAllies.get(targetClan).remove(clan);
                leader.sendMessage(getMsg("prefix") + ChatColor.RED + "Alliance with " + targetClan + " removed.");
            } else {
                PreparedStatement ps = connection.prepareStatement("INSERT INTO allies (clan1, clan2) VALUES (?, ?)");
                ps.setString(1, clan); ps.setString(2, targetClan);
                ps.executeUpdate();
                clanAllies.computeIfAbsent(clan, k -> new HashSet<>()).add(targetClan);
                clanAllies.computeIfAbsent(targetClan, k -> new HashSet<>()).add(clan);
                leader.sendMessage(getMsg("prefix") + ChatColor.GREEN + "Alliance with " + targetClan + " added.");
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    @EventHandler
    public void onPlayerJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String clan = playerClans.get(player.getUniqueId());
        if (clan != null) {
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try (PreparedStatement ps = connection.prepareStatement("UPDATE members SET last_name = ? WHERE uuid = ?")) {
                    ps.setString(1, player.getName());
                    ps.setString(2, player.getUniqueId().toString());
                    ps.executeUpdate();
                } catch (SQLException e) { e.printStackTrace(); }
            });
        }
    }

    private void openSettingsMenu(Player player) {
        String clan = playerClans.get(player.getUniqueId());
        String title = ChatColor.translateAlternateColorCodes('&', settingsGuiConfig.getString("settings_menu.title", "&0&lClanX &8» &7Settings"));
        Inventory inv = Bukkit.createInventory(null, 27, title);
        
        ItemStack glass = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, glass);

        boolean ff = friendlyFire.getOrDefault(clan, false);
        boolean aff = allyFriendlyFire.getOrDefault(clan, false);

        int ffSlot = settingsGuiConfig.getInt("settings_menu.items.friendly_fire.slot", 10);
        int colorSlot = settingsGuiConfig.getInt("settings_menu.items.clan_color.slot", 12);
        int joinSlot = settingsGuiConfig.getInt("settings_menu.items.join_requests.slot", 14);
        int affSlot = settingsGuiConfig.getInt("settings_menu.items.ally_friendly_fire.slot", 19);
        int homeSlot = settingsGuiConfig.getInt("settings_menu.items.clan_home.slot", 21);
        int memberSlot = settingsGuiConfig.getInt("settings_menu.items.member_list.slot", 23);

        if (settingsGuiConfig.getBoolean("settings_menu.items.friendly_fire.enabled", true))
            inv.setItem(ffSlot, createItem(Material.DIAMOND_SWORD, ChatColor.translateAlternateColorCodes('&', "&c&lFriendly Fire"), ChatColor.GRAY + "Status: " + (ff ? ChatColor.GREEN + "ENABLED" : ChatColor.RED + "DISABLED"), "", ChatColor.YELLOW + "Click to toggle!"));
        
        if (settingsGuiConfig.getBoolean("settings_menu.items.clan_color.enabled", true))
            inv.setItem(colorSlot, createItem(Material.CYAN_DYE, ChatColor.translateAlternateColorCodes('&', "&b&lClan Color"), ChatColor.GRAY + "Current: " + ChatColor.translateAlternateColorCodes('&', getClanColor(clan) + "Sample"), "", ChatColor.YELLOW + "Click to change!"));
        
        if (settingsGuiConfig.getBoolean("settings_menu.items.join_requests.enabled", true))
            inv.setItem(joinSlot, createItem(Material.BELL, ChatColor.translateAlternateColorCodes('&', "&e&lJoin Requests"), ChatColor.GRAY + "View pending applications", "", ChatColor.YELLOW + "Click to view!"));
        
        if (settingsGuiConfig.getBoolean("settings_menu.items.ally_friendly_fire.enabled", true))
            inv.setItem(affSlot, createItem(Material.CROSSBOW, ChatColor.translateAlternateColorCodes('&', "&4&lAlly Friendly Fire"), ChatColor.GRAY + "Status: " + (aff ? ChatColor.GREEN + "ENABLED" : ChatColor.RED + "DISABLED"), "", ChatColor.YELLOW + "Click to toggle!"));
        
        if (settingsGuiConfig.getBoolean("settings_menu.items.clan_home.enabled", true))
            inv.setItem(homeSlot, createItem(Material.COMPASS, ChatColor.translateAlternateColorCodes('&', "&9&lClan Home"), ChatColor.GRAY + "Set or teleport home", "", ChatColor.YELLOW + "Click to use!"));
        
        if (settingsGuiConfig.getBoolean("settings_menu.items.member_list.enabled", true))
            inv.setItem(memberSlot, createItem(Material.EMERALD, ChatColor.translateAlternateColorCodes('&', "&a&lMember List"), ChatColor.GRAY + "Manage your roster", "", ChatColor.YELLOW + "Click to manage!"));

        player.openInventory(inv);
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 1f, 1f);
    }

    private void openJoinRequestsMenu(Player player) {
        String clan = playerClans.get(player.getUniqueId());
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.DARK_GRAY + "Join Requests");
        
        ItemStack glass = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, glass);

        Set<String> requests = pendingAllies.get(clan);
        if (requests != null) {
            int slot = 10;
            for (String requester : requests) {
                if (slot > 16) break;
                String ownerName = getClanOwnerName(requester);
                String points = getClanPoints(requester);
                
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta = (SkullMeta) head.getItemMeta();
                meta.setDisplayName(ChatColor.AQUA + requester);
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "Owner: " + ChatColor.WHITE + ownerName);
                lore.add(ChatColor.GRAY + "Points: " + ChatColor.GREEN + points);
                lore.add("");
                lore.add(ChatColor.YELLOW + "Click to ACCEPT alliance!");
                meta.setLore(lore);
                head.setItemMeta(meta);
                
                inv.setItem(slot++, head);
            }
        }

        player.openInventory(inv);
    }

    private String getClanOwnerName(String clan) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT leader FROM clans WHERE name = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String leader = rs.getString("leader");
                return leader != null ? leader : "Unknown";
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return "Unknown";
    }

    private void openMembersMenu(Player player, String clan) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_GRAY + "Clan Members");
        try (PreparedStatement ps = connection.prepareStatement("SELECT uuid, role, last_name FROM members WHERE clan = ?")) {
            ps.setString(1, clan);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String name = rs.getString("last_name");
                if (name == null) name = "Unknown";
                String role = rs.getString("role");
                UUID mUuid = UUID.fromString(rs.getString("uuid"));
                
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta = (SkullMeta) head.getItemMeta();
                meta.setOwningPlayer(Bukkit.getOfflinePlayer(mUuid));
                meta.setDisplayName(ChatColor.YELLOW + name);
                meta.setLore(Arrays.asList(ChatColor.GRAY + "Role: " + ChatColor.WHITE + role));
                head.setItemMeta(meta);
                inv.addItem(head);
            }
        } catch (SQLException e) { e.printStackTrace(); }
        player.openInventory(inv);
    }

    private void openColorMenu(Player player) {
        String title = ChatColor.translateAlternateColorCodes('&', guiConfig.getString("color_menu.title", "&8Select Clan Color"));
        Inventory inv = Bukkit.createInventory(null, 27, title);

        int i = 0;
        for (String colorName : colorMap.keySet()) {
            Material mat = Material.matchMaterial(colorName.toUpperCase() + "_WOOL");
            if (mat == null) mat = Material.WHITE_WOOL;
            inv.setItem(i++, createItem(mat, ChatColor.translateAlternateColorCodes('&', colorMap.get(colorName) + colorName)));
        }
        player.openInventory(inv);
    }

    private void addItemFromConfig(Player player, Inventory inv, String path) {
        int slot = guiConfig.getInt(path + ".slot");
        Material mat = Material.valueOf(guiConfig.getString(path + ".material", "BARRIER"));
        String name = guiConfig.getString(path + ".name", "Item");
        List<String> lore = guiConfig.getStringList(path + ".lore");
        
        name = applyPlaceholders(player, name);
        List<String> formattedLore = lore.stream()
                .map(s -> applyPlaceholders(player, s))
                .collect(Collectors.toList());
        
        inv.setItem(slot, createItem(mat, name, formattedLore.toArray(new String[0])));
    }

    private String applyPlaceholders(Player player, String text) {
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            text = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, text);
        }
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private void openAllClansMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.translateAlternateColorCodes('&', guiConfig.getString("all_clans_menu.title", "&8All Clans")));
        try (ResultSet rs = connection.createStatement().executeQuery("SELECT * FROM clans LIMIT 54")) {
            while (rs.next()) {
                String clanName = rs.getString("name");
                String leaderName = rs.getString("leader");
                if (leaderName == null) leaderName = "Unknown";
                String points = String.valueOf(rs.getInt("points"));
                String color = rs.getString("color") != null ? rs.getString("color") : "&f";
                
                inv.addItem(createItem(Material.PLAYER_HEAD, ChatColor.translateAlternateColorCodes('&', color + clanName),
                        ChatColor.YELLOW + "Owner: " + ChatColor.WHITE + leaderName,
                        ChatColor.YELLOW + "Points: " + ChatColor.GREEN + points));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        player.openInventory(inv);
    }

    private void openAlliesMenu(Player player, String clan) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_GRAY + "Clan Allies");
        Set<String> allies = clanAllies.getOrDefault(clan, new HashSet<>());
        for (String allyName : allies) {
            String color = getClanColor(allyName);
            inv.addItem(createItem(Material.ARMOR_STAND, ChatColor.translateAlternateColorCodes('&', color + allyName), ChatColor.GRAY + "Click to view info"));
        }
        player.openInventory(inv);
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 1f, 1f);
    }

    private void openTopClansMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.translateAlternateColorCodes('&', guiConfig.getString("top_clans_menu.title", "&8Top Clans")));
        List<String[]> top = getTopClans(10);
        int rank = 1;
        for (String[] entry : top) {
            String leaderName = entry[1];
            if (leaderName == null) leaderName = "Unknown";
            String color = getClanColor(entry[0]);
            inv.addItem(createItem(Material.GOLD_BLOCK, ChatColor.translateAlternateColorCodes('&', color + "#" + rank + " " + entry[0]),
                    ChatColor.YELLOW + "Owner: " + ChatColor.WHITE + leaderName,
                    ChatColor.YELLOW + "Points: " + ChatColor.GREEN + entry[2]));
            rank++;
        }
        player.openInventory(inv);
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 1f, 1f);
    }

    private ItemStack createItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        String title = ChatColor.stripColor(e.getView().getTitle());
        if (title.contains("ClanX") || title.contains("Menú de Clan") || title.contains("Directory") || title.contains("Leaderboard") || title.contains("Diplomacy") || title.contains("Settings") || title.contains("Cosmetics") || title.contains("Clan Members")) {
            e.setCancelled(true);
            Player player = (Player) e.getWhoClicked();
            if (e.getCurrentItem() == null || e.getCurrentItem().getType() == Material.AIR) return;

            if (title.contains("Main Menu") || title.contains("Menú de Clan")) {
                int slot = e.getSlot();
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 1f, 1f);
                if (slot == guiConfig.getInt("main_menu.items.info.slot")) {
                    player.closeInventory();
                    showInfo(player, playerClans.get(player.getUniqueId()));
                } else if (slot == guiConfig.getInt("main_menu.items.top.slot")) {
                    openTopClansMenu(player);
                } else if (slot == guiConfig.getInt("main_menu.items.allies.slot")) {
                    openAlliesMenu(player, playerClans.get(player.getUniqueId()));
                } else if (slot == guiConfig.getInt("main_menu.items.all_clans.slot")) {
                    openAllClansMenu(player);
                } else if (slot == guiConfig.getInt("main_menu.items.settings.slot")) {
                    openSettingsMenu(player);
                }
            } else if (title.contains("Join Requests")) {
                e.setCancelled(true);
                String clan = playerClans.get(player.getUniqueId());
                if (clan == null || !isLeader(player.getUniqueId(), clan)) return;
                
                ItemStack item = e.getCurrentItem();
                if (item == null || item.getType() != Material.PLAYER_HEAD) return;
                
                String targetClan = ChatColor.stripColor(item.getItemMeta().getDisplayName());
                acceptAllyFromGui(clan, targetClan, player);
                player.closeInventory();
            } else if (title.contains("Settings")) {
                String clan = playerClans.get(player.getUniqueId());
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 1f, 1f);
                int slot = e.getSlot();
                if (slot == settingsGuiConfig.getInt("settings_menu.items.clan_color.slot", 12)) openColorMenu(player);
                else if (slot == settingsGuiConfig.getInt("settings_menu.items.clan_home.slot", 21)) teleportHome(clan, player);
                else if (slot == settingsGuiConfig.getInt("settings_menu.items.friendly_fire.slot", 10)) toggleFF(clan, player, false);
                else if (slot == settingsGuiConfig.getInt("settings_menu.items.ally_friendly_fire.slot", 19)) toggleFF(clan, player, true);
                else if (slot == settingsGuiConfig.getInt("settings_menu.items.join_requests.slot", 14)) openJoinRequestsMenu(player);
                else if (slot == settingsGuiConfig.getInt("settings_menu.items.member_list.slot", 23)) openMembersMenu(player, clan);
            } else if (title.contains("Cosmetics")) {
                String clan = playerClans.get(player.getUniqueId());
                if (clan != null && isLeader(player.getUniqueId(), clan)) {
                    String colorName = ChatColor.stripColor(e.getCurrentItem().getItemMeta().getDisplayName()).toLowerCase().replace(" ", "_");
                    String code = colorMap.get(colorName);
                    if (code != null) {
                        setClanColor(clan, code, player);
                        player.closeInventory();
                        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                    }
                }
            }
        }
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        if (clanChat.getOrDefault(p.getUniqueId(), false)) {
            String clan = playerClans.get(p.getUniqueId());
            if (clan == null) {
                clanChat.remove(p.getUniqueId());
                return;
            }
            e.setCancelled(true);
            String msg = ChatColor.AQUA + "[Clan Chat] " + ChatColor.WHITE + p.getName() + ": " + e.getMessage();
            for (Player recipient : Bukkit.getOnlinePlayers()) {
                if (clan.equals(playerClans.get(recipient.getUniqueId()))) {
                    recipient.sendMessage(msg);
                }
            }
        }
    }

    private void toggleFF(String clan, Player player, boolean ally) {
        if (!isLeader(player.getUniqueId(), clan)) return;
        try {
            boolean current = ally ? allyFriendlyFire.getOrDefault(clan, false) : friendlyFire.getOrDefault(clan, false);
            PreparedStatement ps = connection.prepareStatement("UPDATE clans SET " + (ally ? "ally_ff" : "ff") + " = ? WHERE name = ?");
            ps.setInt(1, current ? 0 : 1);
            ps.setString(2, clan);
            ps.executeUpdate();
            if (ally) allyFriendlyFire.put(clan, !current); else friendlyFire.put(clan, !current);
            openSettingsMenu(player);
        } catch (SQLException e) { e.printStackTrace(); }
    }

    @EventHandler
    public void onDamage(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player damager) || !(e.getEntity() instanceof Player victim)) return;
        String dClan = playerClans.get(damager.getUniqueId());
        String vClan = playerClans.get(victim.getUniqueId());
        if (dClan == null || vClan == null) return;
        
        if (dClan.equals(vClan)) {
            if (!friendlyFire.getOrDefault(dClan, false)) e.setCancelled(true);
        } else if (clanAllies.getOrDefault(dClan, new HashSet<>()).contains(vClan)) {
            if (!allyFriendlyFire.getOrDefault(dClan, false)) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onKill(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;

        String kClan = playerClans.get(killer.getUniqueId());
        String vClan = playerClans.get(victim.getUniqueId());

        if (kClan != null || vClan != null) {
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                if (kClan != null && (vClan == null || !kClan.equals(vClan))) {
                    updatePoints(kClan, getConfig().getInt("points.kill", 5));
                }
                if (vClan != null) {
                    updatePoints(vClan, getConfig().getInt("points.death", -1));
                }
            });
        }
    }

    private void updatePoints(String clan, int amount) {
        try (PreparedStatement ps = connection.prepareStatement("UPDATE clans SET points = points + ? WHERE name = ?")) {
            ps.setInt(1, amount);
            ps.setString(2, clan);
            ps.executeUpdate();
        } catch (SQLException e) { e.printStackTrace(); }
    }
}
