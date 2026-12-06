# EnderLink

EnderLink shares a Minecraft Java 1.21.1 singleplayer world with friends over Steam peer-to-peer networking. Hosting, invitations, and joining happen in Minecraft. EnderLink uses Steam for peer discovery and connectivity, so the host needs no port forwarding or separate server.

**Windows x64 development build.** The Windows probe signed in under AppID 480, opened a P2P listener, and exchanged data through a native socket pair. Automated tests cover encrypted and compressed Minecraft traffic, compatibility checks, and opt-in file transfer. Full account-to-account play and Steam relay traversal still need the [manual test checklist](docs/manual-test-checklist.md).

## Install and play

Both players need Windows x64, Minecraft Java 1.21.1, 64-bit Java 21, Fabric Loader 0.16.14 or later, Fabric API for Minecraft 1.21.1, and separate Steam accounts signed in online. The Fabric Loader versions can differ. Install the same `enderlink-0.3.4-dev.jar` in the active Prism or Minecraft instance on each computer. If setup is required, Minecraft shows a download link, sign-in instructions, and a retry control. EnderLink hosts singleplayer worlds through the integrated server.

1. Open a singleplayer world. From its pause menu, click **Open to friends**. The same button on the title screen leads to the world picker. Confirm sharing from the world's pause menu after it loads.
2. Open **EnderLink Friends** to invite Steam friends. They can open the in-game invitation from their friends screen, or use **Join** when your world appears as **Hosting**.
3. For someone outside your friends list, use **Copy join code**. They can paste the 22-character code into **EnderLink Friends** and choose **Join by code**. Share the code only with players you want to admit. Closing and reopening sharing creates a new code.
4. Use **Close world sharing** to disconnect EnderLink guests. Leaving the world also closes sharing.

Hosting runs on Minecraft's integrated server. EnderLink guests authenticate with Steam and can join without signing in to Microsoft in their launcher. The encrypted Minecraft login assigns each Steam account its own stable player UUID, independent of its chosen Minecraft name. Use a name different from the host's and other connected players' names. Guests who previously joined with a Microsoft UUID get a separate Steam-linked player profile. Minecraft saves player data in the usual world folder. Sharing tokens and invitations live in memory.

## Compatibility and mod sync

After Steam admits a guest, EnderLink checks the Minecraft version, loader type, and EnderLink version before Minecraft login. It also compares versions and SHA-512 hashes for the host's required mods. Fabric mods explicitly marked client-only or server-only are optional for guests. Files loaded from a development directory can be compared by version.

Before opening the world, use **Mods guests need** to review the selection. EnderLink suggests mods whose IDs match entries Fabric synchronizes with guests. It adds declared required dependencies of selected mods. Mods without this signal start optional, including client tools that declare a universal environment. Add any mod you know requires a client for features such as custom networking. The selection applies to the current sharing session.

The guest sees the host's required mods that are missing or different. EnderLink looks for missing required JARs on Modrinth by SHA-512 and verifies the JAR and mod ID after the guest approves. Mods marked client-only, including dependencies bundled inside their JARs, stay out of the host's requirements. The screen lists mismatched installed JARs and unavailable files for manual changes. The guest's matching and extra mods stay in place.

After placing a JAR in the guest instance's `mods` folder by hand, select **Verify installed files**. Exact SHA-512 matches disappear from the list, even if the file was renamed. Restart Minecraft to load the verified files before joining again.

When a bundle such as Fabric API needs replacement, EnderLink lists the outer JAR with the required and installed versions.

Some mods marked client-only still register entries that Fabric syncs. When EnderLink can identify such a mod by its registry namespace, the sharing screen names it and guests missing the mod get a compatibility message. Disable the named addon on the host and restart Minecraft before sharing with guests who lack it.

## World resource packs

The **Share this world** screen lists ZIPs and pack folders from Minecraft's resource-pack folder and the world's `resources.zip` if one exists. Hosts can also drag ZIPs or pack folders onto the screen. Select which packs to share each time the world opens to friends. Opening it with an empty selection is supported.

EnderLink creates one ZIP for the selected packs and sends it over Steam to guests who choose **Join with world packs**. The guest automatically extracts it to a temporary folder and Minecraft loads those packs only for that connection. The packs are removed on disconnect. A session can include up to 16 packs and the transfer ZIP can be up to 16 MiB.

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
