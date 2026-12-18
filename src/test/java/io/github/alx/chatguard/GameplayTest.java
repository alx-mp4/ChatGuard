package io.github.alx.chatguard;

import io.github.alx.chatguard.captcha.CaptchaMaps;
import io.github.alx.chatguard.captcha.CaptchaService;
import io.github.alx.chatguard.captcha.PreviewProbe;
import io.github.alx.chatguard.command.ChatGuardCommand;
import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.listener.DeathEvents;
import io.github.alx.chatguard.listener.PlayerEvents;
import io.github.alx.chatguard.logging.DiscordWebhook;
import io.github.alx.chatguard.logging.IncidentHistory;
import io.github.alx.chatguard.logging.IncidentLog;
import io.github.alx.chatguard.moderation.Moderation;
import io.github.alx.chatguard.moderation.MuteDuration;
import io.github.alx.chatguard.moderation.MuteService;
import io.github.alx.chatguard.player.Messages;
import io.github.alx.chatguard.player.Permissions;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.event.server.MapInitializeEvent;
import org.bukkit.map.MapView;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.logging.Logger;

import static org.junit.Assert.*;

public class GameplayTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final List<String> messages = new ArrayList<>();
    private final Set<String> permissions = new HashSet<>();
    private final ItemStack[] inventory = new ItemStack[36];
    private final PreviewProbe preview = new PreviewProbe();
    private int heldSlot;
    private int lastWorldMap = -1;
    private final List<String> mutes = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private Player player;
    private Moderation guard;
    private ChatGuardCommand command;
    private PlayerEvents events;
    private CaptchaMaps maps;
    private boolean muted;
    private Path png;

    private static <T> T stub(Class<T> type, BiFunction<String, Object[], Object> methods) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "toString": return type.getSimpleName();
                        default: return methods.apply(method.getName(), args);
                    }
                }));
    }

    private void start(String config) throws Exception {
        Path folder = temp.getRoot().toPath();
        png = folder.resolve("maps/captcha-Alice.png");
        Server server = stub(Server.class, (method, args) -> {
            switch (method) {
                case "getOnlinePlayers": return new Player[] {player};
                case "getLogger": return logger;
                case "getMap":
                    short id = (short) args[0];
                    return id <= lastWorldMap ? stub(MapView.class, (key, values) -> id) : null;
                case "broadcastMessage": return 1;
                default: throw new AssertionError(method);
            }
        });
        PlayerInventory items = stub(PlayerInventory.class, (method, args) -> {
            switch (method) {
                case "getContents": return inventory.clone();
                case "firstEmpty": return Arrays.asList(inventory).indexOf(null);
                case "getHeldItemSlot": return heldSlot;
                case "getItem": return inventory[(int) args[0]];
                default: throw new AssertionError(method);
            }
        });
        player = stub(Player.class, (method, args) -> {
            switch (method) {
                case "getName": return "Alice";
                case "isOp": return false;
                case "hasPermission": return permissions.contains((String) args[0]);
                case "getServer": return server;
                case "getInventory": return items;
                case "sendMessage": return messages.add((String) args[0]);
                case "getWorld":
                case "getAddress":
                    return null;
                case "updateInventory": preview.resync(); return null;
                default: throw new AssertionError(method);
            }
        });
        Settings settings = new Settings(RulesTest.yaml("miscellaneous: {audio-cues: false}\n" + config));
        PlayerData data = new PlayerData(folder);
        IncidentHistory history = new IncidentHistory(folder.resolve("history.yml"));
        history.configure(settings);
        IncidentLog log = new IncidentLog(logger, folder.resolve("log.txt"), settings,
                new DiscordWebhook(RulesTest.yaml("{}"), "7"), disk, disk, history);
        maps = preview.create(folder.resolve("maps"), disk, logger, player);
        MuteService muteService = new MuteService() {
            @Override
            public boolean blocksChat(Player target) {
                return muted;
            }

            @Override
            public boolean mute(Player target, MuteDuration duration) {
                return mutes.add(duration.toString());
            }
        };
        guard = new Moderation(settings, data, muteService, log, new CaptchaService(settings, data, maps, log));
        command = new ChatGuardCommand(null, () -> true, logger, history);
        command.bind(settings, data);
        events = new PlayerEvents(() -> guard, maps);
        guard.resume(player);
    }

    @After
    public void stop() throws Exception {
        if (maps != null) {
            maps.clear();
        }
        disk.shutdown();
        assertTrue(disk.awaitTermination(5, TimeUnit.SECONDS));
    }

    private void finishRender() throws Exception {
        disk.submit(() -> {}).get(5, TimeUnit.SECONDS);
        maps.tick();
    }

    private PlayerChatEvent chat(String message) {
        PlayerChatEvent event = new PlayerChatEvent(player, message);
        events.onPlayerChat(event);
        return event;
    }

    private PlayerCommandPreprocessEvent command(String message) {
        PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(player, message);
        events.onPlayerCommandPreprocess(event);
        return event;
    }

    private void mapMode() throws Exception {
        start("spam-prevention: {enabled: {chat: false}}\n"
                + "captcha: {threshold: 2, code: {via: {map: true}, characters: 'Q'}}");
    }

    private void trigger() {
        assertFalse(chat("Hello").isCancelled());
        assertTrue(chat("HELLO").isCancelled());
        assertEquals("QQQQQ", guard.data().challenge("alice"));
    }

    @Test
    public void previewNeverCreatesAnItemOrWorldMapAndLeavesRealMapsAlone() throws Exception {
        inventory[0] = new ItemStack(Material.MAP, 1, (short) 13);
        mapMode();
        for (int i = 0; i < 2; i++) {
            if (i > 0) {
                assertFalse(chat("new message").isCancelled());
            }
            trigger();
            finishRender();
            assertEquals(128, ImageIO.read(png.toFile()).getWidth());
            assertEquals(1, preview.slot);
            assertNull(inventory[1]);
            assertEquals(128, preview.columns);
            assertTrue(chat("qqqqq").isCancelled());
            assertNotNull(guard.data().challenge("Alice"));
            PlayerChatEvent success = chat("QQQQQ");
            assertTrue(success.isCancelled());
            assertEquals("", success.getMessage());
            assertNull(guard.data().challenge("Alice"));
            assertEquals(13, inventory[0].getDurability());
            assertNull(inventory[1]);
            assertEquals(-1, preview.slot);
            assertEquals(256, preview.columns);
            finishRender();
            assertFalse(Files.exists(png));
        }
        assertFalse(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
    }

    @Test
    public void onlyExactChatAnswersCanSolveAMapChallenge() throws Exception {
        mapMode();
        permissions.add("chatguard.staff");
        trigger();
        finishRender();
        String prefix = "§9» §7ChatGuard: ";
        assertTrue(messages.contains(prefix + "§7Captcha verification triggered."));
        assertTrue(messages.contains(prefix + "§fAlice §7triggered captcha verification."));
        for (String alias : Arrays.asList("cg", "chatguard")) {
            command.onCommand(player, null, alias, new String[] {"captcha", "QQQQQ"});
            assertEquals("QQQQQ", guard.data().challenge("Alice"));
            assertEquals(0, preview.slot);
        }
        for (String attempt : Arrays.asList("qqqqq", "code QQQQQ", "QQQQQ!", "Q QQQQ", "captcha QQQQQ")) {
            PlayerChatEvent rejected = chat(attempt);
            assertTrue(rejected.isCancelled());
            assertEquals("", rejected.getMessage());
            assertEquals("QQQQQ", guard.data().challenge("Alice"));
        }
        assertTrue(messages.contains(prefix + "§7Incorrect captcha code."));
        assertFalse(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        PlayerChatEvent accepted = chat("QQQQQ");
        assertTrue(accepted.isCancelled());
        assertEquals("", accepted.getMessage());
        assertNull(guard.data().challenge("Alice"));
        assertTrue(messages.contains(prefix + "§7Captcha verification passed."));
        assertNull(inventory[0]);
        finishRender();
        assertFalse(Files.exists(png));
        assertTrue(chat("hello").isCancelled());
        assertTrue(chat("QQQQQ").isCancelled());
        assertNull(guard.data().challenge("Alice"));
    }

    @Test
    public void privatePromptPreservesAmpersandsInTheActualAnswer() throws Exception {
        start("captcha: {enabled: true, code: {via: {map: false}}}");
        guard.data().setChallenge("Alice", "A&b&1");
        guard.resume(player);
        assertTrue(messages.contains("§9» §7Type only §bA&b&1 §7in chat. §fCase-sensitive!"));
        command.onCommand(player, null, "cg", new String[] {"captcha", "A&b&1"});
        assertEquals("A&b&1", guard.data().challenge("Alice"));
        assertTrue(chat("A&b&1").isCancelled());
        assertNull(guard.data().challenge("Alice"));
    }

    @Test
    public void openingChestEndsPreviewWithoutMintingReplacementsOrLeakingAnswerAfterPromotion() throws Exception {
        mapMode();
        trigger();
        finishRender();
        assertEquals(0, preview.slot);
        assertNull(inventory[0]);
        preview.containerOpen = true;
        maps.tick();
        preview.containerOpen = false;
        assertEquals(-1, preview.slot);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        messages.clear();
        assertTrue(chat("wrong").isCancelled());
        finishRender();
        assertNull(inventory[0]);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        permissions.add("chatguard.bypass");
        assertFalse(chat("ordinary chat").isCancelled());
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        PlayerChatEvent answer = chat("QQQQQ");
        assertTrue(answer.isCancelled());
        assertEquals("", answer.getMessage());
        assertNull(guard.data().challenge("Alice"));
        assertEquals(1, preview.slotUpdates);
        assertFalse(Files.exists(png));
    }

    @Test
    public void disablingCaptchaKeepsIssuedAnswersPrivateWithoutBlockingChat() throws Exception {
        mapMode();
        trigger();
        finishRender();
        guard.data().flush();
        maps.clear();
        messages.clear();

        start("captcha: {enabled: false, code: {via: {map: true}}}");
        assertTrue(messages.isEmpty());
        assertFalse(chat("ordinary chat").isCancelled());
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        PlayerChatEvent answer = chat("QQQQQ");
        assertTrue(answer.isCancelled());
        assertEquals("", answer.getMessage());
        guard.data().flush();
        assertNull(new PlayerData(temp.getRoot().toPath()).challenge("Alice"));
    }

    @Test
    public void fullInventoryFallsBackToPrivateChatWithoutLosingItems() throws Exception {
        Arrays.fill(inventory, new ItemStack(Material.STONE));
        mapMode();
        trigger();
        assertEquals(0, preview.slotUpdates);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        PlayerChatEvent wrong = chat("QQQQQ extra");
        assertTrue(wrong.isCancelled());
        assertEquals("", wrong.getMessage());
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        PlayerChatEvent answer = chat("QQQQQ");
        assertTrue(answer.isCancelled());
        assertEquals("", answer.getMessage());
        assertNull(guard.data().challenge("Alice"));
        for (ItemStack item : inventory) {
            assertEquals(Material.STONE, item.getType());
        }
    }

    @Test
    public void quitDuringRenderAndDeathReissueTheSameChallenge() throws Exception {
        mapMode();
        trigger();
        events.onPlayerQuit(new PlayerQuitEvent(player, ""));
        finishRender();
        assertNull(inventory[0]);
        assertFalse(Files.exists(png));
        guard.join(player);
        finishRender();
        assertEquals(0, preview.slot);
        assertNull(inventory[0]);
        ItemStack normalMap = new ItemStack(Material.MAP, 1, (short) 4);
        List<ItemStack> drops = new ArrayList<>(Arrays.asList(normalMap, new ItemStack(Material.DIRT)));
        new DeathEvents(maps).onEntityDeath(new EntityDeathEvent(player, drops));
        assertEquals(-1, preview.slot);
        assertEquals(2, drops.size());
        assertSame(normalMap, drops.get(0));
        events.onPlayerRespawn(new PlayerRespawnEvent(player, null, false));
        finishRender();
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        assertEquals(0, preview.slot);
        assertTrue(chat("QQQQQ").isCancelled());
    }

    @Test
    public void containerAlreadyOpenNeverReceivesAPreview() throws Exception {
        mapMode();
        preview.containerOpen = true;
        trigger();
        preview.containerOpen = false;
        finishRender();
        assertEquals(0, preview.slotUpdates);
        assertFalse(Files.exists(png));
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        assertTrue(chat("QQQQQ").isCancelled());
    }

    @Test
    public void clickResyncOnlyRefreshesTheSlotAndQuitClearsThePreview() throws Exception {
        mapMode();
        trigger();
        finishRender();
        preview.resync();
        preview.seconds = 1;
        maps.tick();
        assertEquals(0, preview.slot);
        assertNull(inventory[0]);
        assertEquals(128, preview.columns);
        events.onPlayerQuit(new PlayerQuitEvent(player, ""));
        finishRender();
        assertFalse(Files.exists(png));
        assertEquals(-1, preview.slot);
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        assertFalse(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
    }

    @Test
    public void previewExpiresOnceEvenAfterWrongAnswerAndRequiresCorrectCode() throws Exception {
        mapMode();
        trigger();
        finishRender();
        preview.seconds = 59;
        maps.tick();
        assertEquals(0, preview.slot);
        assertEquals(128, preview.columns);
        assertEquals(2, preview.slotUpdates);
        assertTrue(chat("wrong").isCancelled());
        preview.seconds = 60;
        maps.tick();
        finishRender();
        assertEquals(-1, preview.slot);
        assertFalse(Files.exists(png));
        assertEquals(1, messages.stream().filter(text -> text.contains("QQQQQ")).count());
        assertTrue(chat("wrong").isCancelled());
        finishRender();
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        assertEquals(2, preview.slotUpdates);
        assertTrue(chat("QQQQQ").isCancelled());
        assertNull(guard.data().challenge("Alice"));
    }

    @Test
    public void pendingPreviewExpiresWithoutDeliveringItLate() throws Exception {
        start("spam-prevention: {enabled: {chat: false}}\n"
                + "captcha: {threshold: 2, map-preview-seconds: 1, code: {via: {map: true}, characters: 'Q'}}");
        trigger();
        preview.seconds = 1;
        finishRender();
        finishRender();
        assertFalse(Files.exists(png));
        assertEquals(0, preview.slotUpdates);
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
    }

    @Test
    public void realPickupWinsEvenWhenOtherHotbarSlotsAreFree() throws Exception {
        mapMode();
        heldSlot = 5;
        trigger();
        finishRender();
        assertEquals(5, preview.slot);
        ItemStack pickup = new ItemStack(Material.DIAMOND, 3);
        inventory[5] = pickup;
        maps.tick();
        assertEquals(-1, preview.slot);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        assertTrue(chat("QQQQQ").isCancelled());
        assertSame(pickup, inventory[5]);
    }

    @Test
    public void fullHotbarAtDeliveryUsesTextEvenWithBackpackSpace() throws Exception {
        mapMode();
        trigger();
        Arrays.fill(inventory, 0, 9, new ItemStack(Material.DIRT));
        finishRender();
        assertEquals(0, preview.slotUpdates);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        assertNull(inventory[9]);
    }

    @Test
    public void realWorldIdsAndCarriedMapsHavePriorityOverPreview() throws Exception {
        mapMode();
        lastWorldMap = 7;
        inventory[0] = new ItemStack(Material.MAP, 1, (short) 15);
        trigger();
        finishRender();
        assertEquals(31, preview.id);
        maps.onMapInitialize(new MapInitializeEvent(stub(MapView.class, (key, values) -> (short) 16)));
        assertEquals(1, preview.slot);
        maps.onMapInitialize(new MapInitializeEvent(stub(MapView.class, (key, values) -> (short) 31)));
        assertEquals(-1, preview.slot);
        assertEquals(15, inventory[0].getDurability());
        assertEquals("QQQQQ", guard.data().challenge("Alice"));
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
    }

    @Test
    public void busyMapIdsFallBackWithoutTouchingTheWorld() throws Exception {
        mapMode();
        lastWorldMap = 255;
        trigger();
        finishRender();
        assertEquals(0, preview.slotUpdates);
        assertTrue(messages.stream().anyMatch(text -> text.contains("QQQQQ")));
        assertTrue(chat("QQQQQ").isCancelled());
    }

    @Test
    public void capsCountsOnlyCasedLettersAndIncludesBothThresholds() throws Exception {
        start("caps-prevention: {enabled: true}\nspam-prevention: {enabled: {chat: false}}");
        assertFalse(chat("HELLO !!! 123").isCancelled());
        assertFalse(chat("ABCDEFGhij").isCancelled());
        assertTrue(chat("ABCDEF").isCancelled());
        assertTrue(chat("§aÉBCDEFGH ij ! 123 中文").isCancelled());
        assertEquals(Arrays.asList("§9» §7Please use fewer capital letters.",
                "§9» §7Please use fewer capital letters."), messages);
        assertEquals(0, guard.data().strike("Alice"));
        assertTrue(mutes.isEmpty());
    }

    @Test
    public void capsOnlyAppliesToOrdinaryChatAndSupportsSilentCancellation() throws Exception {
        start("caps-prevention: {enabled: true, minimum-letters: 3, uppercase-percent: 100, warn-player: false}\n"
                + "filter: {enabled: {chat: false}}\nspam-prevention: {enabled: {chat: false}}");
        assertFalse(chat("AB").isCancelled());
        assertFalse(chat("HELLOa").isCancelled());
        assertTrue(chat("ABC").isCancelled());
        assertFalse(command("/HELLO").isCancelled());
        SignChangeEvent sign = new SignChangeEvent(null, player, new String[] {"ABC", "", "", ""});
        guard.sign(sign);
        assertFalse(sign.isCancelled());
        permissions.add("chatguard.bypass");
        assertFalse(chat("ABC").isCancelled());
        assertTrue(messages.isEmpty());
    }

    @Test
    public void capsPreservesContentPenaltiesAndPrivateCaptchaAnswers() throws Exception {
        start("caps-prevention: {enabled: true}\nspam-prevention: {enabled: {chat: false}}\n"
                + "filter: {rules: {blacklist: {terms: [blocked]}}}\n"
                + "captcha: {threshold: 2, code: {length: 6, characters: 'Q'}}");
        assertTrue(chat("BLOCKED").isCancelled());
        assertEquals(1, guard.data().strike("Alice"));
        assertEquals(Collections.singletonList("30m"), mutes);
        assertTrue(chat("SHOUTING").isCancelled());
        assertTrue(chat("SHOUTING").isCancelled());
        assertNull(guard.data().challenge("Alice"));
        assertFalse(chat("hello").isCancelled());
        assertTrue(chat("hello").isCancelled());
        assertEquals("QQQQQQ", guard.data().challenge("Alice"));
        PlayerChatEvent answer = chat("QQQQQQ");
        assertTrue(answer.isCancelled());
        assertEquals("", answer.getMessage());
        assertNull(guard.data().challenge("Alice"));
    }

    @Test
    public void capsDoesNotReplaceAnExistingCooldownWarning() throws Exception {
        start("caps-prevention: {enabled: true}\n"
                + "spam-prevention: {cooldown-ms: {chat: [60000, 0, 0, 0, 0, 0]}}");
        assertFalse(chat("hello").isCancelled());
        assertTrue(chat("SHOUTING").isCancelled());
        assertTrue(messages.get(0).contains("Please wait"));
        assertFalse(messages.contains(Messages.defaults().text("caps.warning")));
    }

    @Test
    public void capsPreventionIsOptInAndRejectsInvalidSettings() {
        assertFalse(new Settings(RulesTest.yaml("{}")).caps.blocks("SHOUTING"));
        for (String value : Arrays.asList("true", "{minimum-letters: 0}", "{minimum-letters: 101}",
                "{uppercase-percent: 0}", "{uppercase-percent: 101}", "{warn-player: 1}", "{enabled: 1}")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Settings(RulesTest.yaml("caps-prevention: " + value)));
        }
    }

    @Test
    public void disabledChatFilterLeavesSignPenaltiesAndColorsIntact() throws Exception {
        start("filter: {enabled: {chat: false}, rules: {blacklist: {terms: [blocked]}}}");
        assertFalse(chat("blocked").isCancelled());
        SignChangeEvent sign = new SignChangeEvent(null, player, new String[] {"ok", "blocked", "", ""});
        guard.sign(sign);
        assertTrue(sign.isCancelled());
        assertEquals(1, guard.data().strike("Alice"));
        assertTrue(mutes.isEmpty());
        assertEquals(Collections.singletonList("§9» §7Sign censored due to bad words."), messages);
    }

    @Test
    public void disabledSignFilterLeavesChatPenaltiesAndColorsIntact() throws Exception {
        start("filter: {enabled: {sign: false}, rules: {blacklist: {terms: [blocked]}}}\n"
                + "captcha: {enabled: false}\nspam-prevention: {enabled: {chat: false}}");
        SignChangeEvent sign = new SignChangeEvent(null, player, new String[] {"ok", "blocked", "", ""});
        guard.sign(sign);
        assertFalse(sign.isCancelled());
        assertTrue(chat("blocked").isCancelled());
        assertEquals(1, guard.data().strike("Alice"));
        assertEquals(Collections.singletonList("30m"), mutes);
        assertEquals(Collections.singletonList("§9» §7Message cancelled due to bad words."), messages);
    }

    @Test
    public void signsStrikeButOnlyChatMutesAndTierCapsAtFive() throws Exception {
        start("filter: {rules: {blacklist: {terms: [blocked]}}}\nspam-prevention: {enabled: {chat: false}}");
        SignChangeEvent sign = new SignChangeEvent(null, player, new String[] {"ok", "BLOCKED", "", ""});
        guard.sign(sign);
        guard.sign(sign);
        assertTrue(sign.isCancelled());
        assertEquals(1, guard.data().strike("Alice"));
        assertTrue(mutes.isEmpty());
        for (int i = 0; i < 6; i++) {
            assertTrue(chat("blocked").isCancelled());
        }
        assertEquals(Arrays.asList("1h", "2h", "4h", "8h", "24h", "24h"), mutes);
        assertEquals(5, guard.data().strike("Alice"));
        permissions.add("chatguard.bypass");
        assertFalse(chat("blocked").isCancelled());
        muted = true;
        assertTrue(chat("ok").isCancelled());
    }

    @Test
    public void preLoginChecksNamesAndPreservesEarlierDenials() throws Exception {
        start("filter: {rules: {blacklist: {terms: [alice]}}}");
        InetAddress address = InetAddress.getByName("192.0.2.10");
        PlayerPreLoginEvent blocked = new PlayerPreLoginEvent("Alice", address);
        events.onPlayerPreLogin(blocked);
        assertEquals(PlayerPreLoginEvent.Result.KICK_OTHER, blocked.getResult());

        PlayerPreLoginEvent banned = new PlayerPreLoginEvent("Alice", address);
        banned.disallow(PlayerPreLoginEvent.Result.KICK_BANNED, "Ban");
        events.onPlayerPreLogin(banned);
        assertEquals(PlayerPreLoginEvent.Result.KICK_BANNED, banned.getResult());
        assertEquals("Ban", banned.getKickMessage());

        PlayerPreLoginEvent allowed = new PlayerPreLoginEvent("Bob", address);
        events.onPlayerPreLogin(allowed);
        assertEquals(PlayerPreLoginEvent.Result.ALLOWED, allowed.getResult());
    }

    @Test
    public void loginHonorsToggleAndPreservesEarlierDenials() throws Exception {
        start("filter: {enabled: {name: false}, rules: {blacklist: {terms: [alice]}}}");
        PlayerLoginEvent allowed = new PlayerLoginEvent(player);
        guard.login(allowed);
        assertEquals(PlayerLoginEvent.Result.ALLOWED, allowed.getResult());
        start("filter: {rules: {blacklist: {terms: [alice]}}}");
        PlayerLoginEvent denied = new PlayerLoginEvent(player);
        denied.disallow(PlayerLoginEvent.Result.KICK_BANNED, "Ban");
        guard.login(denied);
        assertEquals("Ban", denied.getKickMessage());
        guard.login(allowed);
        assertEquals(PlayerLoginEvent.Result.KICK_OTHER, allowed.getResult());
        assertEquals(0, guard.data().strike("Alice"));
    }

    @Test
    public void ratesSurviveQuickReconnectAndAlreadyCancelledChatIsIgnored() throws Exception {
        start("spam-prevention: {rules-whitelist: {command: [help]}}");
        PlayerChatEvent prior = new PlayerChatEvent(player, "outside");
        prior.setCancelled(true);
        events.onPlayerChat(prior);
        assertFalse(chat("hello").isCancelled());
        assertTrue(chat("again").isCancelled());
        assertFalse(command("/cg").isCancelled());
        assertFalse(command("/HELP test").isCancelled());
        assertTrue(command("/cg").isCancelled());
        assertTrue(command("/other").isCancelled());
        assertTrue(messages.get(0).endsWith("before sending another message."));
        assertTrue(messages.get(1).endsWith("before running another command."));
        events.onPlayerQuit(new PlayerQuitEvent(player, ""));
        guard.join(player);
        assertTrue(chat("after").isCancelled());
        assertTrue(messages.stream().anyMatch(text -> text.startsWith("§9» §7Please wait §b")));
        assertTrue(command("/other").isCancelled());
    }

    @Test
    public void zeroDelayAndExemptCommandsDoNotConsumeTheNextCooldown() throws Exception {
        start("spam-prevention:\n  warn-player: false\n  rules-whitelist: {command: [help]}\n"
                + "  cooldown-ms: {chat: [0, 60000, 0, 0, 0, 0], command: [0, 60000, 0, 0, 0, 0]}");
        assertFalse(chat("hello").isCancelled());
        assertFalse(command("/cg").isCancelled());
        guard.data().setStrike("Alice", 1);
        assertFalse(command("/help").isCancelled());
        assertFalse(command("/cg").isCancelled());
        assertTrue(command("/cg").isCancelled());
        assertFalse(chat("hello again").isCancelled());
        assertTrue(chat("bye").isCancelled());
        assertTrue(messages.isEmpty());
    }

    @Test
    public void testCommandIsStaffOnlyAndSmartMatchesNeverPunishOrLog() throws Exception {
        start("history: {enabled: true}\n"
                + "filter: {smart: {enabled: true}, rules: {blacklist: {terms: [spam]}}}");
        Messages catalog = Messages.defaults();
        String[] args = {"test", "say", "s", "p", "a", "m"};
        permissions.add("chatguard.config");
        permissions.add("chatguard.captcha");
        command.onCommand(player, null, "cg", args);
        assertEquals(Collections.singletonList(catalog.text("command.denied")), messages);

        permissions.clear();
        permissions.add("chatguard.staff");
        messages.clear();
        command.onCommand(player, null, "cg", args);
        assertTrue(messages.contains(catalog.text("test.matched", "method", "smart", "match", "s p a m")));
        assertTrue(messages.contains(catalog.text("test.rule", "rule", "spam")));
        command.onCommand(player, null, "cg", new String[] {"test", "hello"});
        assertTrue(messages.contains(catalog.text("test.clean")));
        assertEquals(0, guard.data().strike("Alice"));
        assertTrue(mutes.isEmpty());
        assertNull(guard.data().challenge("Alice"));
        command.onCommand(player, null, "cg", new String[] {"history", "Alice"});
        assertTrue(messages.contains(catalog.text("history.empty", "player", "Alice")));
        disk.submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertFalse(Files.exists(temp.getRoot().toPath().resolve("log.txt")));
    }

    @Test
    public void historyCommandRequiresStaffAndShowsRecordedIncidentsOnlyWhenEnabled() throws Exception {
        start("history: {enabled: false}");
        Messages catalog = Messages.defaults();
        String[] args = {"history", "Alice"};
        permissions.add("chatguard.staff");
        command.onCommand(player, null, "cg", args);
        assertEquals(Collections.singletonList(catalog.text("history.disabled")), messages);

        permissions.clear();
        start("history: {enabled: true, include-content: true, page-size: 1}\n"
                + "filter: {rules: {blacklist: {terms: [blocked]}}}");
        assertTrue(chat("blocked").isCancelled());
        messages.clear();
        permissions.add("chatguard.config");
        command.onCommand(player, null, "cg", args);
        assertEquals(Collections.singletonList(catalog.text("command.denied")), messages);

        permissions.clear();
        permissions.add("chatguard.staff");
        command.onCommand(player, null, "cg", new String[] {"strike", "Alice", "2"});
        messages.clear();
        command.onCommand(player, null, "cg", args);
        assertTrue(messages.contains(catalog.text("history.title", "player", "Alice", "page", 1, "pages", 2)));
        String strike = ChatColor.stripColor(String.join(" ", messages));
        assertTrue(strike.contains("Strike S1 -> S2 by Alice"));
        assertFalse(messages.contains(catalog.text("history.content", "content", "blocked")));

        messages.clear();
        command.onCommand(player, null, "cg", new String[] {"history", "ALICE", "2"});
        assertTrue(messages.contains(catalog.text("history.title", "player", "Alice", "page", 2, "pages", 2)));
        String incident = ChatColor.stripColor(String.join(" ", messages));
        assertTrue(incident.contains("#") && incident.contains("Chat Filter"));
        assertTrue(messages.contains(catalog.text("history.content", "content", "blocked")));
    }

    @Test
    public void olderPermissionGrantsKeepTheirOriginalScope() throws Exception {
        start("captcha: {enabled: true}");
        permissions.add("chatguard.config");
        assertTrue(Permissions.canManage(player));
        assertFalse(Permissions.receivesAlerts(player));
        assertFalse(Permissions.isStaff(player));
        assertFalse(Permissions.bypasses(player));

        permissions.clear();
        permissions.add("chatguard.captcha");
        assertTrue(Permissions.receivesAlerts(player));
        assertFalse(Permissions.canManage(player));
        assertFalse(Permissions.isStaff(player));
        assertFalse(Permissions.bypasses(player));
    }

    @Test
    public void staffDoesNotImplyBypassAndLegacyAlertsCannotChangeStrikes() throws Exception {
        start("captcha: {enabled: false}");
        String[] args = {"strike", "ALICE", "2"};
        permissions.add("chatguard.captcha");
        command.onCommand(player, null, "cg", args);
        assertEquals(0, guard.data().strike("Alice"));
        permissions.add("chatguard.staff");
        command.onCommand(player, null, "cg", args);
        assertEquals(2, guard.data().strike("Alice"));
        assertFalse(Permissions.bypasses(player));
    }
}
