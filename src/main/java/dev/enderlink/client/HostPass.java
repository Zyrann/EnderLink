package dev.enderlink.client;

import com.google.gson.Gson;
import dev.enderlink.steam.PartySignal;
import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.PeerTransport;
import dev.enderlink.world.HandoffArchive;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

final class HostPass {
    private static final Logger LOG = LoggerFactory.getLogger("EnderLink");
    private static final long OFFER_LIFETIME = Duration.ofMinutes(2).toNanos();
    private static final long TRANSFER_LIFETIME = Duration.ofMinutes(12).toNanos();
    private final SteamService steam;
    private final Consumer<String> notice;
    private final Consumer<Path> openWorld;
    private volatile Outgoing outgoing;
    private volatile Incoming incoming;

    private static final class Outgoing {
        final UUID id = UUID.randomUUID();
        final long peer;
        final IntegratedServer server;
        final Path world;
        final Set<Long> guests;
        long expires = System.nanoTime() + OFFER_LIFETIME;
        volatile boolean accepted;
        HostPassStatusScreen screen;

        Outgoing(long peer, IntegratedServer server, Path world, Set<Long> guests) {
            this.peer = peer;
            this.server = server;
            this.world = world;
            this.guests = Set.copyOf(guests);
        }
    }

    private static final class Incoming {
        final PartySignal offer;
        final UUID launcher;
        final long successor;
        final long expires = System.nanoTime() + TRANSFER_LIFETIME;
        Path staging;
        boolean connected;

        Incoming(PartySignal offer, UUID launcher, long successor) {
            this.offer = offer;
            this.launcher = launcher;
            this.successor = successor;
        }
    }

    HostPass(SteamService steam, Consumer<String> notice, Consumer<Path> openWorld) {
        this.steam = steam;
        this.notice = notice;
        this.openWorld = openWorld;
    }

    void offer(IntegratedServer server, Path world, long peer, Set<Long> guests) {
        if (outgoing != null || incoming != null || !EnderLinkClient.sharing(server) || !guests.contains(peer)) {
            notice.accept("Choose a connected guest when another handoff isn't running.");
            return;
        }
        var transfer = new Outgoing(peer, server, world, guests);
        outgoing = transfer;
        CompletableFuture.runAsync(() -> {
            try {
                String fingerprint = fingerprint();
                onClient(() -> {
                    if (outgoing != transfer) return;
                    signal(peer, transfer.id, PartySignal.Kind.PASS_OFFER, fingerprint, reason -> finish(transfer, reason));
                    notice.accept("Waiting for your friend to accept the world handoff.");
                });
            } catch (IOException | RuntimeException error) {
                finish(transfer, "Couldn't verify the hosting mod set for this handoff.");
            }
        });
    }

    boolean receive(MinecraftClient client, PartySignal signal) {
        switch (signal.kind()) {
            case PASS_OFFER -> receiveOffer(client, signal);
            case PASS_DECLINE -> {
                if (matches(outgoing, signal) && !outgoing.accepted) {
                    finish(outgoing, "Your friend declined or couldn't accept the world handoff.");
                }
            }
            case PASS_ACCEPT -> {
                if (matches(outgoing, signal) && !outgoing.accepted) beginSending(client, outgoing);
            }
            default -> { return false; }
        }
        return true;
    }

    private void receiveOffer(MinecraftClient client, PartySignal offer) {
        if (client.world == null || GuestReconnect.currentHost() != offer.peer() || incoming != null || outgoing != null) return;
        Screen back = client.currentScreen;
        if (back instanceof ConfirmScreen || back instanceof JoiningScreen) {
            signal(offer.peer(), offer.id(), PartySignal.Kind.PASS_DECLINE, "", ignored -> {});
            return;
        }
        client.setScreen(new ConfirmScreen(accepted -> {
            client.setScreen(back);
            if (accepted) accept(client, offer);
            else signal(offer.peer(), offer.id(), PartySignal.Kind.PASS_DECLINE, "", ignored -> {});
        }, Text.literal("Take over this world?"),
                Text.literal("Your friend will send a copy of the save to this computer. EnderLink will open and share the copy here."),
                Text.literal("Accept world"), Text.literal("Decline")));
    }

