package io.github.alx.chatguard.player;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class LanguageSelectionTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private Path config() {
        return temp.getRoot().toPath();
    }

    private Messages select(String language) throws IOException {
        Files.write(config().resolve("config.yml"), Arrays.asList("miscellaneous:", "  language: '" + language + "'"));
        return Settings.load(config()).messages;
    }

    @Test
    public void freshInstallHasAnEditableEnglishTemplateAndKeepsDefaultMessagesActive() throws IOException {
        Messages first = Settings.load(config()).messages;
        Path legacy = config().resolve("messages.yml");
        Path english = config().resolve("languages/en-US.yml");
        assertArrayEquals(Files.readAllBytes(legacy), Files.readAllBytes(english));
        Files.write(english, Collections.singletonList("captcha: {passed: 'Named English'}"));
        assertEquals(first.text("captcha.passed"), Settings.load(config()).messages.text("captcha.passed"));
        assertEquals("Named English", select("en-US").text("captcha.passed"));
    }

    @Test
    public void switchingToEnglishDoesNotCopyOrReplaceExistingCustomizations() throws IOException {
        Path legacy = config().resolve("messages.yml");
        Files.write(legacy, Collections.singletonList("captcha: {passed: 'Custom'}"));
        byte[] before = Files.readAllBytes(legacy);
        Files.write(config().resolve("config.yml"), Collections.singletonList("{}"));
        Messages original = Settings.load(config()).messages;
        assertEquals("Custom", original.text("captcha.passed"));
        assertEquals(Messages.defaults().text("captcha.passed"), select("EN-us").text("captcha.passed"));
        assertTrue(Files.isRegularFile(config().resolve("languages/en-US.yml")));
        assertEquals("Custom", select("default").text("captcha.passed"));
        assertArrayEquals(before, Files.readAllBytes(legacy));
    }

    @Test
    public void partialTranslationsUseTheirOwnPrefixAndBundledFallbackAcrossReloads() throws IOException {
        Files.write(config().resolve("messages.yml"), Collections.singletonList("captcha: {incorrect: 'Custom'}"));
        Path french = Files.createDirectories(config().resolve("languages")).resolve("fr-FR.yml");
        Files.write(french, Arrays.asList("prefix: '[FR] '", "captcha:",
                "  passed: '&a%prefix%Vérifié'", "  map-header: '&eCODE'", "  text: 'Code %code%'"));
        Messages first = select("fr-FR");
        assertEquals("§a[FR] Vérifié", first.text("captcha.passed"));
        assertEquals("CODE", first.plain("captcha.map-header"));
        assertEquals("Code X&a", first.text("captcha.text", "code", "X&a"));
        assertEquals("[FR] §7Incorrect captcha code.", first.text("captcha.incorrect"));
        Files.write(french, Collections.singletonList("captcha: {map-header: 'NOUVEAU'}"));
        assertEquals("NOUVEAU", Settings.load(config()).messages.plain("captcha.map-header"));
        assertEquals("CODE", first.plain("captcha.map-header"));
    }

    @Test
    public void missingLanguageFailsWithItsPathAndDoesNotInventATranslation() throws IOException {
        Files.createDirectories(config().resolve("languages"));
        IOException error = assertThrows(IOException.class, () -> select("de-DE"));
        assertTrue(error.getMessage().contains("de-DE.yml"));
        assertTrue(error.getMessage().contains("miscellaneous.language"));
        assertFalse(Files.exists(config().resolve("languages/de-DE.yml")));
    }

    @Test
    public void invalidNamesAreRejectedBeforeAccessingLanguageFiles() {
        for (Object name : Arrays.asList("", "en", "en_US", "../messages", "..\\en-US", "fr-FR.yml",
                "en-US:stream", "de-D1", "fr-ÉU", "x/y-z", true, 5)) {
            YamlFile config = new YamlFile(Collections.singletonMap("miscellaneous",
                    Collections.singletonMap("language", name)));
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> Messages.load(config(), config));
            assertTrue(error.getMessage().contains("miscellaneous.language"));
        }
        assertFalse(Files.exists(config().resolve("languages")));
    }

    @Test
    public void brokenCatalogsNameTheSelectedFileAndLeaveThePreviousCatalogUsable() throws IOException {
        Path file = Files.createDirectories(config().resolve("languages")).resolve("es-ES.yml");
        Files.write(file, Collections.singletonList("captcha: {passed: 'Correcto'}"));
        Messages active = select("es-ES");
        for (String invalid : Arrays.asList("captcha: {unknown: 'x'}", "captcha: {text: 'No code'}",
                "captcha: {text: '%code% %typo%'}", "prefix: '%prefix%'", "captcha: {text: false}")) {
            Files.write(file, Collections.singletonList(invalid));
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> Settings.load(config()));
            assertTrue(error.getMessage().contains("es-ES.yml"));
        }
        Files.write(file, Collections.singletonList("captcha: ["));
        IOException error = assertThrows(IOException.class, () -> Settings.load(config()));
        assertTrue(error.getMessage().contains("es-ES.yml"));
        assertEquals("Correcto", active.text("captcha.passed"));
    }
}
