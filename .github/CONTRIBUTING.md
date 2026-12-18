# Contributing to ChatGuard

## Build and test

Use JDK 8 and run the Gradle wrapper from the repository root. The [build](../build.gradle) uses the CraftBukkit 1060 and Essentials JARs in [libs](../libs).

| Task | Windows PowerShell | Linux or macOS |
| --- | --- | --- |
| Run the JUnit suite | `.\gradlew.bat test` | `./gradlew test` |
| Build and run all tests | `.\gradlew.bat clean build` | `./gradlew clean build` |
| Refresh guide search and reference pages | `.\gradlew.bat indexGuide` | `./gradlew indexGuide` |
| Export the single-file guide | `.\gradlew.bat guideHtml` | `./gradlew guideHtml` |

After editing the feature pages or `docs/configuration.md`, run `indexGuide`. Include the refreshed `docs/guide-index.js` and `docs/reference.html` in your commit. The portable copy in `build/docs/` is a release attachment.

For changes to Bukkit events, commands or inventories, test on a local CraftBukkit 1060 server for Minecraft Beta 1.7.3. Stop the server, copy the JAR from `build/libs/` into `plugins/` and start the server. Check `/cg about` for the expected version.

The default blacklist is empty. To check filtering, add `spam` to `filter.rules.blacklist.terms` in `plugins/ChatGuard/config/config.yml`. Run `/cg reload` and `/cg test spam` as staff. Then send `spam` from a non-operator account without `chatguard.bypass` and confirm the message is blocked.

## Code conventions

- Keep the root package `io.github.alx.chatguard`. Group related behavior by responsibility and keep mutable player state scoped to the plugin lifecycle.
- Use four spaces, descriptive names and explicit imports. Document version-specific behavior where the reason is easy to miss.
- Keep Bukkit world, inventory and player operations on the server thread. Pass copies of the required data to background workers.
- Validate settings and compile patterns on load. Avoid repeated parsing and file access in chat and command handlers.
- Add a [regression test](../src/test/java/io/github/alx/chatguard) for each bug fix. Keep the [configuration files and plugin metadata](../src/main/resources) in sync with the [README](../README.md).

## Submit a change

Fork the repository and open a pull request against `master`. Contributors with write access may commit directly. Maintainers merge each approved pull request as a single commit.

Describe the behavior change, any new settings or permissions, and how you tested it. Leave webhook URLs, player data and server logs out of commits and screenshots.

For optional credit in `/cg about`, add your name alongside `moderator_man` under `about.contributors` in [messages.yml](../src/main/resources/messages.yml).

ChatGuard uses the [GNU GPL v3](../LICENSE).
