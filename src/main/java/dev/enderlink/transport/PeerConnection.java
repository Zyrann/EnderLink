package dev.enderlink.transport;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import dev.enderlink.world.WorldIdentities;

import java.util.UUID;

/** Marks connections whose underlying network is an EnderLink peer stream. */
public final class PeerConnection extends ClientConnection {
    private final UUID profileId;
    private final long steamId;
    private final boolean allowOffline;

    public PeerConnection(NetworkSide side, long authenticatedSteamId) {
        this(side, authenticatedSteamId, true);
    }

    public PeerConnection(NetworkSide side, long authenticatedSteamId, boolean allowOffline) {
        super(side);
        if (authenticatedSteamId == 0) throw new IllegalArgumentException("Missing Steam player identity.");
        steamId = authenticatedSteamId;
        this.allowOffline = allowOffline;
        profileId = WorldIdentities.steamUuid(authenticatedSteamId);
    }

    public GameProfile profile(String name) { return new GameProfile(profileId, name); }
    public long steamId() { return steamId; }
    public boolean allowOffline() { return allowOffline; }
}
