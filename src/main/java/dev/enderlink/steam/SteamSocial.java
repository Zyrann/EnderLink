package dev.enderlink.steam;

import com.codedisaster.steamworks.SteamFriends;
import com.codedisaster.steamworks.SteamFriendsCallback;
import com.codedisaster.steamworks.SteamID;
import com.codedisaster.steamworks.SteamNativeHandle;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import static dev.enderlink.steam.SteamNative.*;

final class SteamSocial implements AutoCloseable {
    private static final int INVITES_CHANNEL = 731;
    private static final byte[] INVITE = {'E', 'L', 'I', 1};
    private static final String PRESENCE_KEY = "enderlink_world";
    private static final String HOSTING = "1";

    private final SteamNative api;
    private final Pointer utils;
    private final Pointer messages;
    private final SteamFriends friends;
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

    List<SteamService.Friend> list() {
        var result = new ArrayList<SteamService.Friend>();
        var flag = SteamFriends.FriendFlags.Immediate;
        int count = friends.getFriendCount(flag);
        for (int index = 0; index < count; index++) {
            SteamID id = friends.getFriendByIndex(index, flag);
            var state = friends.getFriendPersonaState(id);
            boolean online = state != SteamFriends.PersonaState.Offline && state != SteamFriends.PersonaState.Invisible;
            boolean hosting = online && HOSTING.equals(friends.getFriendRichPresence(id, PRESENCE_KEY));
            result.add(new SteamService.Friend(SteamNativeHandle.getNativeHandle(id), friends.getFriendPersonaName(id), online, hosting));
        }
        result.sort(Comparator.comparing(SteamService.Friend::hosting).reversed()
                .thenComparing(SteamService.Friend::online, Comparator.reverseOrder())
                .thenComparing(SteamService.Friend::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    boolean publish(boolean hosting) {
        return friends.setRichPresence(PRESENCE_KEY, hosting ? HOSTING : "");
    }

    void send(long peer) throws IOException {
        if (!isFriend(peer)) throw new IOException("You can invite Steam friends. For other players, share your join code.");
        try (Memory identity = api.identity(peer)) {
            int result = api.number(MESSAGES + "SendMessageToUser", messages, identity, INVITE,
                    INVITE.length, RELIABLE_NO_NAGLE | 32, INVITES_CHANNEL);
            if (result != OK) throw new IOException("Steam couldn't send the invite. Check that your friend is online.");
        }
    }

    void poll(Consumer<SteamService.Invite> onInvite) {
        for (int index = 0; index < 16; index++) {
            if (api.number(MESSAGES + "ReceiveMessagesOnChannel", messages, INVITES_CHANNEL, received, 1) != 1) return;
            Pointer message = received[0];
            try {
                Pointer identity = message.share(MESSAGE_IDENTITY_OFFSET);
                long peer = api.steamId(identity);
                if (message.getInt(8) == INVITE.length && isFriend(peer)
                        && Arrays.equals(INVITE, message.getPointer(0).getByteArray(0, INVITE.length))) {
                    onInvite.accept(new SteamService.Invite(peer, friends.getFriendPersonaName(SteamID.createFromNativeHandle(peer))));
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
        friends.dispose();
    }
}