    private void accept(MinecraftClient client, PartySignal offer) {
        UUID launcher = client.getSession().getUuidOrNull();
        if (launcher == null || client.world == null || GuestReconnect.currentHost() != offer.peer()) {
            notice.accept("You must be connected with a valid Minecraft profile to accept a handoff.");
            signal(offer.peer(), offer.id(), PartySignal.Kind.PASS_DECLINE, "", ignored -> {});
            return;
        }
        Path saves = client.getLevelStorage().getSavesDirectory();
        var transfer = new Incoming(offer, launcher, steam.localPeer());
        incoming = transfer;
        CompletableFuture.runAsync(() -> {
            try {
                if (!fingerprint().equals(offer.detail())) {
                    throw new IOException("Both computers need the same mods to take over this world.");
                }
                transfer.staging = Files.createTempDirectory(saves, ".enderlink-handoff-");
                onClient(() -> {
                    if (incoming != transfer) {
                        discard(transfer.staging);
                        return;
                    }
                    steam.listenForTransfer(offer.peer(), stream -> {
                        if (incoming != transfer || transfer.connected) {
                            stream.close();
                            return;
                        }
                        transfer.connected = true;
                        Path archive = transfer.staging.resolve("incoming.zip");
                        HostPassStream.receive(steam.loop(), stream, offer.id(), archive,
                                header -> importWorld(client, transfer, saves, archive, header, stream),
                                failure -> failIncoming(transfer, failure));
                    }, () -> signal(offer.peer(), offer.id(), PartySignal.Kind.PASS_ACCEPT, "",
                            failure -> failIncoming(transfer, failure)), failure -> failIncoming(transfer, failure));
                    notice.accept("Accepted. The old host will save and close the world before sending it.");
                });
            } catch (IOException | RuntimeException error) {
                signal(offer.peer(), offer.id(), PartySignal.Kind.PASS_DECLINE, "", ignored -> {});
                failIncoming(transfer, message(error, "Couldn't prepare the receiving computer."));
            }
        });
    }

    private void beginSending(MinecraftClient client, Outgoing transfer) {
        if (!EnderLinkClient.sharing(transfer.server) || client.getServer() != transfer.server || client.world == null) {
            finish(transfer, "The world closed before the handoff started.");
            return;
        }
        transfer.screen = new HostPassStatusScreen();
        transfer.expires = System.nanoTime() + TRANSFER_LIFETIME;
        transfer.accepted = true;
        LOG.info("Handoff accepted. Closing the original Minecraft session.");
        // Mirror Save and Quit. MinecraftClient.disconnect waits for the integrated server;
        // ClientWorld.disconnect closes the local player connection and triggers that shutdown.
        client.world.disconnect();
        client.disconnect(new MessageScreen(Text.literal("Saving the world for handoff…")));
        client.setScreen(transfer.screen);
    }

    void serverStopped(net.minecraft.server.MinecraftServer server) {
        var transfer = outgoing;
        if (transfer == null || !transfer.accepted || transfer.server != server) return;
        onClient(() -> transfer.screen.update("Preparing a copy of the saved world…", false));
        CompletableFuture.runAsync(() -> {
            Path archive = null;
            try {
                if (outgoing != transfer) return;
                var client = MinecraftClient.getInstance();
                try (var session = client.getLevelStorage().createSession(transfer.world.getFileName().toString())) {
                    archive = HandoffArchive.create(transfer.world);
                }
                Path ready = archive;
                var header = new HostPassStream.Header(transfer.id, Files.size(ready), Compatibility.sha512(ready), transfer.guests);
                steam.connectTransfer(transfer.peer,
                        stream -> {
                            onClient(() -> transfer.screen.update("Sending the world and waiting for your friend to import it…", false));
                            HostPassStream.send(steam.loop(), stream, ready, header,
                                    () -> finishWithArchive(transfer, ready,
                                            "World transferred. Accept your friend's invitation when their world is ready."),
                                    failure -> finishWithArchive(transfer, ready, failure));
                        },
                        failure -> finishWithArchive(transfer, ready, failure));
            } catch (IOException | RuntimeException | net.minecraft.util.path.SymlinkValidationException error) {
                finishWithArchive(transfer, archive, message(error, "Couldn't prepare the original world."));
            }
        });
    }

