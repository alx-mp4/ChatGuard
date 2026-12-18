package io.github.alx.chatguard.config;

import io.github.alx.chatguard.player.Messages;
import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Run the published examples through the same parser as the server. */
public class GuideExamplesTest {
    private static String read(String file) throws IOException {
        return String.join("\n", Files.readAllLines(Paths.get("docs", file)));
    }

    @Test
    public void referenceCoversTheBundledDefaultsAndValidMessageOverrides() throws IOException {
        Matcher blocks = Pattern.compile("(?s)```yaml\\n(.*?)\\n```").matcher(read("configuration.md"));
        Map<Object, Object> defaults = new LinkedHashMap<>();
        Map<?, ?> discord = null;
        int overrides = 0;
        while (blocks.find()) {
            Map<?, ?> example = YamlFile.parse(new StringReader(blocks.group(1)), "configuration.md");
            if (example.containsKey("webhook-url")) {
                discord = example;
            } else if (example.containsKey("marker") || example.containsKey("caps")) {
                new Messages(example);
                overrides++;
            } else {
                defaults.putAll(example);
            }
        }
        assertEquals(YamlFile.bundled("config.yml"), defaults);
        assertEquals(YamlFile.bundled("discord.yml"), discord);
        assertEquals(2, overrides);
    }

    @Test
    public void guideShowsCurrentPermissionsAndCommandAliases() throws IOException {
        String guide = read("staff.html");
        YamlFile descriptor = new YamlFile(YamlFile.bundled("plugin.yml"));
        Map<?, ?> permissions = (Map<?, ?>) descriptor.get("permissions");
        assertNotNull("Missing permissions in plugin.yml", permissions);
        Set<String> nodes = new HashSet<>();
        for (Object key : permissions.keySet()) {
            nodes.add(YamlFile.string("permissions", key));
        }
        List<String> compatibility = Arrays.asList("chatguard.config", "chatguard.captcha");
        assertTrue(nodes.containsAll(compatibility));
        nodes.removeAll(compatibility);
        for (String node : nodes) {
            assertTrue(node, guide.contains("<code>" + node + "</code>"));
        }
        String index = read("guide-index.js");
        for (String node : compatibility) {
            assertFalse(node, guide.contains(node));
            assertFalse(node, index.contains(node));
        }
        for (String alias : descriptor.strings("commands.chatguard.aliases")) {
            assertTrue(alias, guide.contains("<code>/" + alias + "</code>"));
        }
    }
}
