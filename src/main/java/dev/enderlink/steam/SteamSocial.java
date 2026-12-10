package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamFriends;
import com.codedisaster.steamworks.SteamFriendsCallback;
import com.codedisaster.steamworks.SteamID;
import com.codedisaster.steamworks.SteamNativeHandle;
import com.codedisaster.steamworks.SteamException;
import com.codedisaster.steamworks.SteamUtils;
import com.codedisaster.steamworks.SteamUtilsCallback;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import static dev.enderlink.steam.SteamNative.*;

final class SteamSocial implements AutoCloseable {
    private static final int INVITES_CHANNEL = 731;
    private static final int CHAT_CHANNEL = 732;
    private static final int PARTY_CHANNEL = 733;
    private static final String PRESENCE_KEY = "enderlink_world";
    private static final String HOSTING = "1";
    private static final String MEMBERS_WORLD = "members";

    private final SteamNative api;
    private final Pointer utils;
    private final Pointer messages;
    private final SteamFriends friends;
    private SteamUtils images;
    private final Notification request = this::acceptInviteSession;
    private final Pointer[] received = new Pointer[1];

    SteamSocial(SteamNative api, Pointer utils) {
        this.api = api;
        this.utils = utils;
        messages = api.accessor("SteamNetworkingMessages_SteamAPI_v002");
        friends = new SteamFriends(new SteamFriendsCallback() {});
        if (!api.truth(UTILS + "SetGlobalCallback_MessagesSessionRequest", utils, request)) {
            friends.dispose();
            throw new IllegalStateException("Steam couldn't subscribe to EnderLink invitations.");
        }
    }

    private void acceptInviteSession(Pointer identity) {
        if (isFriend(api.steamId(identity))) api.truth(MESSAGES + "AcceptSessionWithUser", messages, identity);
    }

    boolean isFriend(long peer) {
        return peer != 0 && friends.getFriendRelationship(SteamID.createFromNativeHandle(peer))
                == SteamFriends.FriendRelationship.Friend;
    }

    String personaName() { return friends.getPersonaName(); }

    boolean localOnline() { return online(friends.getPersonaState()); }

    private static boolean online(SteamFriends.PersonaState state) {
        return state != SteamFriends.PersonaState.Offline && state != SteamFriends.PersonaState.Invisible;
    }

    SteamService.Avatar avatar(long peer) throws SteamException {
        int image = friends.getSmallFriendAvatar(SteamID.createFromNativeHandle(peer));
        if (image <= 0) return null;
        if (images == null) images = new SteamUtils(new SteamUtilsCallback() {});
        int[] size = new int[2];
        if (!images.getImageSize(image, size)) return null;
        int width = size[0], height = size[1];
        if (width <= 0 || height <= 0 || width > 64 || height > 64) return null;
        ByteBuffer rgba = ByteBuffer.allocateDirect(width * height * 4);
        if (!images.getImageRGBA(image, rgba)) return null;
        byte[] pixels = new byte[rgba.capacity()];
        rgba.get(pixels);
        return new SteamService.Avatar(width, height, pixels);
    }

