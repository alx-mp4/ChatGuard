package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.YamlFile;
import org.json.simple.JSONValue;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DiscordWebhook {
    private static final String FOOTER_ICON = "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";
    private static final DateTimeFormatter UTC_TIME = DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private final Map<Incident.Type, Style> styles = new EnumMap<>(Incident.Type.class);
    private final String versionLabel;
    private final URL endpoint;
    private final boolean censor;
    private final boolean includeAddress;
    private final boolean includeTimestamp;
    private final boolean utcTimezone;
    private final boolean includeCode;
    private final String avatar;
    private final WebhookDelivery delivery;
    // The serial network worker stops queued deliveries immediately. The server thread handles the alert.
    private volatile String disabledReason;

    public DiscordWebhook(YamlFile config, String version) {
        delivery = new WebhookDelivery(config, version);
        versionLabel = "ChatGuard v" + version;
        censor = config.flag("embed-log.optional.censor", true);
        includeAddress = config.flag("embed-log.optional.data.ip-address", false);
        includeTimestamp = config.flag("embed-log.optional.data.timestamp", true);
        utcTimezone = config.flag("embed-log.optional.data.utc-timezone", true);
        includeCode = config.flag("embed-log.optional.data.captcha-code", false);
        avatar = config.text("customize.player-avatar", "");
        for (Incident.Type type : Incident.Type.values()) {
            if (config.flag("embed-log.type." + type.key, false)) {
                styles.put(type, new Style(config, type));
            }
        }
        endpoint = styles.isEmpty() ? null : endpoint(config.get("webhook-url"));
        if (!styles.isEmpty() && endpoint == null) {
            disabledReason = "missing or invalid webhook-url";
        }
    }

    private static URL endpoint(Object url) {
        if (!(url instanceof String)) {
            return null;
        }
        try {
            URI uri = new URI(((String) url).trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
                return null;
            }
            // Reject incomplete Discord links without restricting custom HTTPS relays.
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if ((host.equals("discord.com") || host.endsWith(".discord.com")
                    || host.equals("discordapp.com") || host.endsWith(".discordapp.com"))
                    && !uri.getPath().matches("/api/(?:v[0-9]+/)?webhooks/[0-9]+/[^/]+/?")) {
                return null;
            }
            return uri.toURL();
        } catch (MalformedURLException | URISyntaxException ignored) {
            return null; // Never include a URL or token in a configuration error.
        }
    }

    String disabledReason() {
        return disabledReason;
    }

    boolean hasEnabledEvents() {
        return disabledReason == null && !styles.isEmpty();
    }

    boolean enabled(Incident.Type type) {
        return disabledReason == null && styles.containsKey(type);
    }

    void send(Incident incident) throws IOException {
        send(incident, () -> (HttpURLConnection) endpoint.openConnection());
    }

    void send(Incident incident, WebhookDelivery.ConnectionFactory connections) throws IOException {
        if (!enabled(incident.type)) {
            return;
        }
        try {
            delivery.send(payload(incident).getBytes(StandardCharsets.UTF_8), connections, Thread::sleep);
        } catch (WebhookDelivery.HttpFailure failure) {
            if (!failure.invalidWebhook()) {
                throw failure;
            }
            disabledReason = failure.getMessage();
        }
    }

    static String failureReason(Exception error) {
        // HTTP client exceptions can include the webhook URL. Only log messages we construct ourselves.
        return error instanceof WebhookDelivery.HttpFailure ? error.getMessage() : error.getClass().getSimpleName();
    }

    String payload(Incident incident) {
        Style style = styles.get(incident.type);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("username", style.name);
        if (!style.icon.isEmpty()) {
            message.put("avatar_url", style.icon);
        }
        message.put("allowed_mentions", Collections.singletonMap("parse", Collections.emptyList()));
        Map<String, Object> embed = new LinkedHashMap<>();
        message.put("embeds", Collections.singletonList(embed));
        embed.put("title", incident.type.embedTitle);
        embed.put("color", style.color);
        Map<String, String> author = new LinkedHashMap<>();
        author.put("name", incident.name);
        if (!avatar.isEmpty()) {
            author.put("icon_url", avatar.replace("%player%", incident.name));
        }
        embed.put("author", author);
        addFooter(embed, incident);
        if (incident.type != Incident.Type.NAME) {
            embed.put("description", "> " + DiscordText.evidence(incident, censor));
        }
        List<Map<String, Object>> fields = fields(incident);
        if (!fields.isEmpty()) {
            embed.put("fields", fields);
        }
        return JSONValue.toJSONString(message);
    }

    private void addFooter(Map<String, Object> embed, Incident incident) {
        String text = versionLabel;
        if (incident.id != null) {
            text += " ・ #" + incident.id;
        }
        if (includeTimestamp) {
            Instant time = Instant.ofEpochSecond(incident.time);
            // Discord localizes its native timestamp. A shared UTC time must be part of the text.
            if (utcTimezone) {
                text += " • " + UTC_TIME.format(time);
            } else {
                embed.put("timestamp", time.toString());
            }
        }
        Map<String, String> footer = new LinkedHashMap<>();
        footer.put("text", text);
        footer.put("icon_url", FOOTER_ICON);
        embed.put("footer", footer);
    }

    private List<Map<String, Object>> fields(Incident incident) {
        List<Map<String, Object>> fields = new ArrayList<>();
        Incident.Penalty penalty = incident.penalty;
        if (penalty != null) {
            String strikes = penalty.from == penalty.to ? penalty.from + " (max)" : penalty.from + " → " + penalty.to;
            fields.add(field("Strikes", strikes, true));
            if (penalty.mute != null) {
                fields.add(field("Mute", penalty.mute, true));
            }
        } else if (incident.type == Incident.Type.CAPTCHA) {
            int count = incident.repetitions;
            fields.add(field("Repetitions", count + (count == 1 ? " time" : " times"), true));
        } else if (incident.summary != null && !incident.summary.isEmpty()) {
            // Legacy callers may supply a free-form description instead of a structured penalty.
            fields.add(field("Action", DiscordText.literal(incident.summary), true));
        }
        if (incident.match != null) {
            String method = incident.match.method;
            fields.add(field("Match", Character.toUpperCase(method.charAt(0)) + method.substring(1), true));
        }
        int details = fields.size();
        if (incident.match != null) {
            String rule = incident.match.rule;
            if (!rule.equals(incident.match.expression)) {
                rule += " (" + incident.match.expression + ")";
            }
            addSensitive(fields, "Trigger", rule);
        }
        if (includeAddress) {
            if (incident.address == null) {
                fields.add(field("IP", "Unavailable", true));
            } else {
                addSensitive(fields, "IP", incident.address);
            }
        }
        if (includeCode && incident.code != null) {
            addSensitive(fields, "Code", incident.code);
        }
        separateRows(fields, details);
        return fields;
    }

    private static void separateRows(List<Map<String, Object>> fields, int details) {
        // Discord packs up to three inline fields per row. A full-width field forces a break.
        if (details == 0 || details >= 3 || details == fields.size() || !Boolean.TRUE.equals(fields.get(details).get("inline"))) {
            return;
        }
        if (details == 1) {
            fields.get(0).put("inline", false);
        } else if (fields.size() == details + 1) {
            fields.get(details).put("inline", false);
        } else {
            // Only a two-column row followed by multiple inline secrets needs a spacer.
            fields.add(details, field("\u200B", "\u200B", true));
        }
    }

    private void addSensitive(List<Map<String, Object>> fields, String name, String value) {
        List<String> parts = DiscordText.sensitive(value, censor);
        for (int i = 0; i < parts.size(); i++) {
            String label = parts.size() == 1 ? name : name + " (" + (i + 1) + "/" + parts.size() + ")";
            fields.add(field(label, parts.get(i), parts.size() == 1));
        }
    }

    private static Map<String, Object> field(String key, String value, boolean inline) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", key);
        field.put("value", DiscordText.fieldValue(value));
        field.put("inline", inline);
        return field;
    }

    private static final class Style {
        private final String name;
        private final String icon;
        private final int color;

        private Style(YamlFile config, Incident.Type type) {
            String key = "customize.type." + type.key;
            name = config.text(key + ".webhook.name", "ChatGuard");
            icon = config.text(key + ".webhook.icon", "");
            String hex = config.text(key + ".color", "#FFFFFF");
            if (!hex.matches("#[0-9A-Fa-f]{6}")) {
                throw new IllegalArgumentException(key + ".color requires #RRGGBB");
            }
            color = Integer.parseInt(hex.substring(1), 16);
        }
    }
}
