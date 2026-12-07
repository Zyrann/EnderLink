# EnderLink

EnderLink shares a Minecraft Java 1.21.1 singleplayer world with friends over Steam peer-to-peer networking. Hosting, invitations, and joining happen in Minecraft. EnderLink uses Steam for peer discovery and connectivity, so the host needs no port forwarding or separate server.

**Windows x64 development build.** The [latest development report](docs/post-phase-3-report.md) covers the changes through 0.4.28-dev. The [Phase 3 report](docs/phase-3-report.md) records the original identity, admission, and voting work. The [manual test checklist](docs/manual-test-checklist.md) covers live two-computer testing.

## Install and play

Both players need Windows x64, Minecraft Java 1.21.1, 64-bit Java 21, Fabric Loader 0.16.14 or later, Fabric API for Minecraft 1.21.1, and separate Steam accounts that are signed in and friends with each other. The Fabric Loader versions can differ. Install the same `enderlink-0.4.28-dev.jar` in the active Prism or Minecraft instance on each computer. EnderLink compares the installed JAR's SHA-512 on both sides before Minecraft login. If setup is required, Minecraft shows a download link, sign-in instructions, and a retry control.

When Steam is closed, EnderLink asks Windows to start it minimized in the background. Steam may still display sign-in or update prompts. When Minecraft closes normally, EnderLink requests a graceful shutdown of the Steam process it started. Steam clients that were already running stay open.

1. Choose **Host** on the title screen, select a saved world, and press **Next**. Inside singleplayer, the globe icon in the pause menu opens the same setup for the current world. **Members** sets who can join, **General** lets you rename the world, and **Packs** offers file-backed resource packs for sharing. Select **Start hosting** to share, or **Stop hosting** to end sharing and edit settings again.
2. Choose **Friends** on the title screen or use the **Friends** icon in the pause menu to open the friends list. A friend who sees your shared world can select **Request**. Approve the request to send them an invitation, or invite the friend directly.
3. The guest selects **Join world** in the Minecraft popup. EnderLink starts connecting immediately and asks separately for a password or resource pack consent if the world uses those features. Pressing Escape on the invitation leaves it in the friend's conversation in **Chat** for later.
4. Use **Stop hosting** in the globe menu to disconnect EnderLink guests. Leaving the world also closes sharing.

## Social

**Chat** shows opened conversations, private messages, world invitations, and join requests. **Friends** lists Steam friends with **Open chat** and available world actions on each row. You can write a draft while a friend is offline and send when they reconnect. Opened direct chats and their unsent drafts are saved per Steam account under `config/enderlink/social/` in the Minecraft instance. Use **Mute** and **Unmute** in a conversation to control incoming private messages.

With **Make Group**, name a chat and invite up to seven online Steam friends. Their invitation appears in **Chat**. Each friend chooses **Join group** to participate. Group messages go through the group creator's EnderLink client, which must stay connected. Messages, groups, and mute settings are held in memory for the Minecraft session.

## Identity and access

All guests must be Steam friends. In **World members** mode, friends saved to that world's Members list can use **Join** every time it is hosted. EnderLink sends them one invitation per hosting session when Steam shows them online. Their access is saved with the world and can be removed from Members. Other modes available in **Join protection** require a current invitation. Friends can normally request one. **Invite only** hides the request action, and the SteamID64 whitelist further limits eligible friends. A configured password continues to apply. The **Allow offline Minecraft guests** toggle starts on for compatibility with previous releases. Turning it off requires the guest to pass Minecraft's online account check in addition to Steam admission. Passwords are stored as salted hashes in the world, and invite grants expire after five minutes.

Each guest keeps the Steam-derived UUID used by prior EnderLink builds. The integrated host keeps the world's existing Minecraft UUID, bound to its Steam identity, to preserve the original player files. During sharing, nametags, the tab list, chat, player announcements, Minecraft's Social Interactions list, and sidebar scores for connected players use Steam display names. Existing worlds keep their saved Minecraft names for command targeting. Inventory, statistics, and advancements keep their UUID-based storage. The identity map and access settings live under `enderlink/` in the world. Invitations, requests, ballots, and temporary grants are session state.

## Temporary operator votes

Managed worlds require a vote for elevated player commands. Open **EnderLink World**, choose the recipient by their Steam display name, and choose one command or 10, 15, or 20 seconds. Everyone else in the world must explicitly approve within 30 seconds. A declined vote or a roster change cancels it. Temporary command access ends on expiry, use of the one-command grant, or the recipient's disconnect.

The vote grants temporary command access. Permanent `/op` and `/deop` changes, LAN publishing, and command automation stay disabled in managed worlds. Each approved command dispatch is announced in chat and recorded in the world's hash-chained audit log. **Integrity log** opens the log in Minecraft, including the **Cheats used** marker.

## Compatibility and mod sync

