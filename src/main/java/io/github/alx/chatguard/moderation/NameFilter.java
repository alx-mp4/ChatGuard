package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.filter.TextRules;
import io.github.alx.chatguard.logging.Incident;
import io.github.alx.chatguard.logging.IncidentLog;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerPreLoginEvent;

/** Each rejection is logged at its source, without caching addresses by username. */
final class NameFilter {
    private final String reason;
    private final TextRules rules;
    private final IncidentLog log;

    NameFilter(Settings settings, IncidentLog log) {
        this.reason = settings.messages.text("filter.name");
        this.rules = settings.nameFilter ? settings.filter : null;
        this.log = log;
    }

    // CB1060 runs this on its online verification thread. Only use the event and immutable rules.
    void preLogin(PlayerPreLoginEvent event) {
        if (rules == null || event.getResult() != PlayerPreLoginEvent.Result.ALLOWED || event.getAddress() == null) {
            return;
        }
        String name = event.getName();
        TextRules.Match match = rules.find(name);
        if (match != null) {
            event.disallow(PlayerPreLoginEvent.Result.KICK_OTHER, reason);
            record(name, event.getAddress().getHostAddress(), match);
        }
    }

    void login(PlayerLoginEvent event) {
        if (rules == null || event.getResult() != PlayerLoginEvent.Result.ALLOWED) {
            return;
        }
        String name = event.getPlayer().getName();
        TextRules.Match match = rules.find(name);
        if (match != null) {
            // Offline CB1060 skips pre-login. CraftPlayer.getAddress() would dereference
            // an uninitialized network handler here, and disallow() replaces the IP.
            String address = PlayerAddress.fromAllowedLogin(event.getKickMessage());
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER, reason);
            record(name, address, match);
        }
    }

    boolean rejectAtJoin(Player player) {
        if (rules == null) {
            return false;
        }
        String name = player.getName();
        TextRules.Match match = rules.find(name);
        if (match == null) {
            return false;
        }
        String address = PlayerAddress.connected(player);
        player.kickPlayer(reason);
        record(name, address, match);
        return true;
    }

    private void record(String name, String address, TextRules.Match match) {
        log.record(Incident.filter(Incident.Type.NAME, name, address, name, match, null));
    }
}
