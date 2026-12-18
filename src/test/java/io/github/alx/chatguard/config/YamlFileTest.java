package io.github.alx.chatguard.config;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class YamlFileTest {
    private static YamlFile read(String yaml) throws IOException {
        return new YamlFile(YamlFile.parse(new StringReader(yaml), "config.yml"));
    }

    @Test
    public void detectsDuplicateKeysBeforeTheyReplaceWorkingRules() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> read("filter:\n  enabled: {chat: false}\nfilter: {log: {console: true}}"));
        assertEquals("Duplicate key in config.yml at line 3", error.getMessage());
        error = assertThrows(IllegalArgumentException.class,
                () -> read("history: {enabled: false, 'enabled': private-value}"));
        assertFalse(error.getMessage().contains("private-value"));
    }

    @Test
    public void malformedParentSectionsFailWithoutPrintingValues() throws IOException {
        for (String yaml : Arrays.asList("filter: false", "filter: {enabled: [private-value]}",
                "captcha: {code: {via: private-value}}", "spam-prevention: {cooldown-ms: 1000}")) {
            YamlFile file = read(yaml);
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> new Settings(file));
            assertTrue(error.getMessage(), error.getMessage().contains("must be a mapping"));
            assertFalse(error.getMessage().contains("private-value"));
        }
    }

    @Test
    public void supportsDefaultsBlankSectionsAndExplicitOverridesOfMergedKeys() throws IOException {
        YamlFile file = read("base: &base {enabled: true, threshold: 4}\n"
                + "captcha: {<<: *base, enabled: false}\nfilter:\n");
        Settings settings = new Settings(file);
        assertTrue(settings.chatFilter);
        assertFalse(settings.captcha.enabled);
        assertEquals(4, settings.captcha.threshold);
    }
}
