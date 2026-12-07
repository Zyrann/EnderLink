package dev.enderlink.world;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** The ballot and any resulting command access belong to one running world session. */
public final class VoteRules {
    private static final long VOTE_TIMEOUT_MILLIS = 30_000;
    private static final Update NO_UPDATE = new Update("", false);

    public record Ballot(UUID id, UUID target, int seconds, Set<UUID> voters, Set<UUID> yes, long closesAt) {
        public Ballot {
            voters = Set.copyOf(voters);
            yes = Set.copyOf(yes);
        }
    }

    public record Grant(UUID target, int seconds, long endsAt) {}

    public record Update(String message, boolean changed) {}

    private final LongSupplier clock;
    private Ballot ballot;
    private Grant grant;

    public VoteRules() {
        this(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    public VoteRules(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public synchronized Update start(UUID caller, UUID target, int seconds, Set<UUID> online) {
        if (seconds != 0 && seconds != 10 && seconds != 15 && seconds != 20) {
            return rejected("Choose one command, 10 seconds, 15 seconds, or 20 seconds.");
        }
        if (!online.contains(caller) || !online.contains(target)) {
            return rejected("Both players must be connected to this world.");
        }
        if (online.size() < 2) {
            return rejected("A vote requires at least one other connected player.");
        }

        Update prior = tick(online);
        if (ballot != null || grant != null) {
            return rejected("A vote or command grant is already active.");
        }
        var voters = new HashSet<>(online);
        voters.remove(target);
        ballot = new Ballot(UUID.randomUUID(), target, seconds, voters, Set.of(), clock.getAsLong() + VOTE_TIMEOUT_MILLIS);
        String opened = "A command access vote started. Every eligible player must vote yes.";
        return changed(prior.changed() ? prior.message() + " " + opened : opened);
    }

    public synchronized Update cast(UUID voter, UUID ballotId, boolean approve) {
        if (ballot == null || !ballot.id().equals(ballotId)) {
            return rejected("That vote is no longer active.");
        }
        long now = clock.getAsLong();
        if (now >= ballot.closesAt()) {
            ballot = null;
            return changed("The command access vote expired.");
        }
        if (!ballot.voters().contains(voter)) {
            return rejected("You are ineligible to vote on this request.");
        }
        if (ballot.yes().contains(voter)) {
            return rejected("You already voted on this request.");
        }
        if (!approve) {
            ballot = null;
            return changed("The command access vote was declined.");
        }

        var yes = new HashSet<>(ballot.yes());
        yes.add(voter);
        if (yes.size() < ballot.voters().size()) {
            ballot = new Ballot(ballot.id(), ballot.target(), ballot.seconds(), ballot.voters(), yes, ballot.closesAt());
            return changed("Command access vote: " + yes.size() + " of " + ballot.voters().size() + " approvals.");
        }

        int seconds = ballot.seconds();
        long endsAt = seconds == 0 ? Long.MAX_VALUE : now + TimeUnit.SECONDS.toMillis(seconds);
        grant = new Grant(ballot.target(), seconds, endsAt);
        ballot = null;
        return changed(seconds == 0 ? "Command access approved for one command."
                : "Command access approved for " + seconds + " seconds.");
    }

    public synchronized Update tick(Set<UUID> online) {
        long now = clock.getAsLong();
        if (ballot != null) {
            if (!online.contains(ballot.target()) || online.size() != ballot.voters().size() + 1
                    || !online.containsAll(ballot.voters())) {
                ballot = null;
                return changed("The command access vote was cancelled because the player roster changed.");
            }
            if (now >= ballot.closesAt()) {
                ballot = null;
                return changed("The command access vote expired.");
            }
        }
        if (grant != null) {
            if (!online.contains(grant.target())) {
                grant = null;
                return changed("Command access ended when the recipient disconnected.");
            }
            if (grantExpired(now)) {
                grant = null;
                return changed("Temporary command access expired.");
            }
        }
        return NO_UPDATE;
    }

    public synchronized Ballot ballot() {
        return ballot;
    }

    public synchronized Grant grant() {
        return grantExpired(clock.getAsLong()) ? null : grant;
    }

    synchronized boolean hasPendingGrant() { return grant != null; }

    public synchronized boolean hasGrant(UUID player) {
        return grant != null && grant.target().equals(player) && !grantExpired(clock.getAsLong());
    }

    public synchronized boolean consume(UUID player) {
        if (!hasGrant(player)) {
            return false;
        }
        if (grant.seconds() == 0) {
            grant = null;
        }
        return true;
    }

    private boolean grantExpired(long now) {
        return grant != null && grant.seconds() != 0 && now >= grant.endsAt();
    }

    private static Update changed(String message) {
        return new Update(message, true);
    }

    private static Update rejected(String message) {
        return new Update(message, false);
    }
}
