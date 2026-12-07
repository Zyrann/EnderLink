package dev.enderlink.world;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class WorldCommands {
    private WorldCommands() {}

    public static void register() {
        PayloadTypeRegistry.playS2C().register(WorldNotice.ID, WorldNotice.CODEC);
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                literal("enderlink").executes(ctx -> open(ctx.getSource()))
                        .then(literal("audit").executes(ctx -> audit(ctx.getSource(), 0))
                                .then(argument("page", IntegerArgumentType.integer(0))
                                        .executes(ctx -> audit(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "page")))))
                        .then(literal("vote").then(argument("target", EntityArgumentType.player())
                                .then(argument("seconds", IntegerArgumentType.integer(0, 20))
                                        .executes(ctx -> start(ctx.getSource(), EntityArgumentType.getPlayer(ctx, "target"),
                                                IntegerArgumentType.getInteger(ctx, "seconds"))))))
                        .then(literal("vote-id").then(argument("target", UuidArgumentType.uuid())
                                .then(argument("seconds", IntegerArgumentType.integer(0, 20))
                                        .executes(ctx -> startById(ctx.getSource(), UuidArgumentType.getUuid(ctx, "target"),
                                                IntegerArgumentType.getInteger(ctx, "seconds"))))))
                        .then(literal("ballot").then(argument("id", UuidArgumentType.uuid())
                                .then(argument("approve", BoolArgumentType.bool()).executes(ctx ->
                                        cast(ctx.getSource(), UuidArgumentType.getUuid(ctx, "id"),
                                                BoolArgumentType.getBool(ctx, "approve"))))))));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var world = HostWorld.get(server);
            if (world != null && (world.votes().ballot() != null || world.votes().hasPendingGrant())) {
                tick(server, world);
            }
        });
    }

    private static HostWorld require(ServerCommandSource source) {
        var world = HostWorld.get(source.getServer());
        if (world == null || source.getPlayer() == null || !world.knows(source.getPlayer())) {
            source.sendError(Text.literal("Open or join this world through EnderLink to use its identity, votes, and log."));
            return null;
        }
        return world;
    }

    private static int open(ServerCommandSource source) {
        if (require(source) == null) return 0;
        send(source.getPlayer(), "menu", "");
        return 1;
    }

    private static int audit(ServerCommandSource source, int page) {
        var world = require(source);
        if (world == null) return 0;
        var player = source.getPlayer();
        var server = source.getServer();
        CompletableFuture.runAsync(() -> {
            try {
                var view = world.audit().page(page);
                var body = view.index() + "\n" + view.pages() + "\n"
                        + (world.audit().cheatsUsed() ? "Cheats used\n" : "Cheats marker is clear\n")
                        + String.join("\n", view.entries());
                String bounded = body.length() > 8192 ? body.substring(0, 8192) : body;
                server.execute(() -> {
                    if (server.getPlayerManager().getPlayer(player.getUuid()) == player) send(player, "audit", bounded);
                });
            } catch (IOException error) {
                server.execute(() -> source.sendError(Text.literal("EnderLink couldn't read that page of the integrity log.")));
            }
        });
        return 1;
    }

    private static int startById(ServerCommandSource source, UUID id, int seconds) {
        var target = source.getServer().getPlayerManager().getPlayer(id);
        if (target == null) {
            source.sendError(Text.literal("That player left the world. Choose a connected player."));
            return 0;
        }
        return start(source, target, seconds);
    }

    private static int start(ServerCommandSource source, ServerPlayerEntity target, int seconds) {
        var world = require(source);
        if (world == null) return 0;
        var server = source.getServer();
        tick(server, world);
        var update = world.votes().start(source.getPlayer().getUuid(), target.getUuid(), seconds, world.roster(server));
        if (!update.changed()) {
            source.sendError(Text.literal(update.message()));
            return 0;
        }
        var ballot = world.votes().ballot();
        String request = target.getDisplayName().getString() + (seconds == 0 ? " wants access for one command."
                : " wants operator access for " + seconds + " seconds.");
        HostWorld.broadcast(server, request + " Every player except the target must vote yes within 30 seconds.");
        for (var player : server.getPlayerManager().getPlayerList()) {
            if (world.knows(player)) send(player, ballot.voters().contains(player.getUuid()) ? "vote" : "vote-info",
                    ballot.id() + "\n" + request);
        }
        return 1;
    }

    private static int cast(ServerCommandSource source, UUID id, boolean approve) {
        var world = require(source);
        if (world == null) return 0;
        var server = source.getServer();
        tick(server, world);
        var update = world.votes().cast(source.getPlayer().getUuid(), id, approve);
        if (!update.changed()) {
            source.sendError(Text.literal(update.message()));
            return 0;
        }
        notifyUpdate(server, world, update);
        return 1;
    }

    private static void tick(MinecraftServer server, HostWorld world) {
        var update = world.votes().tick(world.roster(server));
        if (update.changed()) notifyUpdate(server, world, update);
    }

    private static void notifyUpdate(MinecraftServer server, HostWorld world, VoteRules.Update update) {
        HostWorld.broadcast(server, update.message());
        if (world.votes().ballot() != null) return;
        for (var player : server.getPlayerManager().getPlayerList()) {
            send(player, "vote-end", "");
            server.getPlayerManager().sendCommandTree(player);
        }
    }

    public static void send(ServerPlayerEntity player, String type, String body) {
        if (ServerPlayNetworking.canSend(player, WorldNotice.ID)) {
            ServerPlayNetworking.send(player, new WorldNotice(type, body));
        }
    }
}
