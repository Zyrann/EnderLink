# EnderLink development report

**December 7, 2026 · 0.4.28-dev · Windows x64**

This report covers the work after the [Phase 3 report](phase-3-report.md) through 0.4.28-dev. It also identifies the Phase 3 features included in the Git update, since the previous remote commit ended at Phase 2. EnderLink targets Minecraft Java 1.21.1 on Java 21 with Fabric. Hosts and guests need the same EnderLink JAR, Steam accounts that are friends, and compatible required mods. Their Fabric Loader versions may differ.

## Title screen and pause menu

- Replaced the old title-screen entry with **Host** above **Friends** on the right. Wide windows show labels and matching teal icons. Narrow windows use icon-only controls with tooltips. EnderLink checks existing menu widgets and repositions its controls when another mod arranges the menu later. This addresses the reported overlap with **Singleplayer**.
- Centered the right-side stacks vertically. The Host icon went through several revisions, from a door and house to a broadcast symbol and finally a globe. Both menus use the globe.
- Replaced the large **Share world**, **EnderLink**, and **EnderLink World** pause buttons with compact globe, Friends, and world-controls icons. The globe is for the local singleplayer world. The world-controls icon is available in a managed world or as an EnderLink guest.
- Added raised buttons, consistent teal lettering and icons, hover and keyboard-focus transitions, short opening fades, tab transitions, and a clearer selected-tab indicator. Removed the purple styling and corrected text, icon, and row alignment. The world picker's background begins dimming before the panel arrives, and the picker covers Minecraft's title controls where they overlap.

## Hosting and world setup

- **Host** on the title screen opens a searchable list of saved worlds with thumbnails, save names and versions, and a **Create new world** option. The list scrolls, and the selection outline stays inside it. **Next** opens setup for the selected save.
- **Members**, **General**, and **Packs** share one setup screen. A folder icon opens the save directory. The host has a gold crown beside their Steam name. Member rows show Steam avatars or a placeholder and a green or red presence dot. The sidebar shows red **Offline**, green **Online**, **Host n/a** while offline, and the Minecraft **Version**. The separate EnderLink version row and Game Rules tab were removed.
- **General** allows world-name editing and shows read-only game mode, difficulty, and cheats. An open world is renamed through its live save properties on the integrated server thread. The title-screen flow uses the normal save session. **General → Advanced** in an open world retains join protection, required-mod review, and dragged resource pack support.
- The pause-menu globe opens the same setup for the current world, bypassing the saved-world picker. **Start hosting** resumes gameplay. Once sharing begins, the tooltip changes to **Manage hosting**, and the setup shows the running state and **Stop hosting**. Stop sharing before changing settings for another session. The duplicate hosting control was removed from Social.
- Member-based hosting saves the approved Steam friends with the world. Members can join whenever it is shared, subject to the world's password. Starting a session queues one invite per member and sends it when Steam reports the friend online during that session. Membership changes apply on the next hosting session.

## Friends, chat, groups, and invitations

- Removed join codes and the copy and enter-code controls. Steam friendship provides discovery and admission. The hosting policy determines whether members can join directly or guests need an invitation. Guests can request access when the policy allows it, and hosts can approve, decline, or send a direct invite.
- Reworked Social into **Chat** and **Friends**. Chat lists opened conversations, messages, and world activity. Friends shows the Steam roster in a full-width list, with an inline message icon and available world actions. Removed the world picker, separate Inbox, and the right-side detail pane on the Friends tab. Search and scrolling replace page buttons.
- Invitations and requests appear in Chat. In-game prompts let players respond and join directly. Dismissing the prompt keeps the invitation in the conversation until expiry. An invite can show a toast when the current screen cannot safely be replaced.
- Added private Steam-friend messages, mute and unmute, a working composer, Enter to send, and offline drafts. Back, search, open chat, mute, and send use icons. Opened direct chats and unsent drafts are restored per Steam account across restarts and EnderLink updates.
- Added **Make Group** for the creator and up to seven online Steam friends. Invitees can accept or decline in Chat. The creator's active client handles group delivery and closure. Message history, groups, and mute state are held for the current Minecraft session. Social uses Steam's roster.

## Joining, mod compatibility, and resource packs

