package dev.enderlink.client;

import dev.enderlink.steam.DirectMessage;
import dev.enderlink.steam.GroupPacket;
import dev.enderlink.steam.SteamService;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;

final class SocialChat {
    static final int MAX_GROUP_MEMBERS = 8;
    private static final int MAX_GROUPS = 16;
    static final int MAX_DIRECT_CHATS = 64;
    private static final int MAX_LINES = 64;
    private static final Runnable NO_ACTION = () -> {};
    private static final Consumer<String> IGNORE = ignored -> {};

    record Line(String author, String text, boolean own) {}
    record Contact(long id, String name) {}
    private record DirectThread(Contact contact, ArrayDeque<Line> lines) {}

    static final class Group {
        final UUID id;
        final long owner;
        final String title;
        final Set<Long> invited = new HashSet<>();
        final Set<Long> joined = new HashSet<>();
        final ArrayDeque<Line> lines = new ArrayDeque<>();
        boolean pending;

        Group(UUID id, long owner, String title, boolean pending) {
            this.id = id;
            this.owner = owner;
            this.title = title;
            this.pending = pending;
        }
    }

    private final ArrayBlockingQueue<Runnable> incoming = new ArrayBlockingQueue<>(128);
    private final LinkedHashMap<Long, DirectThread> direct = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Group> groups = new LinkedHashMap<>();
    private final LinkedHashMap<Object, String> drafts = new LinkedHashMap<>();
    private final Set<Long> muted = new HashSet<>();
    private final ChatDraftStore store;
    private long account;
    private boolean dirty;
    private boolean readFailed;
    private long saveAfter;
    private String storageWarning = "";

    SocialChat(Path directory) { store = new ChatDraftStore(directory); }

    void tick(SteamService steam) {
        beginSession(steam.localPeer());
        for (int count = 0; count < 32; count++) {
            Runnable next = incoming.poll();
            if (next == null) break;
            next.run();
        }
        if (dirty && System.nanoTime() - saveAfter >= 0) flush();
    }

    void beginSession(long peer) {
        if (peer == 0 || peer == account) return;
        if (account != 0) {
            flush();
            clear();
        }
        account = peer;
        storageWarning = "";
        readFailed = false;
        try {
            for (var entry : store.load(peer)) {
                direct.putIfAbsent(entry.peer(), new DirectThread(new Contact(entry.peer(), entry.name()), new ArrayDeque<>()));
                if (!entry.draft().isEmpty()) drafts.put(entry.peer(), entry.draft());
            }
        } catch (IOException error) {
            readFailed = true;
            storageWarning = "Couldn't load saved chats. New drafts will stay in this session.";
            LoggerFactory.getLogger("EnderLink").warn("Could not load saved chats", error);
        }
    }

    void flush() {
        if (account == 0 || !dirty || readFailed) return;
        var entries = contacts().stream().map(contact -> new ChatDraftStore.Entry(contact.id(), contact.name(),
                draft(contact.id()))).toList();
        try {
            store.save(account, entries);
            dirty = false;
            storageWarning = "";
        } catch (IOException error) {
            if (storageWarning.isEmpty()) LoggerFactory.getLogger("EnderLink").warn("Could not save chat drafts", error);
            storageWarning = "Couldn't save chat drafts. Check latest.log.";
            saveAfter = System.nanoTime() + 10_000_000_000L;
        }
    }

    String storageWarning() { return storageWarning; }

    private void scheduleSave() {
        if (readFailed) return;
        dirty = true;
        if (storageWarning.isEmpty()) saveAfter = System.nanoTime() + 600_000_000L;
    }

    void enqueue(SteamService steam, DirectMessage message) {
        incoming.offer(() -> {
            if (!muted.contains(message.peer())) {
                String sender = name(steam, message.peer());
                addDirect(message.peer(), sender, new Line(sender, message.text(), false));
            }
        });
    }

    void enqueue(SteamService steam, GroupPacket packet) {
        incoming.offer(() -> receive(steam, packet));
    }

    void clear() {
        incoming.clear();
        direct.clear();
        groups.clear();
        drafts.clear();
        muted.clear();
        dirty = false;
    }

    boolean muted(long friend) { return muted.contains(friend); }
    void toggleMute(long friend) { if (!muted.remove(friend)) muted.add(friend); }

    String draft(Object conversation) { return drafts.getOrDefault(conversation, ""); }

    void draft(Object conversation, String text) {
        if (conversation == null) return;
        if (text.equals(draft(conversation))) return;
        if (text.isEmpty()) drafts.remove(conversation);
        else {
            drafts.put(conversation, text);
            if (drafts.size() > MAX_DIRECT_CHATS + MAX_GROUPS) drafts.pollFirstEntry();
        }
        if (conversation instanceof Long peer && direct.containsKey(peer)) scheduleSave();
    }

    List<Group> groups() { return List.copyOf(groups.values()); }
    Group group(UUID id) { return groups.get(id); }
    List<Contact> contacts() { return direct.values().stream().map(DirectThread::contact).toList(); }

    void openDirect(long friend, String name) {
        if (direct.containsKey(friend)) return;
        direct.put(friend, new DirectThread(new Contact(friend, name), new ArrayDeque<>()));
        if (direct.size() > MAX_DIRECT_CHATS) drafts.remove(direct.pollFirstEntry().getKey());
        scheduleSave();
    }

    void worldActivity(long friend, String name, String message, boolean own) {
        addDirect(friend, name, new Line("EnderLink", message, own));
    }

    List<Line> chat(long friend) {
        var thread = direct.get(friend);
        return thread == null ? List.of() : List.copyOf(thread.lines());
    }

