package dev.enderlink.world;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class WorldBackups {
    private static final Logger LOG = LoggerFactory.getLogger("EnderLink");
    private final ConcurrentHashMap<IntegratedServer, Session> sessions = new ConcurrentHashMap<>();
    private final Predicate<IntegratedServer> sharing;
    private final Consumer<String> reportFailure;

    private WorldBackups(Predicate<IntegratedServer> sharing, Consumer<String> reportFailure) {
        this.sharing = sharing;
        this.reportFailure = reportFailure;
    }

    public static void register(Predicate<IntegratedServer> sharing, Consumer<String> reportFailure) {
        var backups = new WorldBackups(sharing, reportFailure);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server instanceof IntegratedServer integrated) backups.tick(integrated);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server instanceof IntegratedServer integrated) backups.finish(integrated);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(sessionsServer -> backups.sessions.remove(sessionsServer));
    }

    public static Path directory(Path world) { return WorldBackupArchive.directory(world); }

    private void tick(IntegratedServer server) {
        if (!sharing.test(server)) {
            Session previous = sessions.get(server);
            if (previous != null) previous.schedule.reset();
            return;
        }
        Session session = sessions.computeIfAbsent(server, ignored -> new Session());
        long now = System.nanoTime();
        if (session.checked && now - session.checkedAt < TimeUnit.SECONDS.toNanos(1)) return;
        session.checkedAt = now;
        session.checked = true;
        Path world = server.getSavePath(WorldSavePath.ROOT);
        BackupSettings settings;
        try {
            settings = BackupSettings.load(world);
            session.settingsFailed = false;
        } catch (IOException | RuntimeException error) {
            session.schedule.reset();
            if (!session.settingsFailed) {
                session.settingsFailed = true;
                report("Couldn't read this world's backup settings. Open Backups to review them.", error);
            }
            return;
        }
        if (!session.schedule.due(settings, now)) return;
        try {
            flush(server);
            WorldBackupArchive.create(world, settings.retention(), Instant.now());
        } catch (IOException | RuntimeException error) {
            String detail = error.getMessage();
            report("World backup problem. " + (detail == null ? "Check available disk space and latest.log." : detail), error);
        }
    }

    private void finish(IntegratedServer server) {
        var session = sessions.remove(server);
        if (session == null && !sharing.test(server) && !HostWorld.managed(server)) return;
        try {
            flush(server);
        } catch (IOException | RuntimeException error) {
            report("EnderLink couldn't finish saving the host world. Check latest.log for details.", error);
        }
    }

    private static void flush(IntegratedServer server) throws IOException {
        if (!server.isOnThread()) throw new IOException("Backup needs to run on the world server thread.");
        if (!server.saveAll(true, true, true)) throw new IOException("Minecraft couldn't flush the world to disk.");
    }

    private void report(String message, Exception error) {
        LOG.warn(message, error);
        reportFailure.accept(message);
    }

    private static final class Session {
        final Schedule schedule = new Schedule();
        long checkedAt;
        boolean checked;
        boolean settingsFailed;
    }

    static final class Schedule {
        private int interval = -1;
        private long next;

        boolean due(BackupSettings settings, long now) {
            int minutes = settings.intervalMinutes();
            if (minutes == 0) {
                reset();
                return false;
            }
            long delay = TimeUnit.MINUTES.toNanos(minutes);
            if (minutes != interval) {
                interval = minutes;
                next = now + delay;
                return false;
            }
            if (now - next < 0) return false;
            next = now + delay;
            return true;
        }

        void reset() { interval = -1; }
    }
}