- Removed the generic join-options screen. **Join world** starts connecting immediately. A password-only prompt appears after the host requires a password or rejects an entry. A separate pack prompt appears only when a compatible host offers packs. Guests can use or skip them. The pre-login exchange waits for a choice before proceeding to Minecraft login or transmitting the archive.
- Retained the Minecraft version and Fabric loader-type checks, EnderLink version and exact JAR hash checks, and comparison of required mod versions and hashes. Required-mod suggestions use Fabric-synced registry namespaces and expand declared dependencies. Client-side mods stay out of normal requirements. Identified client-only registry conflicts receive an early explanation, and bundled modules can appear as the outer JAR. Hosts can add requirements for networking or content mods that automatic detection misses.
- Hardened Modrinth installation and reporting. EnderLink looks up required files by SHA-512 and downloads only from the HTTPS Modrinth CDN after consent. It verifies the expected checksum and Fabric mod identity, handles safe Windows filenames including brackets, and preserves verified installs if another download fails. Existing mismatched JARs and unavailable projects remain manual actions. **Verify installed files** recognizes exact manual copies under a different filename and clears their rows before restart. [Modrinth hash lookup](https://docs.modrinth.com/api/operations/versionsfromhashes/)
- **Packs** has a short animated sharing switch, compact **+** and **−** buttons, selected and available sections with divider lines, pack artwork previews, and a slim scrollbar that appears only on overflow. It handles pack folders, ZIPs, and a world's existing resources.zip.
- Each world saves the switch and selection as they change. Turning sharing off keeps the selection for later. Missing packs are skipped. Packs dragged from outside the usual locations are available for the current session. Place them in the instance's resource pack folder to reuse them. Opted-in guests receive a validated temporary archive tied to that connection. EnderLink cleans it up on disconnect. The transfer limit is 16 packs and 16 MiB compressed.

## Identity, moderation, and saves

- Phase 3 added Steam-bound player identity, an optional Minecraft-account requirement, hashed world passwords, JAR hash checks, unanimous temporary operator votes, and an integrity log. Guest UUIDs follow their Steam IDs. An existing integrated host keeps the save's original UUID. The authenticated profile remains distinct from other guests and operator accounts.
- Steam display names now appear in nametags, the Tab list, chat, player announcements, Social Interactions, connected players' sidebar scores, and the vote picker. EnderLink synchronizes Steam labels by player UUID in hosted worlds. Existing stored Minecraft names continue to support command targeting. Third-party UI that uses raw profiles may still display those names.
- Removed the account rename controls and then the account rename command. Worlds retain any Minecraft profile names already recorded in their identity maps, with inventories, statistics, and advancements still linked by UUID. World names remain editable in Host setup.
- Restyled the vote setup, ballot, and integrity log. Added the Social-style back arrow, labeled recipient and duration controls, and matching pagination. A vote can grant one dispatch or 10, 15, or 20 seconds. Everyone except the target must approve within 30 seconds. Decline, timeout, or roster changes can end the ballot. Permanent operator changes, command automation, and LAN publishing stay blocked in managed worlds. Approved privileged dispatches are announced and logged, and set the world's cheats marker.
- The identity map, audit chain, cheats marker, host binding, admission policy, and pack preferences stay in the world. Direct-chat drafts are instance-local because Social can open before a world. Invites, ballots, and grants are transient. A host with local file or code access can alter the save or what the process reports. The audit chain detects changes to retained entries and has no external anchor.

## Steam, safety, and Windows behavior

- Kept the Windows x64 Steam P2P backend, Steamworks4j 1.10.0, AppID 480 for development, and the in-memory Netty channel. Minecraft retains its normal protocol encryption and compression. EnderLink bundles its required libraries and leaves gameplay and performance mods to the user.
- Steam auto-start uses the silent flag and asks Windows to open Steam minimized without taking focus. When Minecraft closes normally, EnderLink requests graceful shutdown of the Steam process it launched. A Steam client that was already running stays open. Steam can still show sign-in or update prompts. An updater can replace the tracked process and leave the replacement running. [Steam launch options](https://help.steampowered.com/en/faqs/view/0188-6BB7-D467-08E1) · [Windows launch API](https://learn.microsoft.com/en-us/windows/win32/api/shellapi/nf-shellapi-shellexecuteexw)
- In-game notifications, chat, avatars, and presence use Steam's friends and networking APIs. The receiving EnderLink client must be running for the invite to appear. [Steam Friends API](https://partner.steamgames.com/doc/api/ISteamFriends) · [Steam Networking Messages](https://partner.steamgames.com/doc/api/ISteamNetworkingMessages)
- Verified relevant Yarn and Fabric interfaces. The code uses live save properties for an open-world rename, Fabric play payloads for Steam names and moderation screens, and mixins for the player-name surfaces. EnderLink checks required hooks before sharing and reports a safe-mode reason in Minecraft and the log if a critical hook fails. [Yarn save properties](https://maven.fabricmc.net/docs/yarn-1.21.1%2Bbuild.3/net/minecraft/world/SaveProperties.html) · [Fabric play networking](https://maven.fabricmc.net/docs/fabric-api-0.115.6%2B1.21.1/net/fabricmc/fabric/api/networking/v1/ServerPlayNetworking.html)

## Verification

| Check | Result |
| --- | --- |
| Fresh Windows Gradle build | Passed all 82 automated tests. Coverage includes identity migration, access, voting and audit, invitations and message formats, Steam launch ownership, menu placement, drafts, pack persistence and consent, compatibility, and Modrinth install recovery. |
| Headless Fabric integration | Passed on Minecraft 1.21.1 with Fabric Loader 0.19.2. Verified required login, pause, identity, and permission hooks, Steam-name mixins, the world-name accessor, and command and payload registration. |
| Prism 1.21.1 instance | 0.4.28-dev is installed. The built and installed JARs have the same SHA-512. |
| Live two-laptop testing | Pending on the latest build. Open checks include member invite delivery, both pack choices, password retry, Steam startup and shutdown, and visual layout. Previous Steam smoke results remain recorded in the earlier reports. |

The [manual test checklist](manual-test-checklist.md) contains the live scenarios. The Windows JAR SHA-256 is `7f1e883e66ed8e3c24803db3303eaa35d318e680f7bf9af9a59d680586872686`.
