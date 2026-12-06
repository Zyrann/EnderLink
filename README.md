# EnderLink

EnderLink shares a Minecraft Java 1.21.1 singleplayer world with friends over Steam peer-to-peer networking. Hosting, invitations, and joining happen in Minecraft. EnderLink uses Steam for peer discovery and connectivity, so the host needs no port forwarding or separate server.

**Phase 1 development build.** The Windows probe signed in under AppID 480, opened a P2P listener, and exchanged data through a native socket pair. Linux native libraries loaded in Ubuntu WSL. The automated Minecraft test exercises encrypted and compressed packet exchange. Full account-to-account play, Steam relay traversal, and macOS runtime compatibility still need the [manual test checklist](docs/manual-test-checklist.md).

## Install and play

Both players need Minecraft Java 1.21.1, Java 21, Fabric Loader 0.19.2 or later, Fabric API for Minecraft 1.21.1, and separate Steam accounts signed in online. Put the built `enderlink-0.1.1-dev.jar` in each Minecraft instance's `mods` folder. Steam can run in the background. If setup is required, Minecraft shows a download link, sign-in instructions, and a retry control.

1. Open a singleplayer world. From its pause menu, click **Open to friends**. The same button on the title screen leads to the world picker. Confirm sharing from the world's pause menu after it loads.
2. Open **EnderLink Friends** to invite Steam friends. They can open the in-game invitation from their friends screen, or use **Join** when your world appears as **Hosting**.
3. For someone outside your friends list, use **Copy join code**. They can paste the 22-character code into **EnderLink Friends** and choose **Join by code**. Share the code only with players you want to admit. Closing and reopening sharing creates a new code.
4. Use **Close world sharing** to disconnect EnderLink guests. Leaving the world also closes sharing.

Hosting runs on Minecraft's integrated server. EnderLink guests authenticate with Steam and can join without signing in to Microsoft in their launcher. The encrypted Minecraft login assigns each Steam account its own stable player UUID, independent of its chosen Minecraft name. Use a name different from the host's and other connected players' names. Guests who previously joined with a Microsoft UUID get a separate Steam-linked player profile. Minecraft saves player data in the usual world folder. Sharing tokens and invitations live in memory.

## Build and configure

Use JDK 21. Run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` on Windows. The remapped JAR is in `build/libs`. `./gradlew steamSmoke` checks the installed platform's native libraries and, if Steam is signed in, attempts to open a P2P listener.

The development build defaults to Spacewar AppID 480. Set a new build default with `-PsteamAppId=<id>`. Override the default before Minecraft starts with the JVM option `-Denderlink.steamAppId=<id>`. AppID 480 uses a temporary `steam_appid.txt` in the process working directory solely around Steam initialization. EnderLink retains an existing file and reports a conflicting AppID. The JAR contains no `steam_appid.txt`.

For a production AppID, configure both processes with the approved ID and supply that application's Steam launch context. For local development against an approved ID outside Steam, `-Denderlink.developmentSteam=true` enables the temporary file mechanism. Valve documents Spacewar as its sample application. [Steamworks initialization](https://partner.steamgames.com/doc/sdk/api) · [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay)

## Transport

`PeerTransport` exposes ordered streams independently of Steam. The Steam backend uses `ISteamNetworkingSockets`, with reliable no-Nagle messages up to 64 KiB, a 2 MiB native send buffer, and retry on native send pressure. The custom Netty channel passes encoded bytes through Minecraft's standard handshake, login, encryption, compression, configuration, and play pipeline. Steam calls run on a non-blocking Netty event loop, separate from Minecraft's render and world threads.

The project uses steamworks4j 1.10.0 for initialization and friends. That release does not bind the modern sockets API. EnderLink uses JNA with Valve's flat C exports in the native runtime shipped with steamworks4j. This works with Java 21 without preview features or a separately compiled JNI shim. Packaged native targets are Windows x64, Linux x64, macOS Intel, and macOS Apple Silicon. [steamworks4j native packaging](https://code-disaster.github.io/steamworks4j/) · [Upstream sockets pull request](https://github.com/code-disaster/steamworks4j/pull/150) · [Valve sockets API](https://partner.steamgames.com/doc/api/ISteamNetworkingSockets)

A custom Steam rich presence key advertises hosting. Invitations use a small, versioned `ISteamNetworkingMessages` payload that EnderLink accepts from Steam friends. The invite appears inside Minecraft while the recipient's EnderLink client is running. [Steam friends API](https://partner.steamgames.com/doc/api/ISteamFriends) · [Steam networking messages API](https://partner.steamgames.com/doc/api/ISteamNetworkingMessages)

## License

EnderLink source is available under the [MIT License](LICENSE). Dependencies retain their own licenses.