After Steam admits a guest, EnderLink checks the Minecraft version, loader type, and EnderLink version before Minecraft login. It also compares versions and SHA-512 hashes for the host's required mods. Fabric mods explicitly marked client-only or server-only are optional for guests. Files loaded from a development directory can be compared by version.

In an open singleplayer world, use the globe menu and choose **General → Advanced → Mods guests need** before starting sharing. EnderLink suggests mods whose IDs match entries Fabric synchronizes with guests. It adds declared required dependencies of selected mods. Mods without this signal start optional, including client tools that declare a universal environment. Add any mod you know requires a client for features such as custom networking. The selection applies to the current sharing session.

The guest sees the host's required mods that are missing or different. EnderLink looks for missing required JARs on Modrinth by SHA-512 and verifies the JAR and mod ID after the guest approves. Mods marked client-only, including dependencies bundled inside their JARs, stay out of the host's requirements. The screen lists mismatched installed JARs and unavailable files for manual changes. The guest's matching and extra mods stay in place.

Verified downloads stay in the guest instance's `mods` folder if another file fails. The review shows the affected filename and reason. After placing a JAR there by hand, select **Verify installed files**. Exact SHA-512 matches disappear from the list, even if the file was renamed. Complete the remaining installs before restarting Minecraft, then ask for a new invitation or send a join request.

When a bundle such as Fabric API needs replacement, EnderLink lists the outer JAR with the required and installed versions.

Some mods marked client-only still register entries that Fabric syncs. When EnderLink can identify such a mod by its registry namespace, the sharing screen names it and guests missing the mod get a compatibility message. Disable the named addon on the host and restart Minecraft before sharing with guests who lack it.

## World resource packs

The Host setup **Packs** tab shows pack art when a folder or ZIP contains a valid `pack.png`. Use **Share resource packs** to enable sharing. Press **+** to add an available pack or **−** to remove a selected pack. EnderLink saves the switch and selections in the world folder as you change them. Turning sharing off keeps the selection for later. The world's `resources.zip` is available when present.

In an open world, **General → Advanced** opens mod requirements, join protection, and the option to drag in ZIPs or pack folders. For a pack you want to reuse in future sessions, put it in the instance's resource pack folder.

EnderLink creates one ZIP for the selected packs and sends it over Steam to guests who choose **Use packs** when prompted. The guest automatically extracts it to a temporary folder and Minecraft loads those packs only for that connection. The packs are removed on disconnect. A session can include up to 16 packs and the transfer ZIP can be up to 16 MiB.

If a required hook is missing or an EnderLink integration fails, Minecraft displays an EnderLink safe-mode reason and closes EnderLink sharing. Details go to `latest.log`.

## Build and configure

Use JDK 21 and run `.\gradlew.bat build`. The remapped JAR is in `build/libs`. `.\gradlew.bat steamSmoke` checks the Windows native libraries and, if Steam is signed in, attempts to open a P2P listener.

The development build defaults to Spacewar AppID 480. Set a new build default with `-PsteamAppId=<id>`. Override the default before Minecraft starts with the JVM option `-Denderlink.steamAppId=<id>`. AppID 480 uses a temporary `steam_appid.txt` in the process working directory solely around Steam initialization. EnderLink retains an existing file and reports a conflicting AppID. The JAR contains no `steam_appid.txt`.

Valve documents Spacewar as its sample application. For a public release, secure an approved AppID and launch context from Valve. For local development against that ID outside Steam, `-Denderlink.developmentSteam=true` enables the temporary file mechanism. [Steamworks initialization](https://partner.steamgames.com/doc/sdk/api) · [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay)

## Transport

`PeerTransport` exposes ordered streams independently of Steam. The Steam backend uses `ISteamNetworkingSockets`, with reliable no-Nagle messages up to 64 KiB, a 2 MiB native send buffer, and retry on native send pressure. The custom Netty channel passes encoded bytes through Minecraft's standard handshake, login, encryption, compression, configuration, and play pipeline. Steam calls run on a non-blocking Netty event loop, separate from Minecraft's render and world threads.

The project uses steamworks4j 1.10.0 for initialization and friends. EnderLink uses JNA with Valve's flat C exports for the modern sockets API and loads the Windows x64 DLLs supplied by steamworks4j. This works with Java 21 without preview features or a separately compiled JNI shim. [steamworks4j native packaging](https://code-disaster.github.io/steamworks4j/) · [Upstream sockets pull request](https://github.com/code-disaster/steamworks4j/pull/150) · [Valve sockets API](https://partner.steamgames.com/doc/api/ISteamNetworkingSockets)

A custom Steam rich presence key advertises hosting. Invitations use a small, versioned `ISteamNetworkingMessages` payload that EnderLink accepts from Steam friends. The invite appears inside Minecraft while the recipient's EnderLink client is running. [Steam friends API](https://partner.steamgames.com/doc/api/ISteamFriends) · [Steam networking messages API](https://partner.steamgames.com/doc/api/ISteamNetworkingMessages)

## License

EnderLink source is available under the [MIT License](LICENSE). Dependencies retain their own licenses.
