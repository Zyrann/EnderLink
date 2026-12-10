package dev.enderlink.client;

import dev.enderlink.steam.PartySignal;
import dev.enderlink.steam.SteamService;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.text.Text;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

final class PartySession {
    static final int MAX_PLAYERS = 9;
    private static final long TIMEOUT = Duration.ofSeconds(25).toNanos();
    private final SteamService steam;
    private final Consumer<String> notice;
    private final Map<Long, Long> lastReadyRequests = new LinkedHashMap<>();
    private final Map<Long, Long> lastPingRequests = new LinkedHashMap<>();
    private Operation operation;

    record Result(long peer, int worst, double average) {}
    record Link(long first, long second, int ping) {}
    record View(String message, List<String> rows) {}

    private static final class Operation {
        final UUID id = UUID.randomUUID();
        final long ends = System.nanoTime() + TIMEOUT;
        final boolean measuring;
        final Map<Long, String> answers = new LinkedHashMap<>();
        final Map<Long, String> locations = new LinkedHashMap<>();
        String message;
        boolean finished;

        Operation(boolean measuring, List<Long> peers) {
            this.measuring = measuring;
            for (long peer : peers) answers.put(peer, "Waiting…");
            message = measuring ? "Measuring Steam relay routes…" : "Waiting for everyone to respond…";
        }
    }

    PartySession(SteamService steam, Consumer<String> notice) {
        this.steam = steam;
        this.notice = notice;
    }

    void start(Set<Long> members, boolean measuring) {
        if (operation != null && !operation.finished) return;
        var peers = members.stream().filter(peer -> peer != steam.localPeer()).sorted().toList();
        operation = new Operation(measuring, peers.subList(0, Math.min(peers.size(), MAX_PLAYERS - 1)));
        var current = operation;
        if (!steam.status().ready() || peers.isEmpty() || peers.size() >= MAX_PLAYERS) {
            current.finished = true;
            current.message = !steam.status().ready() ? steam.status().message() : peers.isEmpty()
                    ? "Add at least one Steam friend in Members first."
                    : "Choose up to eight friends for a session check.";
            return;
        }
        if (measuring) {
            steam.localPingLocation().whenComplete((location, error) -> onClient(() -> {
                if (operation != current || current.finished) return;
                if (error != null || location == null || location.isBlank()) {
                    current.finished = true;
                    current.message = "Steam is still measuring your relay connection. Try again in a moment.";
                } else {
                    current.locations.put(steam.localPeer(), location);
                    measureIfReady(current);
                }
            }));
        }
        var kind = measuring ? PartySignal.Kind.PING_CHECK : PartySignal.Kind.READY_CHECK;
        for (long peer : peers) {
            steam.sendPartySignal(new PartySignal(peer, current.id, kind, ""), failure -> onClient(() -> {
                if (operation != current || current.finished) return;
                current.answers.replace(peer, "Couldn't reach");
            }));
        }
    }

    void receive(MinecraftClient client, PartySignal signal) {
        switch (signal.kind()) {
            case PING_CHECK -> {
                if (!allow(lastPingRequests, signal.peer())) return;
                steam.localPingLocation().whenComplete((location, error) -> send(signal, PartySignal.Kind.PING_LOCATION,
                        error == null && location != null ? location : ""));
            }
            case READY_CHECK -> {
                if (!allow(lastReadyRequests, signal.peer())) return;
                var back = client.currentScreen;
                if (back instanceof JoiningScreen || back instanceof ModSyncScreen || back instanceof ConfirmScreen) {
                    send(signal, PartySignal.Kind.NOT_READY, "");
                    notice.accept(name(signal.peer()) + " asked if you're ready. You're busy right now.");
                    return;
                }
                client.setScreen(new ConfirmScreen(ready -> {
                    client.setScreen(back);
                    send(signal, ready ? PartySignal.Kind.READY : PartySignal.Kind.NOT_READY, "");
                }, Text.literal("Ready to play?"), Text.literal(name(signal.peer()) + " started a ready check."),
                        Text.literal("Ready"), Text.literal("Not ready")));
            }
            case HOST_LEAVING -> {
                if (GuestReconnect.hostLeaving(client, signal.peer())) notice.accept("The host is closing the world.");
            }
            case PING_LOCATION, READY, NOT_READY -> recordReply(signal);
            case PASS_OFFER, PASS_ACCEPT, PASS_DECLINE -> { }
        }
    }

    void announceLeaving(Set<Long> guests) {
        UUID id = UUID.randomUUID();
        for (long guest : guests) steam.sendPartySignal(new PartySignal(guest, id, PartySignal.Kind.HOST_LEAVING, ""),
                ignored -> {});
    }

