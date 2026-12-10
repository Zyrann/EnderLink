# EnderLink

Play your Minecraft singleplayer world with friends. Host and join from inside Minecraft without port forwarding or renting a server.

**[Download EnderLink 0.4.28-dev](https://github.com/Zyrann/EnderLink/releases/download/v0.4.28-dev/enderlink-0.4.28-dev.jar)** · [Release notes](https://github.com/Zyrann/EnderLink/releases/tag/v0.4.28-dev)

## Install

| Requirement | What to use |
| --- | --- |
| Operating system | Windows x64 |
| Minecraft | Java Edition 1.21.1 |
| Java | 64-bit Java 21 |
| Fabric | Fabric Loader 0.16.14 or newer and Fabric API for Minecraft 1.21.1 |
| Steam | A signed-in Steam account for each player. Add each other as Steam friends. |

Download the JAR above and put it in the `mods` folder on each computer. In Prism Launcher, open the folder for the instance you actually play on. Keep the same EnderLink JAR on both computers. Fabric Loader versions can differ as long as both meet the minimum.

Steam runs in the background. Minecraft shows setup instructions if Steam is missing or needs a sign-in. When Minecraft exits normally, EnderLink asks the Steam process it started to close. Steam stays open if it was already running. Steam may show its own sign-in or update prompts.

## Host a world

1. On the title screen, click **Host**, choose a world, and click **Next**. If you are already in singleplayer, open the globe icon in the pause menu to set up that world.
2. Under **Members**, add the friends you want to give regular access. Use **Packs** to select optional resource packs. In **General** you can edit the world name and open the save folder from the header.
3. Click **Start hosting**. While the world is shared, members can join and EnderLink sends each online member an in-game invite once per session. A member who comes online later can receive an invite while the world is still shared.
4. To end the session, open the globe icon and click **Stop hosting**, or leave the world.

In an open world, **General → Advanced → Join protection** lets you require invites, use a Steam ID whitelist, or set a password. **Allow offline Minecraft guests** controls whether guests must also pass Minecraft's online account check. Every guest still needs an authenticated Steam account that is friends with the host.

## Join a friend

Accept **Join world** in the invitation popup, or open **Friends** and use **Join** if you are a member. If the world allows requests, you can also use **Request** and wait for the host to approve it. Dismissed invitations stay in the friend's conversation until they expire.

EnderLink asks for a password only if the host has set one. You get a separate choice to use or skip any resource packs the host offers.

## Mods and resource packs

EnderLink checks required mod versions and file hashes before the guest enters the world. The host can review the list in **General → Advanced → Mods guests need**. EnderLink suggests required mods from Minecraft data that Fabric synchronizes, so hosts may need to add mods that require a matching client for custom networking. Client-only mods stay out of normal requirements. If a client-only mod registers data the guest cannot load, EnderLink shows the conflict when it can identify it.

Guests can approve downloads of matching files found on Modrinth. EnderLink verifies each download before installing it and shows which mods need a manual install or replacement. When Fabric API differs, the review lists the outer Fabric API JAR rather than asking you to install each bundled module.

To share resource packs, turn sharing on in **Packs** and use **+** to add the packs you want. Each world remembers the switch and the list. Turning sharing off keeps your selections for later. Guests who opt in receive the packs for that connection only. EnderLink removes them on disconnect. The limit is 16 packs and 16 MiB in the transfer archive.

## Chat and world controls

Open **Friends** to message a Steam friend, mute a conversation, start a group, or respond to a world invite. Unsent direct-message drafts survive a restart. A group can include the creator and up to seven friends. Group chats work while the creator's EnderLink client is connected. Chat history is kept for the session.

Players appear under their Steam display names in EnderLink worlds. The underlying player UUID keeps inventory, stats, and advancements attached to the same player. In **EnderLink World**, players can vote to grant access for one command or for 10, 15, or 20 seconds. Everyone except the recipient must approve within 30 seconds. Approved privileged commands are recorded in the world's integrity log.

## Route selection in the 0.6.0-dev source build

In **Host → General**, choose **Auto**, **Steam Relay**, or **Epic P2P**. Auto keeps Steam invitations working and also offers the Epic route when both services are configured. EnderLink compares round-trip measurements from admitted connections and uses the faster measured route. It uses the available route if the other is unavailable, and prefers Steam on ties or when Epic has no measurement. The comparison has a short time limit so a slow route cannot hold up a working join. **F7** and **/enderlink netstat** show the active backend and route. A direct Epic connection can share network addresses with the peer.

Epic mode supports players without Steam. On both computers, use the same Windows x64 Epic C SDK release and the same EOS product and deployment with a P2P-capable game client policy. Place the SDK's `EOSSDK-Win64-Shipping.dll` in `mods/enderlink/natives/` and put the local deployment configuration in `config/enderlink-eos.json`. On first use, EnderLink writes an example configuration if the real file is missing. It signs in with Device ID, which requires neither an Epic account nor the Epic Games Launcher. Keep the local client configuration out of source control. [EOS Windows SDK](https://dev.epicgames.com/docs/epic-online-services/platforms/windows) · [Epic client policies](https://dev.epicgames.com/docs/epic-online-services/eos-fundamentals/client-and-client-policy/client-policy-guide)

The host can copy an `AUTO:`, `STEAM:`, or `EPIC:` code from the General tab after sharing starts. The guest pastes it under **Friends → Join code**. Standalone Epic guests need in-game host approval, and world passwords still apply. A Steam member list or whitelist still requires proof of the approved Steam identity, even when Auto selects Epic for the game traffic. Steam and standalone Epic accounts have separate identities. Devices using a linked Auto route retain the same Steam-based player identity.

Epic tries direct UDP and can fall back to Epic's relay. The EOS API exposes Direct or Relay without a named relay location. Steam reports its own relay code and pending reliable bytes. Epic reports the EnderLink pending bytes for that peer. Existing Steam social features, ready checks, and host pass use Steam. [Epic P2P guide](https://dev.epicgames.com/docs/epic-online-services/multiplayer/nat-p2p-interface/p2p-guide/p2p-intro) · [Valve connection metrics](https://partner.steamgames.com/doc/api/steamnetworkingtypes)

## Session tools

Open **Host → Session tools** before sharing, or open the globe menu while in the world.

- **Backup settings** controls the automatic backup interval and how many backups to keep. The default is 15 minutes and five copies. Enter 0 for the interval to turn off automatic backups. Backups are ZIP files in the save's `enderlink/backups` folder. Closing Minecraft normally also flushes the hosted world to disk. Larger backups can pause the world while files are copied.
- **Ready check** asks the selected members or the connected guests if they are ready. **Find best host** compares Steam relay latency estimates for the group. It recommends a candidate when every route is available and supports up to eight friends plus you.
- **Network dashboard** opens from Session tools or with **F7** during an EnderLink game. It shows ping, estimated packet loss, route or relay, and send and receive rates. The host sees each guest's link. Guests also see the host's view of the group. A sustained bad connection triggers a warning.
- **Automatic reconnect** tries the same Steam host after an unexpected network drop. You can cancel at any time. Leaving on purpose, getting kicked, or receiving a **Host leaving** notice stops the retry.
- **Pass hosting** offers a connected Steam friend a saved copy of the world. If they accept, the old host saves and closes the session before the transfer starts. The recipient can host the imported copy. The two computers need matching mod files, and the save transfer is limited to 256 MiB compressed. The original stays on the old host's computer.

Automatic crash takeover and continuous world synchronization are still pending. [Phase 4 development report](docs/phase-4-report.md)

## If you can't join

| What you see | What to check |
| --- | --- |
| Different EnderLink version or file | Install the same JAR in the active instance on both computers. |
| Missing or different mods | Follow the guest's mod list. If you copy a JAR in by hand, click **Verify installed files**, then restart Minecraft. |
| Invite or connection fails | Check that both Steam accounts are online and friends. Confirm the host is still sharing and your account is a member or has a current invite. |
| Safe mode | Read the reason shown in Minecraft and check the instance's `latest.log`. |

If it keeps happening, attach `latest.log` from both instances and include the exact error message. [Report an issue](https://github.com/Zyrann/EnderLink/issues)

This is a Windows development build. The automated tests pass, and live two-computer checks for the latest build are still in progress. [Manual test checklist](docs/manual-test-checklist.md)

## Building from source

Run `gradlew.bat build` with JDK 21. The remapped mod JAR is in `build/libs`. Run `gradlew.bat steamSmoke` to check the Windows Steam libraries and try opening a P2P listener.

EnderLink uses Steam Networking Sockets for peer-to-peer transport and passes Minecraft packets through its normal login, encryption, and compression. Steamworks4j supplies initialization and friends APIs. The transport uses Valve's native sockets API through JNA.

The development build uses Steam's Spacewar AppID 480. Set a different build default with `-PsteamAppId=<id>` or override it at launch with `-Denderlink.steamAppId=<id>`. When an AppID file is needed for development, EnderLink creates it temporarily and preserves any existing file. A public Steam release needs an approved AppID and launch context. [Steamworks setup](https://partner.steamgames.com/doc/sdk/api) · [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay)

[Development report](docs/post-phase-3-report.md) · [Phase 3 report](docs/phase-3-report.md) · [MIT License](LICENSE)
