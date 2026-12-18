package io.github.alx.chatguard.config;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class DiscordConfigTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private Path file() {
        return temp.getRoot().toPath().resolve("discord.yml");
    }

    private void write(String text) throws IOException {
        Files.write(file(), text.getBytes(StandardCharsets.UTF_8));
    }

    private void assertFile(String text) throws IOException {
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file()));
        assertArrayEquals(new String[]{"discord.yml"}, temp.getRoot().list());
    }

    @Test
    public void missingFileUsesBundledDefaultsAndDisabledConfigNeedsNoRewrite() throws IOException {
        DiscordConfig discord = DiscordConfig.load(file());
        assertEquals(YamlFile.bundled("discord.yml"), YamlFile.readExisting(file()));
        assertFalse(discord.settings().flag("embed-log.type.chat", true));
        byte[] before = Files.readAllBytes(file());
        assertTrue(discord.disableEmbeds());
        assertArrayEquals(before, Files.readAllBytes(file()));
    }

    @Test
    public void blockStylePreservesCommentsCrLfAndNonTargetSettingsExactly() throws IOException {
        String header = "# chat: true\r\nwebhook-url: 'https://example.invalid/true'\r\n"
                + "embed-log:\r\n  type:\r\n";
        String tail = "    extra: true\r\n  optional: {censor: true}\r\n"
                + "customize: {type: {chat: {webhook: {name: 'Système: true'}}}}\r\n";
        write(header + "    sign: true # keep true\r\n    chat:  true\r\n"
                + "    name: TRUE\r\n    captcha: true\r\n" + tail);
        DiscordConfig discord = DiscordConfig.load(file());
        assertTrue(discord.settings().flag("embed-log.type.sign", false));
        assertTrue(discord.disableEmbeds());
        assertFile(header + "    sign: false # keep true\r\n    chat:  false\r\n"
                + "    name: false\r\n    captcha: false\r\n" + tail);
        YamlFile saved = DiscordConfig.load(file()).settings();
        for (String type : new String[]{"chat", "sign", "name", "captcha"}) {
            assertFalse(saved.flag("embed-log.type." + type, true));
        }
    }

    @Test
    public void inlineStylePreservesBomDisabledSpellingsAndMissingKeys() throws IOException {
        String start = "\uFEFFembed-log: {type: {'captcha': ";
        String end = "}, optional: {data: {timestamp: true}}} # no trailing newline";
        write(start + "yes, name: OFF, chat: ON" + end);
        assertTrue(DiscordConfig.load(file()).disableEmbeds());
        assertFile(start + "false, name: OFF, chat: false" + end);
    }

    @Test
    public void delayedFailureNeverClobbersEvenACommentChangeOrRecreatesADeletedFile() throws IOException {
        String original = "embed-log: {type: {chat: true}}\n";
        write(original);
        DiscordConfig old = DiscordConfig.load(file());
        String edited = original + "# edited by an administrator\n";
        write(edited);
        assertFalse(old.disableEmbeds());
        assertFile(edited);
        Files.delete(file());
        assertFalse(old.disableEmbeds());
        assertFalse(Files.exists(file()));
    }

    @Test
    public void refusesToChangeSharedYamlValuesOutsideTheTargetSection() throws IOException {
        String source = "embed-log:\n  type: &flags\n    chat: true\nother: *flags\n";
        write(source);
        DiscordConfig discord = DiscordConfig.load(file());
        assertThrows(IOException.class, discord::disableEmbeds);
        assertFile(source);
    }

    @Test
    public void parserFailuresDoNotExposeSecretValues() throws IOException {
        String source = "webhook-url: [private-token\n";
        write(source);
        IOException error = assertThrows(IOException.class, () -> DiscordConfig.load(file()));
        assertFalse(error.getMessage().contains("private-token"));
        assertNull(error.getCause());
        assertFile(source);
    }
}