    private void recordReply(PartySignal signal) {
        var current = operation;
        if (current == null || current.finished || !current.id.equals(signal.id())
                || !"Waiting…".equals(current.answers.get(signal.peer()))) return;
        if (current.measuring && signal.kind() == PartySignal.Kind.PING_LOCATION) {
            if (!signal.detail().isEmpty()) current.locations.put(signal.peer(), signal.detail());
            current.answers.put(signal.peer(), signal.detail().isEmpty() ? "Steam route unavailable" : "Route received");
            measureIfReady(current);
        } else if (!current.measuring && signal.kind() != PartySignal.Kind.PING_LOCATION) {
            current.answers.put(signal.peer(), signal.kind() == PartySignal.Kind.READY ? "Ready" : "Not ready");
            if (current.answers.values().stream().noneMatch("Waiting…"::equals)) {
                current.finished = true;
                current.message = current.answers.values().stream().allMatch("Ready"::equals)
                        ? "Everyone is ready." : "Some friends aren't ready.";
            }
        }
    }

    private void measureIfReady(Operation current) {
        if (current.locations.size() != current.answers.size() + 1) return;
        var peers = List.copyOf(current.locations.keySet());
        var measurements = new ArrayList<CompletableFuture<Link>>();
        for (int first = 0; first < peers.size(); first++) {
            for (int second = first + 1; second < peers.size(); second++) {
                long a = peers.get(first), b = peers.get(second);
                measurements.add(steam.estimatePing(current.locations.get(a), current.locations.get(b))
                        .handle((ping, error) -> new Link(a, b, error == null && ping != null ? ping : -1)));
            }
        }
        CompletableFuture.allOf(measurements.toArray(CompletableFuture[]::new)).thenRun(() -> onClient(() -> {
            if (operation != current || current.finished) return;
            var results = rank(peers, measurements.stream().map(CompletableFuture::join).toList());
            current.finished = true;
            if (results.isEmpty()) {
                current.message = "Steam couldn't estimate every route. No host recommendation is available.";
                return;
            }
            current.message = "Recommended host: " + name(results.getFirst().peer()) + ". Steam relay estimates.";
            current.answers.clear();
            for (var result : results) {
                current.answers.put(result.peer(), Math.round(result.average()) + " ms average, " + result.worst() + " ms max");
            }
        }));
    }

    static List<Result> rank(List<Long> peers, List<Link> links) {
        if (peers.size() < 2 || links.stream().anyMatch(link -> link.ping() < 0)) return List.of();
        var result = new ArrayList<Result>();
        for (long peer : peers) {
            var edges = new HashMap<Long, Integer>();
            for (Link link : links) {
                if (link.first() == peer && link.second() != peer) edges.put(link.second(), link.ping());
                if (link.second() == peer && link.first() != peer) edges.put(link.first(), link.ping());
            }
            if (peers.stream().anyMatch(other -> peer != other && !edges.containsKey(other))) return List.of();
            var stats = edges.values().stream().mapToInt(Integer::intValue).summaryStatistics();
            result.add(new Result(peer, stats.getMax(), stats.getAverage()));
        }
        result.sort(java.util.Comparator.comparingInt(Result::worst).thenComparingDouble(Result::average)
                .thenComparing((a, b) -> Long.compareUnsigned(a.peer(), b.peer())));
        return List.copyOf(result);
    }

    boolean running() { return operation != null && !operation.finished; }

    View view() {
        if (operation == null) return new View("Choose a check for the friends in Members.", List.of());
        if (!operation.finished && System.nanoTime() - operation.ends >= 0) {
            operation.finished = true;
            operation.answers.replaceAll((peer, answer) -> "Waiting…".equals(answer) ? "No response" : answer);
            operation.message = operation.measuring ? "Some Steam routes are unavailable. No host recommendation."
                    : "The ready check ended.";
        }
        return new View(operation.message, operation.answers.entrySet().stream()
                .map(row -> name(row.getKey()) + " · " + row.getValue()).toList());
    }

    String name(long id) {
        if (id == steam.localPeer()) return steam.localName().isBlank() ? "You" : steam.localName();
        return steam.friends().stream().filter(friend -> friend.id() == id).map(SteamService.Friend::name)
                .findFirst().orElse("Steam friend");
    }

    private void send(PartySignal received, PartySignal.Kind response, String detail) {
        steam.sendPartySignal(new PartySignal(received.peer(), received.id(), response, detail),
                error -> onClient(() -> notice.accept(error)));
    }

    private static boolean allow(Map<Long, Long> recent, long peer) {
        long now = System.nanoTime();
        recent.values().removeIf(expiry -> now - expiry >= 0);
        if (recent.size() >= 64 || recent.containsKey(peer)) return false;
        recent.put(peer, now + TIMEOUT);
        return true;
    }

    private static void onClient(Runnable task) { MinecraftClient.getInstance().execute(task); }
}
