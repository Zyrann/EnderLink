package dev.enderlink.world;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class HostWorld {
    private static final String MARKER = "host-steam-id";
    private static final ConcurrentHashMap<MinecraftServer, HostWorld> WORLDS = new ConcurrentHashMap<>();
    private static final Set<MinecraftServer> FAILED = ConcurrentHashMap.newKeySet();
    private final long hostSteamId;
    private final WorldIdentities identities;
    private final AuditLog audit;
    private final VoteRules votes = new VoteRules();
    private final ConcurrentHashMap<UUID, Long> players = new ConcurrentHashMap<>();
    private final Set<String> reservedNames;

    private HostWorld(Path world, long hostSteamId, Set<String> reservedNames) throws IOException {
        this.hostSteamId = hostSteamId;
        this.reservedNames = reservedNames;
        identities = WorldIdentities.open(world);
        audit = new AuditLog(world);
        var host = identities.find(hostSteamId);
        if (host != null) players.put(host.uuid(), hostSteamId);
    }

    public static HostWorld get(MinecraftServer server) { return WORLDS.get(server); }
    public static boolean managed(MinecraftServer server) { return WORLDS.containsKey(server) || FAILED.contains(server); }

    public static void load(MinecraftServer server) {
        if (!(server instanceof IntegratedServer)) return;
        var world = server.getSavePath(WorldSavePath.ROOT);
        Path marker = marker(world);
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) > 30) {
                throw new IOException("Invalid EnderLink world owner file.");
            }
            long host = Long.parseUnsignedLong(Files.readString(marker).strip());
            var loaded = new HostWorld(world, host, reserved(server));
            if (host == 0 || loaded.identities.find(host) == null) throw new IOException("The world's host identity is missing.");
            WORLDS.put(server, loaded);
        } catch (IOException | RuntimeException error) {
            FAILED.add(server);
            LoggerFactory.getLogger("EnderLink").warn("Could not load EnderLink world security", error);
        }
    }

    public static void stop(MinecraftServer server) {
        WORLDS.remove(server);
        FAILED.remove(server);
    }

    public static HostWorld enable(IntegratedServer server, long steamId) throws IOException {
        if (FAILED.contains(server)) {
            throw new IOException("EnderLink couldn't read this world's identity or audit data. See latest.log.");
        }
        if (steamId == 0) throw new IOException("Sign in to Steam before sharing this world.");
        var old = get(server);
        if (old != null) {
            if (old.hostSteamId != steamId) throw new IOException("Sign in to the Steam account that owns this world's EnderLink identity.");
            return old;
        }
        var profile = server.getHostProfile();
        var host = profile == null ? null : server.getPlayerManager().getPlayer(profile.getId());
        if (host == null || server.isRemote() || server.getPlayerManager().getCurrentPlayerCount() != 1) {
            throw new IOException("Close LAN sharing and reopen the world in singleplayer before using EnderLink.");
        }
        Path world = server.getSavePath(WorldSavePath.ROOT);
        var state = new HostWorld(world, steamId, reserved(server));
        var identity = state.identities.claim(steamId, profile.getName(), profile.getId());
        if (!identity.uuid().equals(profile.getId())) throw new IOException("This world's host identity belongs to a different player profile.");
        Files.createDirectories(marker(world).getParent());
        Files.writeString(marker(world), Long.toUnsignedString(steamId) + "\n", StandardOpenOption.CREATE_NEW);
        state.players.put(identity.uuid(), steamId);
        WORLDS.put(server, state);
        if (!profile.getName().equals(identity.name())) state.applyProfile(host, identity.name());
        server.getPlayerManager().sendCommandTree(host);
        return state;
    }

    private static Set<String> reserved(MinecraftServer server) {
        return Arrays.stream(server.getPlayerManager().getOpList().getNames())
                .map(name -> name.toLowerCase(java.util.Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }

    private static Path marker(Path world) { return world.resolve("enderlink/").resolve(MARKER); }

    public GameProfile guestProfile(long steamId, GameProfile source) throws IOException {
        var known = identities.find(steamId);
        if (known == null && reservedNames.contains(source.getName().toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("That name is reserved by a Minecraft operator. Choose a different name.");
        }
        if (steamId == hostSteamId) throw new IllegalArgumentException("The host's Steam account is already assigned to this world.");
        var identity = identities.claim(steamId, source.getName(), null);
        players.put(identity.uuid(), steamId);
        return profile(identity, source);
    }

    public GameProfile hostProfile(GameProfile source) throws IOException {
        var host = identities.find(hostSteamId);
        if (host == null || !source.getId().equals(host.uuid())) {
            throw new IOException("Open this world with its original host launcher profile to preserve player data.");
        }
        return profile(host, source);
    }

    private static GameProfile profile(WorldIdentities.Identity identity, GameProfile source) {
        var result = new GameProfile(identity.uuid(), identity.name());
        result.getProperties().putAll(source.getProperties());
        return result;
    }

    private void applyProfile(ServerPlayerEntity player, String name) {
        var server = player.getServer();
        var profile = new GameProfile(player.getUuid(), name);
        profile.getProperties().putAll(player.getGameProfile().getProperties());
        ((MutablePlayerProfile) player).enderlink$setProfile(profile);
        if (players.get(player.getUuid()) == hostSteamId) server.setHostProfile(profile);
        var manager = server.getPlayerManager();
        manager.sendToAll(new PlayerRemoveS2CPacket(List.of(player.getUuid())));
        manager.sendToAll(PlayerListS2CPacket.entryFromPlayer(List.of(player)));
        manager.getPlayerList().forEach(connected -> WorldCommands.send(connected, "rename", player.getUuid() + "\n" + name));
    }

    public boolean knows(ServerPlayerEntity player) { return players.containsKey(player.getUuid()); }
    public long steamId(UUID player) { return players.getOrDefault(player, 0L); }
    public boolean hasGrant(UUID player) { return votes.hasGrant(player); }
    public VoteRules votes() { return votes; }
    public AuditLog audit() { return audit; }

    public Set<UUID> roster(MinecraftServer server) {
        return server.getPlayerManager().getPlayerList().stream().filter(this::knows)
                .map(ServerPlayerEntity::getUuid).collect(Collectors.toUnmodifiableSet());
    }

    public static boolean allowCommand(ServerCommandSource source, String root, String command, boolean parsed) {
        if (!(source.getEntity() instanceof ServerPlayerEntity player) || !managed(source.getServer())) return true;
        var rule = PermissionPolicy.rule(root);
        if (rule == PermissionPolicy.Rule.NORMAL) return true;
        if (rule == PermissionPolicy.Rule.BLOCKED) {
            source.sendError(Text.literal("EnderLink keeps permanent operator changes and command automation disabled in this world."));
            return false;
        }
        var world = get(source.getServer());
        if (world == null || !world.hasGrant(player.getUuid())) {
            source.sendError(Text.literal("This command needs an EnderLink vote. Open EnderLink World to start one."));
            return false;
        }
        if (!parsed) return true;
        if (!world.votes.consume(player.getUuid())) {
            source.sendError(Text.literal("Your temporary operator grant expired."));
            return false;
        }
        if (!world.hasGrant(player.getUuid())) {
            source.getServer().getPlayerManager().sendCommandTree(player);
        }
        try {
            var identity = world.identities.find(world.players.get(player.getUuid()));
            world.audit.recordUse(player.getDisplayName().getString() + " [" + identity.internalId() + "] used command access for /" + command);
        } catch (IOException error) {
            LoggerFactory.getLogger("EnderLink").warn("Could not record an approved command", error);
            source.sendError(Text.literal("EnderLink couldn't record this command. Check the world's audit log."));
            return false;
        }
        broadcast(source.getServer(), player.getDisplayName().getString() + " used an EnderLink operator grant for /" + command);
        return true;
    }

    public static void broadcast(MinecraftServer server, String message) {
        server.getPlayerManager().broadcast(Text.literal("EnderLink: " + message), false);
    }
}
