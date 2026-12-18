package io.github.alx.chatguard;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DescriptorTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void descriptorAndDefaultSettingsLoad() throws Exception {
        YamlFile descriptor = YamlFile.load(temp.getRoot().toPath().resolve("plugin.yml"));
        String main = descriptor.text("main", "");
        assertEquals("io.github.alx.chatguard.ChatGuard", main);
        assertTrue(JavaPlugin.class.isAssignableFrom(Class.forName(main)));
        assertEquals("7.0.0", descriptor.text("version", ""));
        assertTrue(descriptor.strings("commands.chatguard.aliases").contains("cg"));
        Settings settings = new Settings(YamlFile.load(temp.getRoot().toPath().resolve("config.yml")));
        assertTrue(settings.captcha.map);
        assertEquals(6000, settings.cooldown(true, 5));
    }
}
