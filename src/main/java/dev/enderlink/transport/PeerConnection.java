package dev.enderlink.transport;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Marks connections whose underlying network is an EnderLink peer stream. */
public final class PeerConnection extends ClientConnection {
    private final UUID profileId;

    public PeerConnection(NetworkSide side, long authenticatedSteamId) {
        super(side);
        if (authenticatedSteamId == 0) throw new IllegalArgumentException("Missing Steam player identity.");
        profileId = UUID.nameUUIDFromBytes(("EnderLink:Steam:" + Long.toUnsignedString(authenticatedSteamId))
                .getBytes(StandardCharsets.UTF_8));
    }

    public GameProfile profile(String name) { return new GameProfile(profileId, name); }
}