    void sendDirect(SteamService steam, long peer, String text, Runnable sent, Consumer<String> failure) {
        steam.sendChat(new DirectMessage(peer, text), () -> onClient(() -> {
            addDirect(peer, name(steam, peer), new Line("You", text, true));
            sent.run();
        }), error -> onClient(() -> failure.accept(error)));
    }

    Group create(SteamService steam, String title, Set<Long> friends, Consumer<String> failure) {
        if (groups.size() >= MAX_GROUPS) {
            failure.accept("Close a group before creating another one.");
            return null;
        }
        if (steam.localPeer() == 0 || friends.isEmpty() || friends.size() >= MAX_GROUP_MEMBERS
                || !DirectMessage.valid(title, GroupPacket.MAX_TITLE)) {
            failure.accept("Enter a group name and select up to seven online Steam friends.");
            return null;
        }
        var group = new Group(UUID.randomUUID(), steam.localPeer(), title.strip(), false);
        groups.put(group.id, group);
        group.invited.addAll(friends);
        for (long peer : friends) {
            send(steam, new GroupPacket(peer, group.id, GroupPacket.Kind.INVITE, group.title, ""), NO_ACTION, failure);
        }
        return group;
    }

    void join(SteamService steam, Group group, Runnable joined, Consumer<String> failure) {
        send(steam, GroupPacket.control(group.owner, group.id, GroupPacket.Kind.JOIN), () -> {
            if (groups.get(group.id) != group) return;
            group.pending = false;
            joined.run();
        }, failure);
    }

    void leave(SteamService steam, Group group, Consumer<String> failure) {
        groups.remove(group.id);
        if (group.owner == steam.localPeer()) {
            for (long peer : group.invited) {
                send(steam, GroupPacket.control(peer, group.id, GroupPacket.Kind.CLOSE), NO_ACTION, IGNORE);
            }
        } else if (!group.pending) {
            send(steam, GroupPacket.control(group.owner, group.id, GroupPacket.Kind.LEAVE), NO_ACTION, failure);
        }
    }

    void sendGroup(SteamService steam, Group group, String text, Runnable sent, Consumer<String> failure) {
        if (!DirectMessage.valid(text, DirectMessage.MAX_LENGTH)) {
            failure.accept("Enter a single-line message of up to " + DirectMessage.MAX_LENGTH + " characters.");
            return;
        }
        if (group.pending) return;
        if (group.owner == steam.localPeer()) {
            addLine(group.lines, new Line("You", text, true));
            relay(steam, group, steam.localPeer(), name(steam, steam.localPeer()), text, failure);
            sent.run();
        } else {
            var packet = new GroupPacket(group.owner, group.id, GroupPacket.Kind.MESSAGE, text, "");
            send(steam, packet, () -> {
                addLine(group.lines, new Line("You", text, true));
                sent.run();
            }, failure);
        }
    }

    private void receive(SteamService steam, GroupPacket packet) {
        var group = groups.get(packet.group());
        if (packet.kind() == GroupPacket.Kind.INVITE) {
            if (group == null && groups.size() < MAX_GROUPS && !muted.contains(packet.peer())) {
                groups.put(packet.group(), new Group(packet.group(), packet.peer(), packet.text(), true));
            }
            return;
        }
        if (group == null) return;
        if (group.owner == steam.localPeer()) {
            if (!group.invited.contains(packet.peer())) return;
            switch (packet.kind()) {
                case JOIN -> group.joined.add(packet.peer());
                case LEAVE -> {
                    group.joined.remove(packet.peer());
                    group.invited.remove(packet.peer());
                }
                case MESSAGE -> {
                    if (!group.joined.contains(packet.peer())) return;
                    String author = name(steam, packet.peer());
                    addLine(group.lines, new Line(author, packet.text(), false));
                    relay(steam, group, packet.peer(), author, packet.text(), IGNORE);
                }
                default -> { }
            }
        } else if (group.owner == packet.peer()) {
            if (packet.kind() == GroupPacket.Kind.CLOSE) groups.remove(group.id);
            else if (packet.kind() == GroupPacket.Kind.RELAY && !group.pending) {
                addLine(group.lines, new Line(packet.author(), packet.text(), false));
            }
        }
    }

    private void relay(SteamService steam, Group group, long sender, String name, String message, Consumer<String> failure) {
        for (long peer : group.joined) {
            if (peer == sender) continue;
            send(steam, new GroupPacket(peer, group.id, GroupPacket.Kind.RELAY, message, name), NO_ACTION, failure);
        }
    }

    private static void send(SteamService steam, GroupPacket packet, Runnable sent, Consumer<String> failure) {
        steam.sendGroup(packet, () -> onClient(sent), error -> onClient(() -> failure.accept(error)));
    }

    private void addDirect(long peer, String name, Line line) {
        openDirect(peer, name);
        addLine(direct.get(peer).lines(), line);
    }

    private static void addLine(ArrayDeque<Line> lines, Line line) {
        if (lines.size() >= MAX_LINES) lines.removeFirst();
        lines.addLast(line);
    }

    private static String name(SteamService steam, long peer) {
        String name = steam.friends().stream().filter(friend -> friend.id() == peer)
                .map(SteamService.Friend::name).findFirst().orElse(peer == steam.localPeer() ? "Group owner" : "Steam friend");
        return DirectMessage.valid(name, GroupPacket.MAX_AUTHOR) ? name : "Steam friend";
    }

    private static void onClient(Runnable action) { MinecraftClient.getInstance().execute(action); }
}
