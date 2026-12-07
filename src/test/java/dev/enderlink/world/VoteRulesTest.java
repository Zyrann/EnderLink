package dev.enderlink.world;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class VoteRulesTest {
    private final UUID host = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID guest = UUID.randomUUID();
    private final Set<UUID> online = Set.of(host, target, guest);
    private final AtomicLong clock = new AtomicLong();
    private final VoteRules rules = new VoteRules(clock::get);

    @Test
    void waitsForExplicitConsentFromEveryIndependentVoter() {
        assertTrue(rules.start(host, target, 10, online).changed());
        var ballot = rules.ballot();
        assertEquals(Set.of(host, guest), ballot.voters());
        assertTrue(ballot.yes().isEmpty());
        assertFalse(rules.cast(target, ballot.id(), true).changed());
        assertFalse(rules.cast(UUID.randomUUID(), ballot.id(), true).changed());
        assertFalse(rules.cast(host, UUID.randomUUID(), true).changed());
        assertTrue(rules.cast(guest, ballot.id(), true).changed());
        assertFalse(rules.cast(guest, ballot.id(), false).changed());
        assertNull(rules.grant());
        assertTrue(rules.cast(host, ballot.id(), true).changed());
        assertNull(rules.ballot());
        assertTrue(rules.hasGrant(target));
        assertFalse(rules.hasGrant(host));
    }

    @Test
    void rejectsSoloPlayerAndUnsupportedDuration() {
        assertFalse(rules.start(target, target, 10, Set.of(target)).changed());
        assertFalse(rules.start(target, target, 5, online).changed());
        assertNull(rules.ballot());
    }

    @Test
    void closesOnFirstNoVote() {
        rules.start(target, target, 20, online);
        var ballot = rules.ballot();
        assertTrue(rules.cast(host, ballot.id(), false).changed());
        assertNull(rules.ballot());
        assertNull(rules.grant());
    }

    @Test
    void lateVoteCannotGrantAccessBetweenTicks() {
        rules.start(target, target, 10, online);
        var ballot = rules.ballot();
        rules.cast(host, ballot.id(), true);
        clock.set(30_000);
        assertTrue(rules.cast(guest, ballot.id(), true).changed());
        assertNull(rules.ballot());
        assertFalse(rules.hasGrant(target));
    }

    @Test
    void rosterChangeCancelsBallot() {
        rules.start(target, target, 15, online);
        rules.cast(host, rules.ballot().id(), true);
        assertTrue(rules.tick(Set.of(host, target)).changed());
        assertNull(rules.ballot());
        assertFalse(rules.hasGrant(target));
    }

    @Test
    void timedGrantExpiresFromApprovalAndAllowsSeveralUses() {
        rules.start(target, target, 15, Set.of(host, target));
        clock.set(2_000);
        rules.cast(host, rules.ballot().id(), true);
        assertTrue(rules.consume(target));
        clock.set(16_999);
        assertTrue(rules.consume(target));
        clock.set(17_000);
        assertFalse(rules.hasGrant(target));
        assertFalse(rules.consume(target));
        assertTrue(rules.tick(Set.of(host, target)).changed());
        assertNull(rules.grant());
    }

    @Test
    void oneCommandGrantCanOnlyBeUsedOnceByItsTarget() {
        rules.start(target, target, 0, Set.of(host, target));
        rules.cast(host, rules.ballot().id(), true);
        assertFalse(rules.consume(host));
        assertTrue(rules.hasGrant(target));
        assertTrue(rules.consume(target));
        assertFalse(rules.consume(target));
        assertNull(rules.grant());
    }

    @Test
    void disconnectRevokesAnUnusedGrant() {
        rules.start(target, target, 0, Set.of(host, target));
        rules.cast(host, rules.ballot().id(), true);
        assertTrue(rules.tick(Set.of(host)).changed());
        assertFalse(rules.hasGrant(target));
    }
}
