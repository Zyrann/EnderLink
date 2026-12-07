# EnderLink Phase 3 report

This report describes the original Phase 3 build. The [latest development report](post-phase-3-report.md) covers later changes, including the removal of join codes and account renaming.

**Build:** `0.4.0-dev` for Windows x64, Minecraft Java 1.21.1, and Fabric. Use the same EnderLink JAR on both computers. Phase 1–2 Steam joining, friend invites and codes, compatibility reporting, Modrinth verification, and per-connection resource packs remain part of the build.

## Identity and offline accounts

- Every managed player has a stable internal UUID derived from the authenticated Steam ID. Guest Minecraft UUIDs use the same derivation as Phase 2, which preserves existing UUID-based player files. The integrated host adopts the save's existing Minecraft UUID as its associated player profile. Reopening a managed world uses that original host profile.
- **EnderLink World** and `/enderlink rename <name>` update the world-scoped identity, announce the name in chat, and refresh the player profile on connected EnderLink clients. Name validation covers length, ASCII spelling, case-insensitive duplicates, reserved operator names, and scoreboard conflicts. Vanilla scores and team membership are moved with the name. Inventory, stats, and advancements retain the same player UUID. Third-party storage that uses names instead of UUIDs may require its own migration.
- **Allow offline Minecraft guests** starts enabled to preserve the Phase 2 flow. Turning it off enables Minecraft account authentication as well as Steam admission. The integrated-server offline fallback is rejected in that mode. A guest always uses the Steam-linked Minecraft UUID. Steam guests use unsigned Minecraft chat because Mojang's signed-chat key belongs to their launcher UUID. [Yarn login handler](https://maven.fabricmc.net/docs/yarn-1.21.1%2Bbuild.3/net/minecraft/server/network/ServerLoginNetworkHandler.html)

## Join protection and version checks

- **Join protection** offers strict Steam friends-only, targeted EnderLink invites, or a SteamID64 whitelist. The compatibility default accepts Steam friends and current join codes. Invite grants expire after five minutes. An optional password applies to each mode and is saved as a salted PBKDF2 hash in the world.
- The join screen accepts an optional masked password. The host checks the authenticated Steam identity before opening its Minecraft login path. A guest receives a reason for a rejected invite, identity, or password. Managed worlds keep their access policy across restarts.
- The pre-login manifest compares SHA-512 hashes of the installed EnderLink JAR on both sides. An exact file mismatch has its own error. Development launches use an unpackaged manifest marker. [Steam Networking Sockets](https://partner.steamgames.com/doc/api/ISteamNetworkingSockets)

## Voting, permissions, and audit

- A player chooses the recipient and a one-command, 10-second, 15-second, or 20-second grant. The ballot screen lasts 30 seconds. Every connected player except the recipient must explicitly approve. A decline, timeout, or change to the electorate cancels the ballot.
- The grant elevates command sources in the managed world. A one-command grant is consumed by the first approved privileged command dispatch. Timed grants expire automatically, and a disconnect ends the recipient's grant. Permanent operator changes, Open to LAN, and command automation remain disabled under this policy. The grant's expiry does not undo effects of commands already run.
- Each approved privileged command dispatch is announced in chat and recorded in the world audit log. A persistent cheats marker is written before the dispatch. Players can browse newer and older entries through **View integrity log**. A write failure denies the command. [Fabric play payloads](https://maven.fabricmc.net/docs/fabric-api-0.115.6%2B1.21.1/net/fabricmc/fabric/api/networking/v1/ServerPlayNetworking.html) · [Yarn command manager](https://maven.fabricmc.net/docs/yarn-1.21.1%2Bbuild.3/net/minecraft/server/command/CommandManager.html)

## Storage and enforcement boundaries

The identity map, host binding, access settings, audit log, and cheats marker live under the save's `enderlink/` directory. The host binding also identifies a managed world after restart. Player files remain in Minecraft's usual world directories. Invitations, ballots, and grants expire in memory. EnderLink uses Steam and, when online account checks are required, Minecraft's normal authentication service. EnderLink needs no separate application server or database.

The host controls the local process and save. A host with filesystem or code access can edit world files, replace mods, change the running code, or forge a reported JAR hash. The audit chain detects changes to retained entries on load. Complete rewrites and removal of the final entries are outside the protection of a locally stored hash chain. Mods and datapacks that make changes directly in the server process are also outside the player command gate. Worlds become managed when EnderLink hosting is enabled, so other singleplayer worlds retain their normal rules.

## Verification and live checks

The Windows build passed all 53 automated tests. Checks cover identity persistence, duplicate-name rejection, permission gating, unanimous votes, timeout, grant expiry, audit validation and paging, join policies, and a mismatched EnderLink hash. Fabric Loader 0.16.14 and 0.19.2 both applied the required hooks and registered the Phase 3 commands and play payload.

The Windows Steam smoke test loaded the native libraries and resolved the required exports. Steam initialization was unavailable in that environment. The [manual test checklist](manual-test-checklist.md) covers the remaining two-computer checks for authenticated and offline guests, visible renames and saved inventories, invite and password failures, and a live operator vote.