    List<SteamService.Friend> list() {
        var result = new ArrayList<SteamService.Friend>();
        var flag = SteamFriends.FriendFlags.Immediate;
        int count = friends.getFriendCount(flag);
        for (int index = 0; index < count; index++) {
            SteamID id = friends.getFriendByIndex(index, flag);
            var state = friends.getFriendPersonaState(id);
            boolean online = online(state);
            String presence = online ? friends.getFriendRichPresence(id, PRESENCE_KEY) : "";
            boolean membersWorld = MEMBERS_WORLD.equals(presence);
            String epic = online ? friends.getFriendRichPresence(id, "enderlink_epic_route") : "";
            result.add(new SteamService.Friend(SteamNativeHandle.getNativeHandle(id), friends.getFriendPersonaName(id),
                    online, HOSTING.equals(presence) || membersWorld, membersWorld,
                    epic != null && epic.matches("[0-9a-f]{32}") ? epic : ""));
        }
        result.sort(Comparator.comparing(SteamService.Friend::hosting).reversed()
                .thenComparing(SteamService.Friend::online, Comparator.reverseOrder())
                .thenComparing(SteamService.Friend::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    boolean publish(boolean hosting) {
        return publish(hosting, false);
    }

    boolean publish(boolean hosting, boolean membersWorld) {
        return friends.setRichPresence(PRESENCE_KEY, membersWorld ? MEMBERS_WORLD : hosting ? HOSTING : "");
    }

    void publishEpicRoute(String epicId) { friends.setRichPresence("enderlink_epic_route", epicId); }

    void send(long peer, SteamService.NoticeKind kind) throws IOException {
        sendPacket(peer, encode(kind), INVITES_CHANNEL);
    }

    void send(DirectMessage message) throws IOException {
        sendPacket(message.peer(), DirectMessage.encode(message.text()), CHAT_CHANNEL);
    }

    void send(GroupPacket packet) throws IOException {
        sendPacket(packet.peer(), packet.encode(), CHAT_CHANNEL);
    }

    void send(PartySignal signal) throws IOException {
        sendPacket(signal.peer(), signal.encode(), PARTY_CHANNEL);
    }

    void pollParty(Consumer<PartySignal> receiver) {
        for (int i = 0; i < 8; i++) {
            if (api.number(MESSAGES + "ReceiveMessagesOnChannel", messages, PARTY_CHANNEL, received, 1) != 1) return;
            Pointer message = received[0];
            try {
                int size = message.getInt(8);
                long peer = api.steamId(message.share(MESSAGE_IDENTITY_OFFSET));
                if (size <= 0 || size > PartySignal.MAX_PACKET || !isFriend(peer)) continue;
                var signal = PartySignal.decode(peer, message.getPointer(0).getByteArray(0, size));
                if (signal != null) receiver.accept(signal);
            } finally {
                api.call("SteamNetworkingMessage_t_Release", message);
            }
        }
    }

    private void sendPacket(long peer, byte[] payload, int channel) throws IOException {
        if (!isFriend(peer)) throw new IOException("This player must be on your Steam friends list.");
        try (Memory identity = api.identity(peer)) {
            int result = api.number(MESSAGES + "SendMessageToUser", messages, identity, payload,
                    payload.length, RELIABLE_NO_NAGLE | 32, channel);
            if (result != OK) throw new IOException("Steam couldn't send the message. Check that your friend is online.");
        }
    }

    void pollChat(Consumer<DirectMessage> receiver, Consumer<GroupPacket> groupReceiver) {
        for (int index = 0; index < 8; index++) {
            if (api.number(MESSAGES + "ReceiveMessagesOnChannel", messages, CHAT_CHANNEL, received, 1) != 1) return;
            Pointer message = received[0];
            try {
                int size = message.getInt(8);
                long peer = api.steamId(message.share(MESSAGE_IDENTITY_OFFSET));
                if (size <= Integer.BYTES || size > GroupPacket.MAX_PACKET || !isFriend(peer)) continue;
                byte[] bytes = message.getPointer(0).getByteArray(0, size);
                String text = DirectMessage.decode(bytes);
                if (text != null) receiver.accept(new DirectMessage(peer, text));
                else {
                    var group = GroupPacket.decode(peer, bytes);
                    if (group != null) groupReceiver.accept(group);
                }
            } finally {
                api.call("SteamNetworkingMessage_t_Release", message);
            }
        }
    }

    static byte[] encode(SteamService.NoticeKind kind) {
        byte kindId = switch (kind) {
            case INVITE -> 1;
            case REQUEST -> 2;
            case DECLINED -> 3;
            case UNAVAILABLE -> 4;
        };
        return new byte[] {'E', 'L', 'I', kindId};
    }

    static SteamService.NoticeKind decode(byte[] bytes) {
        if (bytes.length != 4 || bytes[0] != 'E' || bytes[1] != 'L' || bytes[2] != 'I') return null;
        return switch (bytes[3]) {
            case 1 -> SteamService.NoticeKind.INVITE;
            case 2 -> SteamService.NoticeKind.REQUEST;
            case 3 -> SteamService.NoticeKind.DECLINED;
            case 4 -> SteamService.NoticeKind.UNAVAILABLE;
            default -> null;
        };
    }

    void poll(Consumer<SteamService.Notice> receiver) {
        for (int index = 0; index < 16; index++) {
            if (api.number(MESSAGES + "ReceiveMessagesOnChannel", messages, INVITES_CHANNEL, received, 1) != 1) return;
            Pointer message = received[0];
            try {
                Pointer identity = message.share(MESSAGE_IDENTITY_OFFSET);
                long peer = api.steamId(identity);
                if (message.getInt(8) == 4 && isFriend(peer)) {
                    var kind = decode(message.getPointer(0).getByteArray(0, 4));
                    if (kind != null) receiver.accept(new SteamService.Notice(peer,
                            friends.getFriendPersonaName(SteamID.createFromNativeHandle(peer)), kind));
                }
            } finally {
                api.call("SteamNetworkingMessage_t_Release", message);
            }
        }
    }

    @Override
    public void close() {
        api.truth(UTILS + "SetGlobalCallback_MessagesSessionRequest", utils, null);
        publish(false);
        if (images != null) images.dispose();
        friends.dispose();
    }
}
