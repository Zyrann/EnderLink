# EnderLink

<p align="center">
  <img src="docs/assets/enderlink-logo.png" alt="EnderLink logo" width="192">
</p>

**Play your Minecraft world with friends, straight from inside the game. No port forwarding, no VPS, no tunnel service, no router settings.**

![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62B47A)
![Loader](https://img.shields.io/badge/Loader-Fabric-DBD0B4)
![Platform](https://img.shields.io/badge/Platform-Windows%20x64-0078D6)
![Status](https://img.shields.io/badge/Status-Alpha-orange)
![License](https://img.shields.io/badge/License-MIT-blue)

[Download 0.6.0-dev](https://github.com/Zyrann/EnderLink/releases/download/v0.6.0-dev/enderlink-0.6.0-dev.jar) · [Release notes](https://github.com/Zyrann/EnderLink/releases/tag/v0.6.0-dev) · [Report an issue](https://github.com/Zyrann/EnderLink/issues) · [Manual test checklist](docs/manual-test-checklist.md)

<!-- Add your Modrinth project link here once it is approved. -->

---

## Table of contents

1. [What is EnderLink?](#what-is-enderlink)
2. [Features](#features)
3. [Requirements](#requirements)
4. [Installation](#installation)
5. [Quick start](#quick-start)
6. [Hosting a world](#hosting-a-world)
7. [Joining a friend](#joining-a-friend)
8. [Mods and resource packs](#mods-and-resource-packs)
9. [Chat and social features](#chat-and-social-features)
10. [Democratic OP](#democratic-op)
11. [Connection routes: Steam and Epic](#connection-routes-steam-and-epic)
12. [Session tools](#session-tools)
13. [How it works](#how-it-works)
14. [Security and privacy](#security-and-privacy)
15. [Troubleshooting](#troubleshooting)
16. [FAQ](#faq)
17. [Known limitations and roadmap](#known-limitations-and-roadmap)
18. [Building from source](#building-from-source)
19. [Configuration reference](#configuration-reference)
20. [Reporting issues](#reporting-issues)
21. [AI disclosure](#ai-disclosure)
22. [Credits and license](#credits-and-license)

---

## What is EnderLink?

Normally, hosting a Minecraft world for friends means port forwarding, renting a server, or using a tunnel service. Many home and mobile connections cannot do any of that, because they sit behind carrier-grade NAT (CGNAT).

EnderLink connects players **peer-to-peer** through Steam's networking relay (and optionally Epic's). The host presses one button, friends join, and everything happens on Minecraft screens. Steam works quietly in the background as the connection engine.

It is built for **friend groups** (a few people playing together), not for large public servers.

## Features

**Connecting**
- One-click hosting from the title screen or the pause menu.
- Works behind CGNAT and most home or mobile networks.
- Steam friends list, online status, and invitations shown inside Minecraft, not in the Steam overlay.
- Optional Epic route for players without Steam, with automatic route selection.
- Host codes (`AUTO:`, `STEAM:`, `EPIC:`) for joining without the friends list.

**Compatibility**
- Version and file-hash checks before a guest enters the world, with clear messages.
- Mod sync: missing mods can be downloaded from Modrinth after the guest confirms.
- Host-selected resource packs, sent only to guests who opt in and removed on disconnect.
- Safe mode: if EnderLink detects a failed hook or a conflict, it turns its own features off instead of crashing.

**Control and fairness**
- Join protection: members only, invite-only, Steam ID whitelist, optional password.
- Identity tied to the player's account, so names cannot be used to impersonate others.
- Democratic OP: the host cannot hand themselves operator powers. Players vote, and every use is logged.

**Reliability**
- Automatic world backups with a retention limit.
- Automatic reconnect after a network drop.
- Network dashboard (ping, packet loss, route, bandwidth).
- Ready check, best-host recommendation, and host passing.

## Requirements

| Requirement | What to use |
|---|---|
| Operating system | Windows x64 (the only tested platform) |
| Minecraft | Java Edition 1.21.1 |
| Java | 64-bit Java 21 |
| Fabric | Fabric Loader 0.16.14 or newer, plus Fabric API for 1.21.1 |
| Steam | A signed-in Steam account for each Steam player. Players add each other as Steam friends. |
| Epic route (optional) | See [Epic setup](#epic-setup) |

Everyone in a session must run the **same EnderLink JAR**. Fabric Loader versions may differ as long as both meet the minimum.

## Installation

1. Install Fabric Loader and Fabric API for Minecraft 1.21.1.
2. Download `enderlink-0.6.0-dev.jar` from the link above.
3. Put the JAR in the `mods` folder of the instance you actually play on. In Prism Launcher, open that instance's folder from the instance menu.
4. Repeat on every computer. Keep the same JAR on all of them.
5. Start Minecraft. If Steam is missing or signed out, EnderLink shows on-screen instructions.

**About Steam:** EnderLink starts Steam in the background when needed and tells you on screen. If Steam was already running, EnderLink leaves it open. If EnderLink started it, EnderLink asks it to close when Minecraft exits normally. Steam may show its own sign-in or update prompts.

## Quick start

**Host**
1. On the title screen, click **Host**, choose a world, click **Next**.
2. Under **Members**, add the friends you want to let in.
3. Click **Start hosting**.
4. Online members receive an in-game invitation.

**Guest**
1. Accept **Join world** in the invitation popup (or open **Friends** and click **Join**).
2. Enter the password if the host set one.
3. Choose whether to use the host's resource packs, then play.

## Hosting a world

On the title screen click **Host**. If you are already in singleplayer, open the globe icon in the pause menu to set up the current world.

- **Members:** friends who get regular access. Online members receive one in-game invite per hosting session, and a member who comes online later can still receive one while the world is shared.
- **Packs:** choose optional resource packs to share (see [below](#mods-and-resource-packs)).
- **General:** edit the world name, open the save folder from the header, choose the connection route, and copy a host code after sharing starts.
- **General → Advanced → Join protection:**
  - require invites
  - use a Steam ID whitelist
  - set a password
  - **Allow offline Minecraft guests:** controls whether guests must also pass Minecraft's online account check. Every guest still needs an authenticated Steam account that is friends with the host (unless using the Epic route).
- **General → Advanced → Mods guests need:** review the list of required mods.

To end the session, open the globe icon and click **Stop hosting**, or leave the world.

## Joining a friend

- Accept **Join world** in the invitation popup, or
- open **Friends** and click **Join** next to a hosting friend (if you are a member), or
- if the world allows requests, click **Request** and wait for the host to approve, or
- paste a host code under **Friends → Join code**.

Dismissed invitations stay in the friend's conversation until they expire. EnderLink asks for a password only if the host set one, and offers a separate choice to use or skip any resource packs the host shares.

## Mods and resource packs

### Mod checks and sync

Before the guest enters the world, EnderLink checks required mod versions and file hashes.

- The host can review the list in **General → Advanced → Mods guests need**.
- EnderLink suggests required mods from the data Fabric synchronizes. Hosts may need to add mods that require a matching client for custom networking.
- Client-only mods stay out of the normal requirements. If a client-only mod registers data the guest cannot load, EnderLink shows the conflict when it can identify it.
- Guests can approve downloads of matching files found on **Modrinth**. Each download is verified before it is installed. Mods that need a manual install or replacement are listed.
- When Fabric API differs, the review shows the outer Fabric API JAR instead of asking you to install each bundled module.
- If you copy a JAR in by hand, click **Verify installed files**, then restart Minecraft.

Nothing is downloaded without the guest's confirmation, and only from Modrinth, never from URLs supplied by the host.

### Resource pack sharing

- Turn sharing on in **Packs** and use **+** to add packs. Each world remembers the switch and the list. Turning sharing off keeps your selections for later.
- Guests who opt in receive the packs for that connection only. EnderLink removes them on disconnect.
- Limits: 16 packs and 16 MiB in the transfer archive.

## Chat and social features

Social features use Steam.

- Open **Friends** to message a Steam friend, mute a conversation, start a group, or respond to a world invite.
- Unsent direct-message drafts survive a restart.
- A group can include the creator and up to seven friends. Group chats work while the creator's EnderLink client is connected. Chat history is kept for the session.
- Players appear under their Steam display names inside EnderLink worlds. An underlying player UUID keeps inventory, stats, and advancements attached to the same player.

## Democratic OP

In EnderLink worlds the host cannot grant themselves cheats or operator powers by default. If someone needs them, the group decides.

- Any player can start a vote to grant access for **one command**, or for **10, 15, or 20 seconds**.
- Everyone **except the recipient** must approve within **30 seconds**.
- Access expires automatically.
- Approved privileged commands are recorded in the world's **integrity log**.

This is designed for friend groups. It cannot stop someone from editing files on their own computer (see [Security and privacy](#security-and-privacy)).

## Connection routes: Steam and Epic

In **Host → General**, choose a route:

| Route | What it does |
|---|---|
| **Auto** | Keeps Steam invitations working and also offers the Epic route when both services are configured. Compares round-trip measurements from admitted connections and uses the faster one. Falls back to whichever is available, and prefers Steam on ties or when Epic has no measurement. |
| **Steam Relay** | Steam networking only. |
| **Epic P2P** | Epic networking only. Supports players without Steam. |

The comparison has a short time limit, so a slow route cannot hold up a working join. `F7` and `/enderlink netstat` show the active backend and route.

### Epic setup

Epic mode is optional and needs manual setup. It is meant for players without Steam.

1. On **both** computers, use the same Windows x64 Epic C SDK release and the same EOS product and deployment, with a P2P-capable game client policy.
2. Place the SDK's `EOSSDK-Win64-Shipping.dll` in `mods/enderlink/natives/`.
3. Put your local deployment configuration in `config/enderlink-eos.json`. If the real file is missing, EnderLink writes an example on first use.
4. EnderLink signs in with **Device ID**, which requires neither an Epic account nor the Epic Games Launcher.
5. Keep your local client configuration out of source control.

Epic notes:
- Epic tries direct UDP first and can fall back to Epic's relay. The EOS API reports Direct or Relay, without a named relay location.
- A direct Epic connection can share network addresses with the peer.
- Standalone Epic guests need in-game host approval, and world passwords still apply.
- Steam and standalone Epic accounts have separate identities. Devices using a linked Auto route keep the same Steam-based player identity.
- A Steam member list or whitelist still requires proof of the approved Steam identity, even when Auto selects Epic for the game traffic.
- Social features, ready checks, and host passing use Steam.

References: [EOS Windows SDK](https://dev.epicgames.com/docs/epic-online-services/platforms/windows) · [Epic client policies](https://dev.epicgames.com/docs/epic-online-services/eos-fundamentals/client-and-client-policy/client-policy-guide) · [Epic P2P guide](https://dev.epicgames.com/docs/epic-online-services/multiplayer/nat-p2p-interface/p2p-guide/p2p-intro)

## Session tools

Open **Host → Session tools** before sharing, or the globe menu while in the world.

| Tool | What it does |
|---|---|
| **Backup settings** | Sets the automatic backup interval and how many backups to keep. Default: every 15 minutes, five copies. Enter `0` as the interval to turn automatic backups off. Backups are ZIP files in the save's `enderlink/backups` folder. Closing Minecraft normally also flushes the hosted world to disk. Larger backups can briefly pause the world while files are copied. |
| **Ready check** | Asks the selected members or connected guests if they are ready. |
| **Find best host** | Compares Steam relay latency estimates for the group and recommends a candidate when every route is available. Supports up to eight friends plus you. |
| **Network dashboard** | Opens from Session tools or with **F7** during an EnderLink game. Shows ping, estimated packet loss, route or relay, and send and receive rates. The host sees each guest's link, and guests also see the host's view of the group. A sustained bad connection triggers a warning. |
| **Automatic reconnect** | Tries the same Steam host after an unexpected network drop. You can cancel at any time. Leaving on purpose, getting kicked, or receiving a *Host leaving* notice stops the retry. |
| **Pass hosting** | Offers a connected Steam friend a saved copy of the world. If they accept, the old host saves and closes the session before the transfer starts. The two computers need matching mod files, and the save transfer is limited to 256 MiB compressed. The original stays on the old host's computer. |

Automatic crash takeover and continuous world synchronization (host migration) are **not finished yet**. See the [Phase 4 development report](docs/phase-4-report.md).

## How it works

- **Transport:** Steam Networking Sockets (Steam Datagram Relay) carries a reliable, ordered byte stream between players. Minecraft's normal packets pass through the usual login, encryption, and compression on top of it.
- **Steam access:** [steamworks4j](https://github.com/code-disaster/steamworks4j) handles initialization and the friends API. Valve's native sockets API is called through JNA.
- **Abstraction:** the network layer is an interface with Steam as the first backend and Epic as the second, so other backends can be added later.
- **Data storage:** identity data, the integrity log, and settings live in the world folder. There is no database and no server run by the author.
- **Development AppID:** the dev build uses Steam's Spacewar AppID **480**.

## Security and privacy

**What EnderLink sends and where**
- No usage data, analytics, or crash reports are sent to the author or to any server run by the author.
- **Modrinth API:** file hashes of mods, only after the player confirms a download or verification.
- **Steam (Valve):** Steam IDs and connection metadata, used to connect players when hosting or joining.
- **Epic (if used):** account or device IDs and connection metadata, used to connect players.
- The data is **not anonymous**: platform account IDs are used to connect players and identify them in a world.

**What EnderLink does on your computer**
- Starts Steam in the background if needed, and requests its shutdown on exit if EnderLink started it.
- Extracts native libraries to load them.
- Downloads missing mods into your `mods` folder, only after you confirm.
- Loads host-shared resource packs only for guests who opt in, and removes them on disconnect.
- Writes world backups to disk.

**Protections**
- Both sides verify the other's EnderLink JAR hash on join.
- Join protection: members only, invites, Steam ID whitelist, optional password.
- Player identity is bound to the platform account, so display names cannot be used to impersonate others, even with offline guests allowed.

**Honest limits**
- The host runs the world on their own computer. Nobody can fully prevent a determined host from editing files or modifying software locally. The hash check and the integrity log make tampering harder and more visible, not impossible.
- EnderLink is built for trusted friend groups, not for hostile public servers.
- Mods you install are your responsibility. Only install mods you trust.

## Troubleshooting

| What you see | What to check |
|---|---|
| Different EnderLink version or file | Install the same JAR in the active instance on both computers. |
| Missing or different mods | Follow the guest's mod list. If you copied a JAR in by hand, click **Verify installed files**, then restart Minecraft. |
| Invite or connection fails | Check that both Steam accounts are online and friends. Confirm the host is still sharing and that you are a member or have a current invite. |
| Steam setup screen on launch | Install Steam and sign in, then restart Minecraft. |
| Safe mode message | Read the reason shown in Minecraft and check the instance's `latest.log`. Another mod may conflict with EnderLink. |
| Epic route unavailable | Check [Epic setup](#epic-setup): the same SDK, the same product and deployment, and the DLL path on both computers. |
| Laggy or bad connection warning | Open the dashboard with **F7** and check ping, loss, and route. Try **Find best host** and consider a different host. |

If a problem continues, attach `latest.log` from **both** instances and include the exact error message in an issue.

## FAQ

**Do my friends need the mod?** Yes, everyone installs the same EnderLink JAR.

**Does it work without Steam?** Yes, through the optional Epic route, which needs manual setup (see [Epic setup](#epic-setup)). The friends list, chat, ready checks, and host passing use Steam.

**Is this a dedicated server?** No. The host plays on their own computer and the world runs there.

**Does it work on Linux or macOS?** Not officially. Only Windows x64 is tested.

**Does it work with other mods?** Yes, as long as every player has the required mods. EnderLink checks this on join. If another mod conflicts, EnderLink falls back to safe mode.

**Is the host always the same person?** Hosting can be handed to another friend with **Pass hosting**. Automatic takeover after a crash is not finished.

**Can I use it for a public server?** It is designed for small friend groups.

**Can I add Bedrock or other versions?** Not currently. EnderLink targets Java 1.21.1 on Fabric.

## Known limitations and roadmap

**Current limitations**
- Windows x64 only; Linux and macOS are unverified.
- Alpha software. Expect bugs, and please report them.
- Live two-computer checks for the latest build are still in progress.
- Epic mode needs manual SDK and configuration setup.
- Automatic host migration (crash takeover, continuous world sync) is not implemented.
- The development build uses AppID 480. A public Steam release needs an approved AppID and launch context.

**Planned**
- Experimental host migration with split-brain protection (epoch numbers and fencing of the old host).
- Wider platform testing.
- Language files and further polish.

## Building from source

Requirements: JDK 21 and Git.

```bat
git clone https://github.com/Zyrann/EnderLink.git
cd EnderLink
gradlew.bat build
```

The remapped mod JAR is in `build/libs`.

To check the Windows Steam libraries and try opening a P2P listener:

```bat
gradlew.bat steamSmoke
```

Related documents: [Development report](docs/post-phase-3-report.md) · [Phase 3 report](docs/phase-3-report.md) · [Phase 4 report](docs/phase-4-report.md) · [Manual test checklist](docs/manual-test-checklist.md)

## Configuration reference

| Setting | How to set it | Notes |
|---|---|---|
| Steam AppID (build default) | `-PsteamAppId=<id>` | Changes the default built into the JAR. |
| Steam AppID (launch override) | `-Denderlink.steamAppId=<id>` | JVM argument at launch. |
| `steam_appid.txt` | Automatic | When an AppID file is needed for development, EnderLink creates it temporarily and preserves any existing file. It is not shipped in the JAR. |
| Epic deployment | `config/enderlink-eos.json` | Example written on first use if missing. |
| Epic SDK library | `mods/enderlink/natives/EOSSDK-Win64-Shipping.dll` | Must be the same SDK release on both computers. |
| Backups | In-game: Session tools → Backup settings | Default 15 minutes, five copies. `0` turns automatic backups off. |

Useful controls: **F7** opens the network dashboard. `/enderlink netstat` prints the active backend and route.

References: [Steamworks setup](https://partner.steamgames.com/doc/sdk/api) · [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay) · [Valve connection metrics](https://partner.steamgames.com/doc/api/steamnetworkingtypes)

## Reporting issues

Open an issue at [github.com/Zyrann/EnderLink/issues](https://github.com/Zyrann/EnderLink/issues) and include:

- EnderLink version and Minecraft, Fabric Loader, and Fabric API versions
- what you did, what you expected, and what happened
- the exact error message shown in Minecraft
- `latest.log` from **both** the host and the guest
- whether you were using Steam, Epic, or Auto, and your connection type (home, mobile, hotspot)

## AI disclosure

Most of the code and the project text were written with AI coding assistance (OpenAI Codex). The author directed the design, wrote the prompts, made the product decisions, and tested the results.

## Credits and license

- [steamworks4j](https://github.com/code-disaster/steamworks4j) for Steam initialization and friends APIs
- [JNA](https://github.com/java-native-access/jna) for calling Valve's native sockets API
- Valve's Steam Networking Sockets and Steam Datagram Relay
- Epic Online Services (EOS) P2P
- [Fabric](https://fabricmc.net/) and [Modrinth](https://modrinth.com/)

EnderLink is released under the [MIT License](LICENSE). Bundled and optional third-party components (steamworks4j, JNA, the Epic EOS SDK, and Valve's Steam libraries) keep their own licenses and terms.
