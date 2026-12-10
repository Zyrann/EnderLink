package dev.enderlink.client;

import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.PeerTransport;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.text.Text;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ReconnectPolicyTest {
    @Test
    void delaysAndBoundsAttempts() {
        long started = TimeUnit.SECONDS.toNanos(10);
        var retry = new ReconnectPolicy(started);
        assertFalse(retry.ready(started));
        long first = started + TimeUnit.SECONDS.toNanos(1);
        assertTrue(retry.ready(first));
        assertEquals(1, retry.beginAttempt());
        retry.retryAfter(first);
        long second = first + TimeUnit.SECONDS.toNanos(2);
        assertFalse(retry.ready(second - 1));
        assertTrue(retry.ready(second));
        assertEquals(2, retry.beginAttempt());
        retry.retryAfter(second);
        assertTrue(retry.ready(second + TimeUnit.SECONDS.toNanos(4)));
        assertEquals(3, retry.beginAttempt());
        assertFalse(retry.canRetry(second));
    }

    @Test
    void letsTheReconnectWindowExpireEvenIfThereWereNoAttempts() {
        var retry = new ReconnectPolicy(0);
        assertTrue(retry.canRetry(TimeUnit.SECONDS.toNanos(44)));
        assertFalse(retry.canRetry(TimeUnit.SECONDS.toNanos(45)));
    }

    @Test
    void neverRetriesAdmissionOrCompatibilityRejections() {
        assertTrue(ReconnectPolicy.temporaryFailure("The host didn't answer in time."));
        assertTrue(ReconnectPolicy.temporaryFailure("Steam closed the connection before Minecraft login. Steam code: 4001"));
        assertFalse(ReconnectPolicy.temporaryFailure("This world can only be joined by the host's Steam friends."));
        assertFalse(ReconnectPolicy.temporaryFailure("That world password is incorrect."));
        assertFalse(ReconnectPolicy.temporaryFailure("The host has stopped sharing this world."));
        assertFalse(ReconnectPolicy.temporaryFailure("Use the same EnderLink release as the host."));
    }

    @Test
    void explicitLeaveWinsOverAPendingTransportFailure() {
        var connection = new GuestConnection();
        var channel = new EmbeddedChannel(connection);
        try {
            channel.pipeline().fireExceptionCaught(new PeerTransport.ConnectionLost("The Steam connection has closed."));
            assertTrue(connection.droppedUnexpectedly());
            connection.disconnect(Text.translatable("multiplayer.status.quitting"));
            assertFalse(connection.droppedUnexpectedly());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void hostLeavingNoticeSuppressesTransportLoss() {
        var connection = new GuestConnection();
        var channel = new EmbeddedChannel(connection);
        try {
            connection.suppressReconnect();
            channel.pipeline().fireExceptionCaught(new PeerTransport.ConnectionLost("The Steam connection has closed."));
            assertFalse(connection.droppedUnexpectedly());
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
