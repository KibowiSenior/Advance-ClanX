package com.advance.clans;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;

import java.util.List;

public class ClanExpansion extends PlaceholderExpansion {

    private final AdvanceClans plugin;

    public ClanExpansion(AdvanceClans plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getAuthor() { return "Advance"; }

    @Override
    public String getIdentifier() { return "clans"; }

    @Override
    public String getVersion() { return "1.0"; }

    @Override
    public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null) return "";

        if (params.equals("name")) {
            String clan = plugin.getClan(player.getUniqueId());
            if (clan == null) return "";
            String color = plugin.getClanColor(clan);
            return ChatColor.translateAlternateColorCodes('&', color + clan);
        }

        if (params.equals("name_plain")) {
            String clan = plugin.getClan(player.getUniqueId());
            return clan != null ? clan : "";
        }

        if (params.equals("badge")) {
            // Badges could be implemented similar to colors, returning default for now
            return "&8[&b" + plugin.getClan(player.getUniqueId()) + "&8]";
        }

        if (params.equals("points")) {
            String clan = plugin.getClan(player.getUniqueId());
            return plugin.getClanPoints(clan);
        }

        if (params.equals("allies_list")) {
            String clan = plugin.getClan(player.getUniqueId());
            return clan != null ? plugin.getAlliesString(clan) : "None";
        }

        if (params.startsWith("list")) {
            String[] parts;
            if (params.startsWith("list_")) {
                parts = params.split("_"); // handles list_1_name, list_1_point
            } else {
                // handles list1leader
                String num = params.substring(4).replaceAll("[^0-9]", "");
                String type = params.substring(4 + num.length());
                parts = new String[]{"list", num, type};
            }
            
            if (parts.length < 3) return null;
            try {
                int rank = Integer.parseInt(parts[1]);
                List<String[]> top = plugin.getTopClans(rank);
                if (top.size() < rank) return "N/A";
                String[] entry = top.get(rank - 1);

                String type = parts[2].toLowerCase();
                if (type.equals("name")) return entry[0];
                if (type.equals("leader")) return entry[1];
                if (type.equals("point")) return entry[2];
            } catch (NumberFormatException e) { return null; }
        }

        return null;
    }
}
