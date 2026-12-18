# Configuration

[ChatGuard](../README.md) keeps its settings under `plugins/ChatGuard/config/`. Edit the copies on your server. The links below open the bundled defaults.

| File | Settings |
| --- | --- |
| [`config.yml`](../src/main/resources/config.yml) | [Filter rules](#filter-rules), [capital letters](#capital-letters), [strike decay](#strike-decay), [cooldowns](#strike-tiers-and-cooldowns), [CAPTCHA](#captcha), [history and logs](#history-and-logs) |
| [`messages.yml`](../src/main/resources/messages.yml) | [Player messages, command replies and map labels](#messages), [language files](#language-files) |
| [`discord.yml`](../src/main/resources/discord.yml) | [Discord notifications, privacy and retries](#discord) |

Run `/cg reload` after saving. If validation fails, the previous settings stay active. Check the server log for the affected file or key. If a player data save is in progress, retry the reload shortly. A repeated YAML key or a value in place of a required section fails validation. ChatGuard also checks cooldown values and smart matching options while those checks are off.

The following blocks show individual sections of `config.yml`. Keep each section at the top level and edit existing keys in place. Use spaces for indentation, unquoted `true` or `false` for switches and quotes around colors, codes and patterns.

```yaml
miscellaneous:
  language: default
  audio-cues: true
  check-updates: true
```

`language` selects the server’s [message file](#language-files). `audio-cues` controls sounds for filter violations and CAPTCHA feedback. With `check-updates: true`, ChatGuard checks GitHub once in the background at startup. It reports newer releases without downloading them. A missing repository, unavailable release or network failure leaves moderation running. Set it to `false` before startup to skip the check.

## Filter rules

**The default blacklist is empty.** Choose which channels to check under `filter.enabled` and add words or patterns under `filter.rules.blacklist`. ChatGuard checks sign lines together, separated by spaces. A name match prevents the player from joining.

```yaml
filter:
  enabled:
    chat: true
    sign: true
    name: true
  smart:
    enabled: false
    separators: true
    repeated-letters: true
    leetspeak: true
    minimum-length: 3
  warn-player: true
  strike-decay:
    enabled: false
    interval: 7d
  log:
    console: true
    local-file: true
  auto-mute:
    enabled: true
    duration: ["30m", "1h", "2h", "4h", "8h", "24h"]
  rules:
    whitelist:
      terms: []
      regex: []
    blacklist:
      terms: []
      regex: []
```

### How matching works

ChatGuard ignores case, removes matches from the whitelist and checks the remaining text in this order.

1. **Terms** match complete words separated by whitespace. A blacklist term of `spam` matches `SPAM` but misses `spam!` with smart matching off.
2. **Regex** uses Java regular expressions in list order. Single quotes preserve backslashes in YAML. For example, `regex: ['\bpromo\d+\b']` matches `promo42`.
3. **Smart matching** checks alphabetic blacklist terms when `smart.enabled` is on. `minimum-length` applies to the listed term and accepts 2–100 letters. The individual switches control separators, repeated letters and common letter substitutions. A match needs at least one actual letter. A repeated letter in the rule itself still counts, and smart matches cannot span a removed exception.

Whitelist terms use word boundaries. A whitelist match removes just that portion from the check. Other text in the same message can still trigger a rule. The original message stays intact.

### Test a rule

Set `filter.rules.blacklist.terms` to `["spam"]`, set `filter.smart.enabled` to `true` and run `/cg reload`. With the three smart options enabled, try these examples.

| Command | What it checks |
| --- | --- |
| `/cg test s.p.a.m` | Separators |
| `/cg test spaaam` | Repeated letters |
| `/cg test sp4m` | Leetspeak |

`/cg test <message>` privately shows the matching method, matched text and rule. For a labeled regex it also shows the underlying expression. It runs the configured rules even if chat filtering is off. ChatGuard applies no penalty and records no incident. The command requires `chatguard.staff`, operator status or console access.

## Capital letters

This section shows the defaults. To block all-caps or mostly uppercase chat, set `caps-prevention.enabled` to `true` and run `/cg reload`.

```yaml
caps-prevention:
  enabled: false
  minimum-letters: 6
  uppercase-percent: 80
  warn-player: true
```

Both limits are inclusive and accept whole numbers from 1 to 100. Only letters with an uppercase or lowercase form count. When enabled at these thresholds, `HELLO THEre!` has eight uppercase letters out of ten and is blocked. `GG!` is too short. Set `uppercase-percent: 100` for fully uppercase messages only.

The check is off by default. When enabled it runs after cooldowns and blacklist rules, before repeated-message detection. CAPTCHA answers, commands, signs and players with bypass skip the caps check. A caps block alone adds no strike or mute. Set `warn-player: false` to block silently or customize `caps.warning` in the active [message file](#language-files).

## Strike tiers and cooldowns

Players start at tier 0. Blacklist matches in chat and on signs increase strikes, up to 5. Only a chat blacklist match can trigger an [automatic mute](#automatic-mutes). ChatGuard uses the tier **before** the violation to select the mute duration. With Essentials and the default settings, a blocked chat message at tier 0 triggers a 30-minute mute and moves the player to tier 1.

| Current tier | Chat cooldown | Command cooldown | Auto-mute duration |
| ---: | ---: | ---: | ---: |
| 0 | 1,000 ms | 1,000 ms | 30 minutes |
| 1 | 2,000 ms | 2,000 ms | 1 hour |
| 2 | 3,000 ms | 3,000 ms | 2 hours |
| 3 | 4,000 ms | 4,000 ms | 4 hours |
| 4 | 5,000 ms | 5,000 ms | 8 hours |
| 5 | 6,000 ms | 6,000 ms | 24 hours |

Each cooldown list and `filter.auto-mute.duration` needs six entries in tier order, starting at 0. Check a player's tier with `/cg strike Alex` or change it with `/cg strike Alex 2`. Names are case-insensitive.

```yaml
spam-prevention:
  enabled:
    chat: true
    command: true
  warn-player: true
  cooldown-ms:
    chat: [1000, 2000, 3000, 4000, 5000, 6000]
    command: [1000, 2000, 3000, 4000, 5000, 6000]
  rules-whitelist:
    command: []
```

Chat and commands have separate timers. Set one tier to `0` to remove its delay, or turn off a whole timer under `enabled`. A message that passes the cooldown check starts the timer before blacklist, caps and repeat detection. An early retry leaves the clock alone. The next attempt uses the current strike tier, so a blocked message can increase the wait. A quick reconnect preserves an active cooldown even if the player changes name capitalization.

- List exempt command names without the slash, for example `command: ["help", "spawn"]` under `rules-whitelist`. The match ignores case and command arguments.
- `spam-prevention.warn-player` shows how much time remains. `filter.warn-player` controls the warning after a blocked message or sign. Both switches leave enforcement in place.

### Strike decay

Set `filter.strike-decay.enabled: true` to remove one strike per full interval without another chat or sign blacklist violation. Set `filter.strike-decay.interval` to a positive [duration](#automatic-mutes) such as `7d` or `12h`. With the seven-day interval, a player at tier 3 reaches tier 2 after seven days, tier 1 after fourteen and tier 0 after twenty-one. Offline time and server downtime count.

A new violation starts a fresh interval even at tier 5. Setting a tier manually also restarts the timer. Caps warnings, cooldowns and CAPTCHA requests leave it alone. Expiring a strike leaves existing Essentials mutes in place.

Decay starts disabled. Existing numeric strikes get a full interval when you enable it. Turning decay off preserves current tiers and removes their timers. Enabling it again starts fresh intervals.

### Automatic mutes

Auto-muting requires a compatible version of Essentials, such as [Essentials 2.5.8](../libs/Essentials.jar). Without it, filtering and strikes still work. Set `filter.auto-mute.enabled` to `false` to turn off new automatic mutes. Existing Essentials mutes still apply. Successful automatic mutes broadcast the player and duration. A muted player attempting to chat sees the time left or a general mute notice.

Use positive durations such as `"30m"` or `"1h 30m"`. Combine units from largest to smallest using `y` for years, `mo` for months, `w` for weeks, `d` for days, `h` for hours, `m` for minutes and `s` for seconds.

## CAPTCHA

After the configured number of consecutive matching messages, ChatGuard cancels the last message and asks the player to verify. With the defaults, the fifth matching message triggers the check. The minimum threshold is `1`, which challenges every qualifying message.

```yaml
captcha:
  enabled: true
  threshold: 5
  map-preview-seconds: 60
  code:
    characters: "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789!@#$%&"
    length: 5
    via:
      map: true
  appearance:
    theme: random
    font: Monospaced
    font-size: 44
    code-color: "#000000"
    lines:
      count: 5
      width: 1.35
      opacity: 65
      color: "#73808F"
  log-console: true
  rules-whitelist:
    terms: []
    regex: []
```

ChatGuard checks messages that pass cooldown, blacklist and caps checks. It ignores case, removes CAPTCHA whitelist matches and trims surrounding whitespace. Empty results are skipped. There is no time limit between qualifying repeats. Solving a challenge keeps the count in the same session. A different qualifying message starts a new sequence. Leaving or a successful `/cg reload` clears the count.

### Delivering the code

- With `code.via.map: true`, ChatGuard shows a private preview in an empty hotbar slot, preferring the selected slot. The preview creates no inventory item and consumes no world map ID. Existing maps stay untouched.
- Set `code.via.map` to `false` for private text prompts. ChatGuard also uses text if the hotbar is full, even with other inventory space, or if it cannot safely display the preview. If every preview ID (7, 15, 31, 63, 127 and 255) is already used by the server or carried by the player, ChatGuard uses text instead of creating a map.
- Set `captcha.map-preview-seconds` to 1–600 seconds. The default is 60. The timer starts when the preview is requested, including render time. Expiry, opening another container or filling the preview slot with a real item switches to private text with the same code. A wrong answer never extends the timer.
- Set `code.length` to 1–64. Use a nonempty `code.characters` string containing characters the Beta client can send in chat. Spaces and `/` are excluded.
- Unsolved challenges survive preview expiry, reconnects, respawns and reloads. Changing the alphabet or length affects newly issued codes. Rejoining, respawning or reloading can start a fresh preview for the same challenge.

Both delivery options accept **only the case-sensitive code in normal chat**. For a challenge showing `R4p7K`, the entire message is `R4p7K`. ChatGuard intercepts attempts before broadcast. If verification is disabled or a player gains bypass while a challenge is active, the exact pending answer is still kept private. Other messages return to normal processing.

### Map appearance

| Setting under `captcha.appearance` | Accepted values |
| --- | --- |
| `theme` | `random`, `moonlight`, `sunrise` or `alpine` |
| `font` | A Java font family such as `Monospaced` (default) or a font installed on the server. The exact appearance can vary by system. |
| `font-size` | Maximum size from 12 to 48. Long codes shrink to fit. |
| `code-color`, `lines.color` | Quoted hex colors such as `"#73808F"` |
| `lines.count` | 0–12. Set to 0 to hide the lines. |
| `lines.width` | 0.25–3 pixels |
| `lines.opacity` | 0–100 percent |

Edit `captcha.map-header` and `captcha.map-footer` in [messages.yml](#messages) to change the labels.

### Other situations

| Situation | What happens |
| --- | --- |
| The player types the wrong code, changes capitalization or adds extra words | ChatGuard keeps the attempt private. The code and the preview timer stay the same. |
| The image is still being prepared | Another incorrect answer produces a reminder. The existing request stays in the queue. |
| The last hotbar slot fills before delivery or an item fills the preview slot | The player keeps the item and receives the code privately. |
| The player opens a chest or another container | The preview closes and ChatGuard sends the same code privately. There’s no map to transfer, drop or duplicate. |
| The player leaves the preview open | After [60 seconds by default](#delivering-the-code), the preview closes and the same code appears in private chat. Verification still applies. |
| The player disconnects, dies or the plugin reloads | The challenge stays active. The player can answer with the same code after rejoining, respawning or reloading. |

## History and logs

```yaml
history:
  enabled: true
  max-entries: 1000
  page-size: 5
  include-content: true
```

History is enabled by default. ChatGuard records blocked chat, signs, rejected names, CAPTCHA triggers and manual strike changes in `data/history.yml`. Use `/cg history Alex` for the latest entries or `/cg history Alex 2` for the next page. This command requires `chatguard.staff`, operator status or console access. History times use the server’s time zone. Discord’s `utc-timezone` setting affects only the embed footer.

- `max-entries` sets a shared limit **across all players**. Choose 1–10,000 entries. Lowering the limit removes the oldest entries first. `page-size` accepts 1–10 entries per page.
- Each entry includes the server's local time, incident ID, player, action and summary. The same ID appears in the corresponding console and file entries and Discord footer when those outputs are enabled.
- The default `include-content: true` stores and displays triggering text. Keep the history file private. Player messages may contain personal information. History has no separate IP, CAPTCHA answer or regex fields. Turning content off stops saving new text and hides existing text without erasing it.

Other logs have independent controls.

| Setting | Output |
| --- | --- |
| `filter.log.console` | Blocked chat, sign and name content in the server console |
| `filter.log.local-file` | Blocked chat and sign text, time, player and available IP address in `plugins/ChatGuard/log.txt` |
| `captcha.log-console` | CAPTCHA triggers and successful verifications in the server console |

The history limit applies only to `history.yml`. Review the local file and [Discord settings](#discord) separately if you want to limit stored or shared information.

## Messages

Edit `config/messages.yml` or the [selected language file](#language-files) to change player prompts and command replies. You can keep only the keys you customize. Missing keys use the [bundled messages](../src/main/resources/messages.yml).

```yaml
marker: "&9» "
prefix: "%marker%&7ChatGuard: "

filter:
  chat: "%prefix%&7Please keep chat friendly."

captcha:
  alert: "%prefix%&f%player% &7triggered captcha verification."
  text: "%marker%&7Type only &b%code% &7in chat. &fCase-sensitive!"
```

Keep trailing spaces **inside** the quotes. `%marker%` adds the blue `»` at the far left. `%prefix%` includes the marker and the plugin name. Set `marker: ""` to hide the arrow everywhere it is referenced. Set `prefix: ""` to hide the full prefix on messages that use it. The defaults use light gray `&7` for commands and everyday messages, white `&f` for descriptions and important details, blue `&9` for separators and aqua `&b` for codes and durations. Beta supports `&0` through `&f`. Console output and map labels use plain text.

Use `%marker%` or `%prefix%` in any message. The prefix accepts only `%marker%`. The marker accepts no placeholders. Each message accepts the other named placeholders in its bundled template. Keep `%code%` in both `captcha.text` and `captcha.long-code`. Values such as a username or a code containing `&a` are inserted literally. Unknown keys and invalid placeholders cause validation to fail.

<details>
<summary>Message keys by section</summary>

| Section | Keys |
| --- | --- |
| `captcha` | `triggered`, `active`, `passed`, `incorrect`, `alert`, `preparing`, `preparing-again`, `map`, `text`, `long-text`, `long-code`, `map-header`, `map-footer` |
| `filter` | `chat`, `sign`, `name`, `broadcast`, `expires`, `muted` |
| `spam` | `chat`, `command` |
| `caps` | `warning` |
| `discord` | `disabled` |
| `help` | `title`, `help`, `about`, `staff`, `reload`, `view`, `set`, `test`, `history` |
| `about` | `title`, `description`, `website`, `authors`, `contributors` |
| `command` | `denied`, `reloaded`, `failed` |
| `strike` | `usage`, `missing`, `view`, `input`, `range`, `changed` |
| `test` | `usage`, `clean`, `matched`, `rule`, `expression` |
| `history` | `usage`, `disabled`, `empty`, `title`, `entry`, `content` |

</details>

### Language files

Choose one language for the whole server in `config.yml`. With `miscellaneous.language: default` or no language setting, ChatGuard reads your existing `config/messages.yml`.

1. Create a UTF-8 file under `config/languages/` using a language and region code, such as `es-ES.yml`. Start with [the English template](../src/main/resources/messages.yml) or just the keys you want to translate.
2. Set `language: es-ES` under `miscellaneous`. Leave off the extension.
3. Run `/cg reload`. A missing translation file or invalid placeholder fails the reload and keeps the previous settings active.

For example, this `config/languages/es-ES.yml` changes the caps warning and uses the bundled English messages for everything else.

```yaml
caps:
  warning: "%marker%&7Usa menos mayúsculas, por favor."
```

Select `en-US` to use the separate English template. ChatGuard creates it if missing. Switch back to `default` to restore your original customized messages. Choose characters the Beta client’s font can display.

## Discord

Discord notifications start disabled. In `config/discord.yml`, set `webhook-url` to the HTTPS webhook URL for a private staff channel. Select events under `embed-log.type`, review the data they will send and run `/cg reload`. Keep the URL private.

> [!IMPORTANT]
> Send alerts only to a **staff-only channel** that regular players cannot access. Embeds can contain personal information. A freshly generated file has `ip-address: true`. Set it to `false` to omit the IP field. Anyone with channel access can reveal spoilers. Keep `captcha-code: false` to omit active answers.

<details>
<summary>Default discord.yml with all four embed styles</summary>

```yaml
webhook-url: ""

retry:
  max-retries: 2
  max-delay-ms: 5000

embed-log:
  type:
    chat: false
    sign: false
    name: false
    captcha: false
  optional:
    censor: true
    data:
      ip-address: true
      timestamp: true
      utc-timezone: true
      captcha-code: false

customize:
  player-avatar: "https://minotar.net/avatar/%player%.png"
  type:
    chat:
      color: "#6C3641"
      webhook:
        name: "ChatGuard"
        icon: "https://raw.githubusercontent.com/alx-mp4/ChatGuard/refs/heads/master/assets/ChatGuard-Logo.png"
    sign:
      color: "#794A38"
      webhook:
        name: "ChatGuard"
        icon: "https://raw.githubusercontent.com/alx-mp4/ChatGuard/refs/heads/master/assets/ChatGuard-Logo-Gold.png"
    name:
      color: "#7D6337"
      webhook:
        name: "ChatGuard"
        icon: "https://raw.githubusercontent.com/alx-mp4/ChatGuard/refs/heads/master/assets/ChatGuard-Logo-Yellow.png"
    captcha:
      color: "#523F7A"
      webhook:
        name: "ChatGuard"
        icon: "https://raw.githubusercontent.com/alx-mp4/ChatGuard/refs/heads/master/assets/ChatGuard-Logo-Dark-Purple.png"
```

</details>

### Events and visibility

The embed author identifies the player. Chat and sign alerts underline the matched text in a blockquote. Inline fields show the strike change, such as `0 → 1` or `5 (max)`, and the match type (`Term`, `Regex` or `Smart`).

| Key under `embed-log.type` | Embed title | Details |
| --- | --- | --- |
| `chat` | Chat message blocked | Quoted message, strikes, match and mute duration if applied |
| `sign` | Sign edit blocked | Quoted sign text, strikes and match |
| `name` | Username rejected | Username in the author line and match type. No blockquote. |
| `captcha` | Verification required | Quoted message and repetition count |

With `embed-log.optional.censor: true`, the Trigger (matched rule), IP and Code fields each have their own spoiler when present. ChatGuard also masks recognized copies of the player's address in the quote. The username and remaining text stay visible. Review both before sharing screenshots.

Under `embed-log.optional.data`, `ip-address` includes the IP field and `captcha-code` includes the active verification answer. An unknown address appears as `Unavailable`.

### Footer timestamps

The footer shows the ChatGuard version and, when [history](#history-and-logs) is enabled, the incident ID. Set these options under `embed-log.optional.data` in `discord.yml`.

| `timestamp` | `utc-timezone` | What staff see |
| --- | --- | --- |
| `true` | `true` | The same time for everyone, such as `2026-05-04 19:12:00 UTC`. This is the default. |
| `true` | `false` | Discord formats the incident time in each viewer’s local time zone. |
| `false` | Either | The footer omits the time. |

Existing files without `utc-timezone` default to UTC. Run `/cg reload` after editing the file. The change applies to new alerts only. Discord controls the post time beside the sender’s name separately.

### Appearance and delivery

New installations use `"ChatGuard"` as the sender for all four events. Existing files retain custom names. To switch, set `customize.type.<event>.webhook.name` to `"ChatGuard"` for each event and run `/cg reload`. This changes the display name on new alerts. The webhook's name in Discord and each event's color and icon stay unchanged.

- `customize.player-avatar` replaces `%player%` with the username. Use `""` to omit the avatar.
- Under `customize.type`, each event accepts a quoted `"#RRGGBB"` color and a `webhook.icon` URL. An empty icon omits the override. The default stripe uses the midtone of the matching avatar background.
- `retry.max-retries` allows 0–5 extra attempts for HTTP 429, 500, 502, 503 and 504. Set it to 0 to disable retries. The default allows three attempts in total.
- `retry.max-delay-ms` sets the maximum wait per retry. Choose a cap from 250 to 30,000 ms. ChatGuard honors `Retry-After` and, for HTTP 429, falls back to `X-RateLimit-Reset-After`. An invalid or excessive wait stops retries for that notification. Without either header, waits start at 250 ms and double up to the configured limit.

Delivery runs in the background with a 3-second connection timeout and a 5-second read timeout. ChatGuard skips redirects and avoids retrying connection failures and timeouts because the original message may already have arrived. If the queue fills, the server logs a warning and skips the new notification.

### Invalid webhooks

If any alerts are enabled with a missing or invalid URL, or the webhook returns HTTP 401, 403, 404 or 410, ChatGuard stops Discord delivery and sets enabled switches under `embed-log.type` to `false`. A console warning and a private `discord.disabled` message notify operators and staff once. If nobody on staff is online, the notice survives `/cg reload` while alerts remain off. Enabling a valid webhook before staff join clears the pending notice. Other moderation and logging continue.

ChatGuard leaves newer edits to `discord.yml` untouched. If it cannot safely save the reset, the console explains that the file needs attention. Check the URL and channel permissions, turn the desired event types back on and run `/cg reload`. Rate limits, payload errors, connection failures and temporary Discord outages leave the settings enabled.

## Player data and temporary files

Paths below are relative to `plugins/ChatGuard/`. Use the strike command for live changes. Stop the server before editing player data directly so pending saves cannot overwrite your changes.

| Path | Contents |
| --- | --- |
| `data/strikes.yml` | Player tiers from 0 to 5. With decay enabled, nonzero entries store the tier and the interval start time together. |
| `data/captchas.yml` | Active, case-sensitive verification codes. Duplicate player names with different capitalization prevent loading. Codes longer than 64 use private chat. |
| `data/history.yml` | Moderation records saved when history is enabled. Disabling history leaves previously saved records on disk. |
| `maps/captcha-<player>.png` | Temporary 128 × 128 image for an active CAPTCHA preview. ChatGuard removes the image when the preview ends. |

Keep these files private. Both the temporary images and `captchas.yml` can contain active verification codes.

## Upgrading

Keep your existing 6.x configuration and add the sections you want to use. Back up `plugins/ChatGuard/` before editing older data files. When migrating a rule list, move its entries into the new section before removing the old one. A present but empty modern section can take precedence over older entries.

| Older format | Current behavior |
| --- | --- |
| `captcha.appearance.font: atkinson` | Uses Java’s bold `Monospaced` font. No additional font files are required. |
| No CAPTCHA delivery key | Uses private chat. Add `captcha.code.via.map: true` using the nested [CAPTCHA example](#captcha) to enable maps. |
| Older CAPTCHA prompts in `messages.yml` | ChatGuard ignores the retired command and help entries. If you customized the prompts, ask players to type only the code in ordinary chat, matching capitalization. |
| Six values keyed by `s0` through `s5` | Still accepted for cooldowns and mute durations in any key order. All six keys are required. |
| `filter.essentials-mute` | Supplies `enabled` and `duration` when the corresponding `filter.auto-mute` setting is missing. |
| `filter.rules.terms.blacklist` and `filter.rules.regex` | Read when `filter.rules.blacklist` is absent. A list directly under `blacklist` accepts regex strings or `[expression, label]` pairs. |
| `filter.rules.terms.whitelist` and `captcha.whitelist` | Read as regex lists when the corresponding `filter.rules.whitelist` or `captcha.rules-whitelist` section is absent. Plain lists at the current paths also use regex. |
