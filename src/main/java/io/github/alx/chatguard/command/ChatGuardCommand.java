package io.github.alx.chatguard.command;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.filter.TextRules;
import io.github.alx.chatguard.logging.IncidentHistory;
import io.github.alx.chatguard.player.Messages;
import io.github.alx.chatguard.player.Permissions;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

public final class ChatGuardCommand implements CommandExecutor {
    private final PluginDescriptionFile description;
    private final BooleanSupplier reload;
    private final Logger logger;
    private final IncidentHistory history;
    private Settings settings;
    private Messages messages;
    private PlayerData data;

    public ChatGuardCommand(PluginDescriptionFile description, BooleanSupplier reload, Logger logger,
                            IncidentHistory history) {
        this.description = description;
        this.reload = reload;
        this.logger = logger;
        this.history = history;
    }

    /** Called on the server thread only after every configuration has passed validation. */
    public void bind(Settings settings, PlayerData data) {
        this.settings = settings;
        this.messages = settings.messages;
        this.data = data;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "about":
                about(sender);
                break;
            case "reload":
            case "strike":
                if (!Permissions.canManage(sender)) {
                    messages.send(sender, "command.denied");
                } else if ("reload".equals(action)) {
                    boolean loaded = reload.getAsBoolean();
                    messages.send(sender, loaded ? "command.reloaded" : "command.failed");
                } else {
                    strike(sender, args);
                }
                break;
            case "test":
            case "history":
                if (!Permissions.isStaff(sender)) {
                    messages.send(sender, "command.denied");
                } else if ("test".equals(action)) {
                    testFilter(sender, args);
                } else {
                    history(sender, args);
                }
                break;
            default:
                help(sender);
        }
        return true;
    }

    private void help(CommandSender sender) {
        messages.send(sender, "help.title");
        messages.send(sender, "help.help");
        messages.send(sender, "help.about");
        if (Permissions.canManage(sender)) {
            messages.send(sender, "help.staff");
            messages.send(sender, "help.reload");
            messages.send(sender, "help.view");
            messages.send(sender, "help.set");
        }
        if (Permissions.isStaff(sender)) {
            messages.send(sender, "help.test");
            if (settings.historyEnabled) {
                messages.send(sender, "help.history");
            }
        }
    }

    private void about(CommandSender sender) {
        messages.send(sender, "about.title", "name", description.getName(), "version", description.getVersion());
        String text = description.getDescription();
        // The vanilla Beta font has the ordinal indicator º but no numero sign.
        messages.send(sender, "about.description", "description", sender instanceof Player ? text.replace("№", "Nº") : text);
        messages.send(sender, "about.website", "website", description.getWebsite());
        messages.send(sender, "about.authors", "authors", String.join(", ", description.getAuthors()));
        messages.send(sender, "about.contributors");
    }

    private void testFilter(CommandSender sender, String[] args) {
        if (args.length < 2) {
            messages.send(sender, "test.usage");
            return;
        }
        String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        TextRules.Match match = settings.filter.find(text);
        if (match == null) {
            messages.send(sender, "test.clean");
            return;
        }
        messages.send(sender, "test.matched", "method", match.method, "match", match.matchedText());
        messages.send(sender, "test.rule", "rule", match.rule);
        if (!match.rule.equals(match.expression)) {
            messages.send(sender, "test.expression", "expression", match.expression);
        }
    }

    private void history(CommandSender sender, String[] args) {
        if (!settings.historyEnabled) {
            messages.send(sender, "history.disabled");
            return;
        }
        if (args.length < 2 || args.length > 3) {
            messages.send(sender, "history.usage");
            return;
        }
        int page;
        try {
            page = args.length == 3 ? Integer.parseInt(args[2]) : 1;
        } catch (NumberFormatException e) {
            messages.send(sender, "history.usage");
            return;
        }
        if (page < 1) {
            messages.send(sender, "history.usage");
            return;
        }
        IncidentHistory.Page result = history.page(args[1], page, settings.historyPageSize);
        if (result.totalPages == 0) {
            messages.send(sender, "history.empty", "player", args[1]);
            return;
        }
        if (page > result.totalPages) {
            messages.send(sender, "history.usage");
            return;
        }
        messages.send(sender, "history.title", "player", result.player, "page", page, "pages", result.totalPages);
        for (IncidentHistory.Entry entry : result.entries) {
            messages.send(sender, "history.entry", "id", entry.id, "time", entry.time, "type", entry.type,
                    "summary", entry.summary);
            if (settings.historyContent && !entry.content.isEmpty()) {
                messages.send(sender, "history.content", "content", entry.content);
            }
        }
    }

    private void strike(CommandSender sender, String[] args) {
        if (args.length < 2 || args.length > 3) {
            messages.send(sender, "strike.usage");
            return;
        }
        String name = data.storedName(args[1]);
        if (name == null) {
            messages.send(sender, "strike.missing", "player", args[1]);
            return;
        }
        int previous = data.strike(name);
        if (args.length == 2) {
            messages.send(sender, "strike.view", "player", name, "tier", previous);
            return;
        }
        int tier;
        try {
            tier = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            messages.send(sender, "strike.input", "max", Settings.MAX_STRIKE);
            return;
        }
        if (tier < 0 || tier > Settings.MAX_STRIKE) {
            messages.send(sender, "strike.range", "max", Settings.MAX_STRIKE);
            return;
        }
        data.setStrike(name, tier);
        messages.send(sender, "strike.changed", "player", name, "previous", previous, "tier", tier);
        String actor = sender instanceof Player ? ((Player) sender).getName() : "Console";
        String id = settings.historyEnabled ? history.recordStrike(name, actor, previous, tier, settings) : null;
        if (sender instanceof Player || id != null) {
            String reference = id == null ? "" : "[#" + id + "] ";
            logger.info("[ChatGuard] " + reference + name + " changed from strike " + previous + " to " + tier
                    + ". Changed by " + actor + ".");
        }
    }
}
