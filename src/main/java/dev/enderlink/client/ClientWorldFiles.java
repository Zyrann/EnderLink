package dev.enderlink.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.ClientConnection;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class ClientWorldFiles {
    private record Session(ClientConnection connection, WorldSharing.Extracted archive) {}

    private final List<UUID> packIds = new ArrayList<>();
    private final List<WorldSharing.Extracted> retiring = new ArrayList<>();
    private Session pending;
    private Session active;
    private int cleanupTicks;

    void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
            if (pending == null || handler.getConnection() != pending.connection) return;
            active = pending;
            pending = null;
            try {
                var packs = client.getServerResourcePackProvider();
                packs.initWorldPack();
                var files = active.archive.packs();
                for (var pack : files) {
                    UUID id = UUID.randomUUID();
                    packIds.add(id);
                    if (pack.equals(files.getLast())) {
                        packs.getPackLoadFuture(id).whenComplete((unused, error) -> {
                            if (error != null) client.execute(() -> {
                                if (active != null && active.connection == handler.getConnection()) {
                                    EnderLinkClient.worldFileNotice("Minecraft couldn't apply this world's resource packs.");
                                }
                            });
                        });
                    }
                    packs.addResourcePack(id, pack);
                }
                packs.declineAll();
            } catch (RuntimeException | LinkageError error) {
                clear();
                EnderLinkClient.hookFailed("apply this world's resource packs", error);
            }
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            if (active != null && handler.getConnection() == active.connection) clear();
        }));
    }

    void stage(ClientConnection connection, WorldSharing.Extracted archive) {
        if (archive.packs().isEmpty()) return;
        if (pending != null) release(pending.archive);
        pending = new Session(connection, archive);
    }

    void discard(ClientConnection connection) {
        if (pending == null || connection != pending.connection) return;
        release(pending.archive);
        pending = null;
    }

    void tick() {
        if (pending != null && !pending.connection.isOpen()) discard(pending.connection);
        if (active != null && !active.connection.isOpen()) clear();
        if (++cleanupTicks % 20 == 0) retiring.removeIf(ClientWorldFiles::delete);
    }

    void clear() {
        if (pending != null) discard(pending.connection);
        Session previous = active;
        active = null;
        if (previous == null) return;
        try {
            var packs = MinecraftClient.getInstance().getServerResourcePackProvider();
            packIds.forEach(packs::remove);
        } catch (RuntimeException | LinkageError error) {
            EnderLinkClient.hookFailed("remove this world's resource packs", error);
        } finally {
            packIds.clear();
            release(previous.archive);
        }
    }

    void release(WorldSharing.Extracted archive) {
        if (!delete(archive)) retiring.add(archive);
    }

    private static boolean delete(WorldSharing.Extracted archive) {
        try {
            archive.close();
            return true;
        } catch (IOException error) {
            // Windows can keep an active ZIP open until Minecraft reloads its resources.
            return false;
        }
    }
}