    private void importWorld(MinecraftClient client, Incoming transfer, Path saves, Path archive,
                             HostPassStream.Header header, PeerTransport.Stream<Long> stream) {
        CompletableFuture.runAsync(() -> {
            try {
                if (incoming != transfer) throw new IOException("The handoff was cancelled.");
                if (!Compatibility.sha512(archive).equals(header.hash())) throw new IOException("The received world failed its checksum.");
                Path unpacked = Files.createDirectory(transfer.staging.resolve("world"));
                HandoffArchive.extract(archive, unpacked);
                HandoffArchive.adopt(unpacked, transfer.offer.peer(), transfer.successor, transfer.launcher, header.members());
                if (incoming != transfer || steam.localPeer() != transfer.successor) {
                    throw new IOException("The handoff was cancelled or Steam changed accounts.");
                }
                Path saved = HandoffArchive.publish(unpacked, saves, transfer.offer.id());
                steam.loop().execute(() -> {
                    try { stream.send(new byte[]{1}); }
                    catch (IOException ignored) { }
                    stream.close();
                });
                onClient(() -> {
                    if (incoming != transfer) return;
                    incoming = null;
                    steam.stopTransferListener();
                    notice.accept("World received. Your copy is ready.");
                    if (client.world != null && client.getServer() == null
                            && GuestReconnect.currentHost() == transfer.offer.peer()
                            && client.getNetworkHandler() != null
                            && client.getNetworkHandler().getConnection() instanceof GuestConnection connection) {
                        connection.suppressReconnect();
                        client.world.disconnect();
                        client.disconnect(new TitleScreen());
                    }
                    if (client.world == null && client.getServer() == null) openWorld.accept(saved);
                });
                discard(transfer.staging);
            } catch (IOException | RuntimeException error) {
                steam.loop().execute(stream::close);
                failIncoming(transfer, message(error, "Couldn't import the received world."));
            }
        });
    }

    void tick() {
        var sent = outgoing;
        if (sent != null && System.nanoTime() - sent.expires >= 0) finish(sent, "The world handoff timed out.");
        var received = incoming;
        if (received != null && System.nanoTime() - received.expires >= 0) failIncoming(received, "The world handoff timed out.");
    }

    boolean sending() { return outgoing != null && outgoing.accepted; }

    private void failIncoming(Incoming transfer, String reason) {
        onClient(() -> {
            if (incoming != transfer) return;
            incoming = null;
            LOG.warn("Incoming world handoff stopped. {}", reason);
            steam.stopTransferListener();
            CompletableFuture.runAsync(() -> discard(transfer.staging));
            notice.accept(reason);
        });
    }

    private void finish(Outgoing transfer, String reason) {
        onClient(() -> {
            if (outgoing != transfer) return;
            outgoing = null;
            LOG.info("Outgoing world handoff finished. {}", reason);
            if (transfer.screen != null) transfer.screen.update(reason, true);
            notice.accept(reason);
        });
    }

    private void finishWithArchive(Outgoing transfer, Path archive, String reason) {
        if (archive != null) CompletableFuture.runAsync(() -> {
            try { Files.deleteIfExists(archive); }
            catch (IOException ignored) { }
        });
        finish(transfer, reason);
    }

    private static boolean matches(Outgoing transfer, PartySignal signal) {
        return transfer != null && transfer.peer == signal.peer() && transfer.id.equals(signal.id());
    }

    private void signal(long peer, UUID id, PartySignal.Kind kind, String detail, Consumer<String> failed) {
        steam.sendPartySignal(new PartySignal(peer, id, kind, detail), failed);
    }

    private static String fingerprint() throws IOException {
        var manifest = Compatibility.capture(false);
        String comparable = new Gson().toJson(new Compatibility.Manifest(manifest.minecraft(), manifest.loader(),
                "any", manifest.enderlink(), manifest.mods(), Set.of(), manifest.enderlinkHash()));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(comparable.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String message(Throwable error, String fallback) {
        return error.getMessage() == null ? fallback : error.getMessage();
    }

    private static void discard(Path path) {
        if (path == null) return;
        try { HandoffArchive.clear(path); }
        catch (IOException ignored) { }
    }

    private static void onClient(Runnable task) { MinecraftClient.getInstance().execute(task); }
}
