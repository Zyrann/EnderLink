package dev.enderlink.client;

import dev.enderlink.mixin.LevelPropertiesAccessor;
import net.minecraft.SharedConstants;
import net.minecraft.world.level.LevelInfo;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.GuestConnection;
import dev.enderlink.transport.JoinCode;
import dev.enderlink.transport.PeerIdentity;
import dev.enderlink.world.HostWorld;
import dev.enderlink.world.JoinProtection;
import dev.enderlink.world.WorldCommands;
import dev.enderlink.world.WorldBackups;
import net.fabricmc.loader.api.FabricLoader;
import dev.enderlink.SafeMode;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerLoginNetworkHandler;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.path.SymlinkValidationException;
import net.minecraft.world.level.storage.LevelSummary;
import org.slf4j.LoggerFactory;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class EnderLinkClient implements ClientModInitializer {
    private static final SystemToast.Type STEAM_TOAST = new SystemToast.Type();
    private static final SystemToast.Type INVITE_TOAST = new SystemToast.Type();
    private static final SystemToast.Type SAFETY_TOAST = new SystemToast.Type();
    private static final long INVITE_LIFETIME = TimeUnit.MINUTES.toNanos(5);
    private static volatile EnderLinkClient instance;

    private record NoticeKey(long peer, SteamService.NoticeKind kind) {}
    private record PendingNotice(SteamService.Notice notice, long expiresAt, boolean presented) {}
    private record HostedLaunch(Path folder, JoinProtection access, List<Path> packs, byte[] archive,
                                TransportManager.Mode transport) {}

    private final Map<NoticeKey, PendingNotice> notices = new LinkedHashMap<>();
    private final ClientWorldFiles worldFiles = new ClientWorldFiles();
    private final SocialChat chat = new SocialChat(FabricLoader.getInstance().getConfigDir().resolve("enderlink/social"));
    private final SteamPlayerNames names = new SteamPlayerNames();
    private final AtomicLong hostingGeneration = new AtomicLong();
    private SteamService steam;
    private TransportManager transports;
    private PartySession party;
    private HostPass hostPass;
    private KeyBinding dashboardKey;
    private volatile IntegratedServer hostServer;
    private volatile Set<Long> connectedGuests = Set.of();
    private volatile List<Path> hostedPacks = List.of();
    private HostedLaunch pendingHostWorld;
    private boolean pendingHostCreation;
    private boolean startupNoticeShown;
    private boolean safeModeShown;

    @Override
    public void onInitializeClient() {
        instance = this;
        try {
            dashboardKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("EnderLink network dashboard",
                    InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F7, "EnderLink"));
        } catch (RuntimeException | LinkageError error) {
            LoggerFactory.getLogger("EnderLink").warn(
                    "Couldn't register the network dashboard shortcut. Open the dashboard from Session tools.", error);
        }
        steam = new SteamService(notice -> MinecraftClient.getInstance().execute(() -> receive(notice)),
                message -> chat.enqueue(steam, message), group -> chat.enqueue(steam, group),
                (peer, kind) -> MinecraftClient.getInstance().execute(() -> sentWorldAction(peer, kind)));
        transports = new TransportManager(steam, FabricLoader.getInstance().getGameDir());
        Netstat.register(steam, transports::metrics);
        party = new PartySession(steam, EnderLinkClient::worldFileNotice);
        hostPass = new HostPass(steam, EnderLinkClient::worldFileNotice, this::openTransferredWorld);
        steam.receivePartySignals(signal -> {
            var client = MinecraftClient.getInstance();
            client.execute(() -> {
                if (SafeMode.failure() == null && !hostPass.receive(client, signal)) party.receive(client, signal);
            });
        });
        worldFiles.register();
        GuestReconnect.register();
        NetworkRoster.register(steam);
        WorldBackups.register(EnderLinkClient::sharing, message ->
                MinecraftClient.getInstance().execute(() -> worldFileNotice(message)));
        WorldCommands.register();
        WorldControls.register();
        ServerLifecycleEvents.SERVER_STARTING.register(HostWorld::load);
        ServerLifecycleEvents.SERVER_STOPPED.register(HostWorld::stop);
        ServerLifecycleEvents.SERVER_STOPPED.register(hostPass::serverStopped);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (server == hostServer) {
                var world = HostWorld.get(server);
                if (world != null) steam.allowReconnect(world.steamId(handler.player.getUuid()));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server instanceof IntegratedServer integrated) {
                names.publish(integrated);
                if (integrated == hostServer) {
                    var world = HostWorld.get(server);
                    if (world != null) connectedGuests = server.getPlayerManager().getPlayerList().stream()
                            .map(player -> world.steamId(player.getUuid()))
                            .filter(id -> id != 0 && id != steam.localPeer())
                            .collect(java.util.stream.Collectors.toUnmodifiableSet());
                }
            }
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            try {
                // Load the optional login mixin before allowing any Steam player connection.
                ServerLoginNetworkHandler.class.getDeclaredMethods();
                for (var type : List.of(PlayerEntity.class, Entity.class, MinecraftServer.class, AbstractClientPlayerEntity.class,
                        ClientPlayNetworkHandler.class, ServerPlayNetworkHandler.class, CommandManager.class,
                        IntegratedServer.class)) type.getDeclaredMethods();
                if (!SafeMode.loginHookReady()) {
                    SafeMode.disable("EnderLink's Minecraft login hook didn't load. Check latest.log for mod conflicts.");
                }
                if (!SafeMode.pauseHookReady()) {
                    SafeMode.disable("EnderLink's pause-menu hook didn't load. Check latest.log for mod conflicts.");
                }
                if (!SafeMode.worldHooksReady()) {
                    SafeMode.disable("EnderLink could not verify the world permission hooks. Check latest.log for mod conflicts.");
                }
            } catch (RuntimeException | LinkageError error) {
                hookFailed("load the Minecraft login hook", error);
            }
            if (SafeMode.failure() == null) {
                try {
                    steam.start();
                } catch (RuntimeException | LinkageError error) {
                    hookFailed("start Steam networking", error);
                }
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            stopHosting();
            chat.flush();
            worldFiles.clear();
            transports.close();
            steam.close();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server == hostServer) stopHosting();
            if (server instanceof IntegratedServer) names.reset();
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ScreenEvents.AFTER_INIT.register(this::addMenuButtons);
    }

    SteamService steam() { return steam; }
    SocialChat chat() { return chat; }

    private void tick(MinecraftClient client) {
        worldFiles.tick();
        String reason = SafeMode.failure();
        if (reason != null) {
            if (!safeModeShown) {
                safeModeShown = true;
                stopHosting();
                notices.clear();
                chat.flush();
                chat.clear();
                worldFiles.clear();
                steam.close();
                toast(SAFETY_TOAST, "EnderLink safe mode", reason);
            }
            return;
        }
        chat.tick(steam);
        hostPass.tick();
        NetworkWarnings.tick(client, steam);
        while (dashboardKey != null && dashboardKey.wasPressed()) {
            if (!(client.currentScreen instanceof NetworkDashboardScreen) && client.world != null && (sharing(client.getServer())
                    || client.getNetworkHandler() != null && client.getNetworkHandler().getConnection() instanceof GuestConnection)) {
                client.setScreen(new NetworkDashboardScreen(client.currentScreen, steam, transports::metrics));
            }
        }
        if (hostServer != null && hostServer != client.getServer()) stopHosting();
        if (pendingHostWorld != null || pendingHostCreation) {
            if (client.currentScreen instanceof TitleScreen || client.currentScreen instanceof HostWorldScreen) {
                pendingHostWorld = null;
                pendingHostCreation = false;
            } else if (client.currentScreen == null && client.world != null && client.player != null && client.getServer() != null) {
                var launch = pendingHostWorld;
                boolean created = pendingHostCreation;
                pendingHostWorld = null;
                pendingHostCreation = false;
                if (created) {
                    openCurrentWorldHosting(client, new GameMenuScreen(true));
                    return;
                }
                if (launch != null && launch.folder().equals(client.getServer().getSavePath(WorldSavePath.ROOT)
                        .toAbsolutePath().normalize())) {
                    startSelectedWorld(client, launch);
                }
            }
        }
        long now = System.nanoTime();
        notices.values().removeIf(entry -> !pending(entry.notice(), now, entry));
        Screen screen = client.currentScreen;
        if (client.isWindowFocused() && (screen instanceof TitleScreen || screen instanceof FriendsScreen
                || screen instanceof GameMenuScreen menu && menu.shouldShowMenu() || screen == null && client.world != null)) {
            var next = notices.values().stream().filter(entry -> !entry.presented()).findFirst().orElse(null);
            if (next != null) {
                review(screen, next.notice());
                return;
            }
        }
        if (startupNoticeShown || !(client.currentScreen instanceof TitleScreen) || steam.status().checking()) return;
        startupNoticeShown = true;
        if (steam.status().ready()) {
            steamReady();
        } else {
            toast(STEAM_TOAST, "Steam", steam.status().message());
        }
    }

    private void addMenuButtons(MinecraftClient client, Screen screen, int width, int height) {
        if (screen instanceof TitleScreen) {
            var buttons = Screens.getButtons(screen);
            var actions = addTitleButtons(buttons, width, height, () -> openHostPicker(client, screen),
                    () -> openFriends(client, screen));
            ScreenEvents.beforeRender(screen).register((title, context, mouseX, mouseY, delta) -> {
                // Other mods can finish arranging the title menu after our init listener.
                if (actions.stream().anyMatch(button -> !button.visible
                        || overlapsMenu(buttons, button, button.getX(), button.getY()))) {
                    positionTitleButtons(buttons, actions, title.width, title.height);
                }
            });
            return;
        }
        if (!(screen instanceof GameMenuScreen menu && menu.shouldShowMenu())) return;
        var buttons = Screens.getButtons(screen);
        var server = client.getServer();
        var handler = client.getNetworkHandler();
        boolean canHost = server != null && client.world != null;
        boolean worldControls = (server != null && HostWorld.managed(server))
                || (handler != null && handler.getConnection() instanceof GuestConnection);
        var actions = addPauseButtons(buttons, width, height,
                canHost ? () -> openCurrentWorldHosting(client, screen) : null,
                () -> openFriends(client, screen),
                worldControls ? () -> WorldControls.command(client, "enderlink") : null);
        if (canHost) updateHostIcon((PartyUi.IconButton) actions.getFirst(), sharing(server));
        ScreenEvents.beforeRender(screen).register((pause, context, mouseX, mouseY, delta) -> {
            if (canHost) updateHostIcon((PartyUi.IconButton) actions.getFirst(), sharing(server));
            if (actions.stream().anyMatch(button -> !button.visible
                    || overlapsMenu(buttons, button, button.getX(), button.getY()))) {
                positionPauseButtons(buttons, actions, pause.width, pause.height);
            }
        });
    }

    static void updateHostIcon(PartyUi.IconButton icon, boolean online) {
        icon.setIcon(PartyUi.Icon.HOST, online ? "Manage hosting" : "Host this world");
    }

    static List<ClickableWidget> addTitleButtons(List<ClickableWidget> buttons, int width, int height,
                                                  Runnable host, Runnable friends) {
        List<ClickableWidget> actions = List.of(PartyUi.titleButton(PartyUi.TitleAction.HOST, host),
                PartyUi.titleButton(PartyUi.TitleAction.FRIENDS, friends));
        positionTitleButtons(buttons, actions, width, height);
        buttons.addAll(actions);
        return actions;
    }

    static void positionTitleButtons(List<ClickableWidget> buttons, List<ClickableWidget> actions, int width, int height) {
        var host = actions.getFirst();
        var friends = actions.getLast();
        int mainMenuRight = width / 2 + 100;
        int gap = width - mainMenuRight;
        int wide = PartyUi.WIDE_TITLE_WIDTH;
        boolean placed = width >= 500 && placeTitlePair(buttons, host, friends, wide,
                width - wide - Math.clamp(gap / 4, 8, 54), height);
        if (!placed) {
            int compact = PartyUi.COMPACT_TITLE_WIDTH;
            placed = placeTitlePair(buttons, host, friends, compact, width - compact - 8, height);
        }
        host.visible = placed;
        friends.visible = placed;
    }

    private static boolean placeTitlePair(List<ClickableWidget> buttons, ClickableWidget host, ClickableWidget friends,
                                          int buttonWidth, int x, int height) {
        if (x < 6) return false;
        host.setWidth(buttonWidth);
        friends.setWidth(buttonWidth);
        int rowStep = host.getHeight() + 4;
        int groupHeight = rowStep + friends.getHeight();
        int preferredY = (height - groupHeight) / 2;
        for (int distance = 0; distance < height; distance++) {
            for (int y : new int[] {preferredY + distance, preferredY - distance}) {
                if (y < 72 || y + groupHeight > height - 14) continue;
                if (overlapsMenu(buttons, host, friends, x, y) || overlapsMenu(buttons, friends, host, x, y + rowStep)) continue;
                host.setPosition(x, y);
                friends.setPosition(x, y + rowStep);
                return true;
            }
        }
        return false;
    }

    static List<ClickableWidget> addPauseButtons(List<ClickableWidget> buttons, int width, int height,
                                                 Runnable host, Runnable friends, Runnable world) {
        var actions = new java.util.ArrayList<ClickableWidget>(3);
        if (host != null) actions.add(new PartyUi.IconButton(PartyUi.Icon.HOST, "Host this world", 0, 0, false, host));
        actions.add(new PartyUi.IconButton(PartyUi.Icon.FRIENDS, "Friends", 0, 0, false, friends));
        if (world != null) actions.add(new PartyUi.IconButton(PartyUi.Icon.WORLD_CONTROLS,
                "EnderLink World", 0, 0, false, world));
        positionPauseButtons(buttons, actions, width, height);
        buttons.addAll(actions);
        return List.copyOf(actions);
    }

    static void positionPauseButtons(List<ClickableWidget> buttons, List<ClickableWidget> actions, int width, int height) {
        var others = buttons.stream().filter(button -> !actions.contains(button)).toList();
        int rowStep = actions.getFirst().getHeight() + 4;
        int groupHeight = (actions.size() - 1) * rowStep + actions.getLast().getHeight();
        int preferredY = (height - groupHeight) / 2;
        for (int x : new int[]{width - PartyUi.COMPACT_TITLE_WIDTH - 8, 8,
                (width - PartyUi.COMPACT_TITLE_WIDTH) / 2}) {
            if (x < 4 || x + PartyUi.COMPACT_TITLE_WIDTH > width - 4) continue;
            for (int distance = 0; distance < height; distance++) {
                for (int y : new int[]{preferredY + distance, preferredY - distance}) {
                    if (y < 6 || y + groupHeight > height - 8) continue;
                    boolean available = true;
                    for (int i = 0; i < actions.size(); i++) {
                        if (overlapsMenu(others, actions.get(i), x, y + i * rowStep)) {
                            available = false;
                            break;
                        }
                    }
                    if (!available) continue;
                    for (int i = 0; i < actions.size(); i++) {
                        actions.get(i).setPosition(x, y + i * rowStep);
                        actions.get(i).visible = true;
                    }
                    return;
                }
            }
        }
        actions.forEach(button -> button.visible = false);
    }

    private static boolean overlapsMenu(List<ClickableWidget> buttons, ClickableWidget button, int x, int y) {
        return overlapsMenu(buttons, button, null, x, y);
    }

    private static boolean overlapsMenu(List<ClickableWidget> buttons, ClickableWidget button,
                                        ClickableWidget otherAction, int x, int y) {
        return buttons.stream().anyMatch(widget -> widget != button && widget != otherAction && widget.visible
                && x - 2 < widget.getX() + widget.getWidth() && x + button.getWidth() + 2 > widget.getX()
                && y - 2 < widget.getY() + widget.getHeight() && y + button.getHeight() + 2 > widget.getY());
    }

    private void openHostPicker(MinecraftClient client, Screen back) {
        if (hostPass.sending()) {
            worldFileNotice("Wait for the world handoff to finish before hosting again.");
            return;
        }
        if (SafeMode.failure() != null) {
            openFriends(client, back);
            return;
        }
        client.setScreen(new HostWorldScreen(back, this::prepareWorldToHost, picker -> {
            CreateWorldScreen.create(client, picker);
            pendingHostCreation = client.currentScreen != picker;
        }));
    }

    private void prepareWorldToHost(Screen picker, LevelSummary world) {
        var client = MinecraftClient.getInstance();
        var storage = client.getLevelStorage();
        Path folder = storage.resolve(world.getName()).toAbsolutePath().normalize();
        try {
            var access = JoinProtection.load(folder);
            var packs = WorldSharing.availablePacks(client.getResourcePackDir(), folder);
            var packPreferences = WorldPackPreferences.load(folder, packs);
            var details = new HostSetupScreen.WorldDetails(world.getDisplayName(), world.getVersion().getString(),
                    world.getLevelInfo());
            var screen = new HostSetupScreen(picker, details, folder, steam, access, packs, packPreferences, null, null,
                    (setup, settings) -> launchHostedWorld(client, setup, world, folder, settings));
            wireSessionTools(client, screen, folder);
            client.setScreen(screen);
        } catch (IOException error) {
            client.setScreen(new net.minecraft.client.gui.screen.DisconnectedScreen(picker,
                    Text.literal("Could not open host setup"), Text.literal(error.getMessage())));
        }
    }

    private void launchHostedWorld(MinecraftClient client, HostSetupScreen setup, LevelSummary world, Path folder,
                                   HostSetupScreen.Settings settings) {
        CompletableFuture.runAsync(() -> {
            try {
                byte[] archive = WorldSharing.createArchive(settings.packs());
                client.execute(() -> {
                    if (client.currentScreen != setup) return;
                    try {
                        if (!world.getDisplayName().equals(settings.name())) {
                            try (var session = client.getLevelStorage().createSession(world.getName())) {
                                session.save(settings.name());
                            }
                        }
                        pendingHostWorld = new HostedLaunch(folder, settings.access(), settings.packs(), archive, settings.transport());
                        client.createIntegratedServerLoader().start(world.getName(), () -> {
                            pendingHostWorld = null;
                            setup.failed("World loading was cancelled. You can try again.");
                            client.setScreen(setup);
                        });
                    } catch (IOException | SymlinkValidationException | RuntimeException error) {
                        pendingHostWorld = null;
                        setup.failed("Couldn't open the world. " + readableError(error));
                    }
                });
            } catch (IOException | RuntimeException error) {
                client.execute(() -> {
                    if (client.currentScreen == setup) setup.failed("Couldn't prepare hosting. " + readableError(error));
                });
            }
        });
    }

    private void startSelectedWorld(MinecraftClient client, HostedLaunch launch) {
        startConfiguredSharing(client, client.getServer(), launch.folder(), launch.access(), launch.packs(),
                launch::archive, launch.transport());
    }

    private void startConfiguredSharing(MinecraftClient client, IntegratedServer server, Path folder,
                                        JoinProtection access, List<Path> packs, PackArchive archive, TransportManager.Mode transport) {
        try {
            var requirements = ClientModRequirements.capture();
            var namespaces = ClientModRequirements.syncedNamespaces();
            var selectedMods = requirements.expand(requirements.suggest(namespaces));
            var clientRegistryMods = ClientModRequirements.clientRegistryMods(FabricLoader.getInstance().getAllMods(), namespaces);
            startSharing(client, server, folder, access, selectedMods, clientRegistryMods, packs, archive, transport, message -> {
                        if (!"Your world is shared.".equals(message)) client.execute(() ->
                                toast(SAFETY_TOAST, "EnderLink hosting", message));
                    });
        } catch (RuntimeException | LinkageError error) {
            hookFailed("check this world's client mod requirements", error);
        }
    }

    private void openFriends(MinecraftClient client, Screen back) {
        String reason = SafeMode.failure();
        if (reason != null) {
            client.setScreen(new net.minecraft.client.gui.screen.DisconnectedScreen(back,
                    Text.literal("EnderLink safe mode"), Text.literal(reason)));
            return;
        }
        var friends = new FriendsScreen(back, this);
        client.setScreen(friends);
    }

    private void openCurrentWorldHosting(MinecraftClient client, Screen back) {
        if (hostPass.sending()) {
            worldFileNotice("Wait for the world handoff to finish before hosting again.");
            return;
        }
        if (SafeMode.failure() != null) {
            openFriends(client, back);
            return;
        }
        var server = client.getServer();
        if (server == null || client.world == null) {
            toast(SAFETY_TOAST, "EnderLink hosting", "Open a singleplayer world first.");
            return;
        }
        Path folder = server.getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
        try {
            var properties = server.getSaveProperties();
            var details = new HostSetupScreen.WorldDetails(properties.getLevelName(),
                    SharedConstants.getGameVersion().getName(), properties.getLevelInfo());
            var access = JoinProtection.load(folder);
            var packs = WorldSharing.availablePacks(client.getResourcePackDir(), folder);
            var packPreferences = WorldPackPreferences.load(folder, packs);
            if (sharing(server) && packPreferences.enabled()) {
                packPreferences = new WorldPackPreferences(true, hostedPacks);
            }
            var screen = new HostSetupScreen(back, details, folder, steam, access, packs, packPreferences,
                    this::stopHosting, this::openAdvancedHosting,
                    (setup, settings) -> startCurrentWorld(client, server, folder, setup, settings));
            wireSessionTools(client, screen, folder);
            client.setScreen(screen);
        } catch (IOException error) {
            client.setScreen(new net.minecraft.client.gui.screen.DisconnectedScreen(back,
                    Text.literal("Could not open host setup"), Text.literal(readableError(error))));
        }
    }

    private void wireSessionTools(MinecraftClient client, HostSetupScreen setup, Path folder) {
        setup.transports(transports, TransportManager.Mode.load(folder));
        setup.sessionTools((back, members) -> {
            var server = client.getServer();
            boolean currentWorld = sharing(server) && folder.equals(server.getSavePath(WorldSavePath.ROOT)
                    .toAbsolutePath().normalize());
            Set<Long> players = currentWorld ? connectedGuests : members;
            var screen = new PartySessionScreen(back, party, players, folder,
                    new PartySessionScreen.SteamServiceAccess(
                            () -> client.setScreen(new NetworkDashboardScreen(client.currentScreen, steam, transports::metrics)),
                            currentWorld ? () -> client.setScreen(new HostPassScreen(client.currentScreen, party, players,
                                    peer -> hostPass.offer(server, folder, peer, connectedGuests))) : null));
            client.setScreen(screen);
        });
    }

    private void openTransferredWorld(Path folder) {
        var client = MinecraftClient.getInstance();
        if (client.world != null || client.getServer() != null || SafeMode.failure() != null) return;
        try {
            var access = JoinProtection.load(folder);
            var available = WorldSharing.availablePacks(client.getResourcePackDir(), folder);
            var preferences = WorldPackPreferences.load(folder, available);
            List<Path> packs = preferences.sharedPacks();
            byte[] archive;
            try {
                archive = WorldSharing.createArchive(packs);
            } catch (IOException missingPacks) {
                archive = WorldSharing.NO_PACKS;
                packs = List.of();
                worldFileNotice("The transferred world is ready. Its packs couldn't be shared on this computer.");
            }
            pendingHostWorld = new HostedLaunch(folder.toAbsolutePath().normalize(), access, packs, archive, TransportManager.Mode.STEAM);
            Screen back = client.currentScreen == null ? new TitleScreen() : client.currentScreen;
            client.createIntegratedServerLoader().start(folder.getFileName().toString(), () -> {
                pendingHostWorld = null;
                client.setScreen(back);
                worldFileNotice("The transferred world is saved. Open it from Host when you're ready.");
            });
        } catch (IOException | RuntimeException error) {
            pendingHostWorld = null;
            worldFileNotice("The transferred world is saved but couldn't open. " + readableError(error));
        }
    }

    private void startCurrentWorld(MinecraftClient client, IntegratedServer server, Path folder,
                                   HostSetupScreen setup, HostSetupScreen.Settings settings) {
        server.execute(() -> {
            if (!server.isRunning()) {
                client.execute(() -> setup.failed("The world closed. Open it again to start hosting."));
                return;
            }
            var properties = server.getSaveProperties();
            if (!properties.getLevelName().equals(settings.name())) {
                if (!(properties instanceof LevelPropertiesAccessor writable)) {
                    client.execute(() -> setup.failed("EnderLink couldn't rename this open world. Use its current name or rename it from the title screen."));
                    return;
                }
                var info = properties.getLevelInfo();
                writable.enderlink$setLevelInfo(new LevelInfo(settings.name(), info.getGameMode(), info.isHardcore(),
                        info.getDifficulty(), info.areCommandsAllowed(), info.getGameRules(), info.getDataConfiguration()));
            }
            client.execute(() -> {
                if (client.getServer() != server || client.currentScreen != setup) return;
                client.setScreen(null);
                startConfiguredSharing(client, server, folder, settings.access(), settings.packs(),
                        () -> WorldSharing.createArchive(settings.packs()), settings.transport());
            });
        });
    }

    private void openAdvancedHosting(Screen back) {
        var client = MinecraftClient.getInstance();
        Consumer<String> result = message -> client.execute(() -> toast(SAFETY_TOAST, "EnderLink hosting", message));
        IntegratedServer server = client.getServer();
        if (server == null || client.world == null) {
            result.accept("Open a singleplayer world first.");
            return;
        }
        var world = server.getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
        try {
            var available = WorldSharing.availablePacks(client.getResourcePackDir(), world);
            var packPreferences = WorldPackPreferences.load(world, available);
            var requirements = ClientModRequirements.capture();
            var namespaces = ClientModRequirements.syncedNamespaces();
            var selectedMods = requirements.suggest(namespaces);
            var clientRegistryMods = ClientModRequirements.clientRegistryMods(FabricLoader.getInstance().getAllMods(), namespaces);
            var protection = new AtomicReference<>(JoinProtection.load(world));
            client.setScreen(new SharingScreen(back, available, packPreferences.sharedPacks(), requirements,
                    selectedMods, clientRegistryMods,
                    screen -> client.setScreen(new HostProtectionScreen(screen, protection.get(), updated -> {
                        protection.set(updated);
                        client.setScreen(screen);
                    })),
                    (selected, requiredMods) -> {
                if (!steam.status().ready()) {
                    client.setScreen(new SteamSetupScreen(client.currentScreen, steam));
                    return;
                }
                if (packPreferences.enabled() || !selected.isEmpty()) {
                    try {
                        new WorldPackPreferences(!selected.isEmpty(), selected).save(world, available);
                    } catch (IOException error) {
                        result.accept("Couldn't save this world's resource pack settings. " + readableError(error));
                        return;
                    }
                }
                client.setScreen(null);
                result.accept("Preparing this world's EnderLink sharing…");
                startSharing(client, server, world, protection.get(), requiredMods, clientRegistryMods, List.copyOf(selected),
                        () -> WorldSharing.createArchive(selected), TransportManager.Mode.STEAM, result);
            }));
        } catch (IOException error) {
            result.accept(readableError(error));
        } catch (RuntimeException | LinkageError error) {
            hookFailed("check this world's client mod requirements", error);
            result.accept("EnderLink couldn't check this world's client mod requirements and entered safe mode.");
        }
    }

    @FunctionalInterface
    private interface PackArchive {
        byte[] read() throws IOException;
    }

    private void startSharing(MinecraftClient client, IntegratedServer server, Path world, JoinProtection settings,
                              Set<String> requiredMods, Set<String> clientRegistryMods, List<Path> selectedPacks, PackArchive packs,
                              TransportManager.Mode mode, Consumer<String> result) {
        hostServer = server;
        hostedPacks = selectedPacks;
        long generation = hostingGeneration.incrementAndGet();
        CompletableFuture.runAsync(() -> {
            try {
                var manifest = Compatibility.capture(true, requiredMods, clientRegistryMods);
                var offer = new JoinPreflight.Offer(manifest, false, packs.read());
                var epic = mode == TransportManager.Mode.STEAM ? CompletableFuture.<PeerIdentity>completedFuture(null)
                        : transports.startEpic();
                epic.whenComplete((epicId, unavailable) -> client.execute(() -> {
                    if (hostingGeneration.get() != generation || client.getServer() != server || SafeMode.failure() != null) return;
                    boolean steamOnline = mode != TransportManager.Mode.EPIC && steam.status().ready();
                    if (!steamOnline && epicId == null) {
                        result.accept(unavailable == null ? steam.status().message() : TransportManager.reason(unavailable));
                        return;
                    }
                    server.execute(() -> {
                        if (hostingGeneration.get() != generation || !server.isRunning()) return;
                        try {
                            settings.save(world);
                            var accounts = new java.util.HashSet<PeerIdentity>();
                            if (steam.status().ready() && steam.localPeer() != 0) accounts.add(PeerIdentity.steam(steam.localPeer()));
                            if (epicId != null) accounts.add(epicId);
                            HostWorld.enable(server, accounts, steamOnline ? PeerIdentity.Backend.STEAM : PeerIdentity.Backend.EPIC);
                            if (epicId != null) transports.host(client, settings, steamOnline, (stream, peer) ->
                                    JoinPreflight.run(transports.epicLoop(), stream, offer, true, ignored -> {
                                        if (hostServer != server || SafeMode.failure() != null) stream.close();
                                        else MinecraftPeers.accept(transports.epicLoop(), stream, peer, server, settings.allowOffline());
                                    }, reason -> LoggerFactory.getLogger("EnderLink").info("Epic join stopped during compatibility: {}", reason)),
                                    result);
                            if (steamOnline) steam.host(settings, stream -> JoinPreflight.run(steam.loop(), stream, offer, true, ignored -> {
                                if (hostServer != server || SafeMode.failure() != null) {
                                    stream.close();
                                    return;
                                }
                                try {
                                    MinecraftPeers.accept(steam.loop(), stream, server, settings.allowOffline());
                                } catch (RuntimeException | LinkageError error) {
                                    stream.close();
                                    hookFailed("open the Minecraft login channel", error);
                                }
                            }, reason -> LoggerFactory.getLogger("EnderLink").info("Steam join stopped during compatibility: {}", reason),
                                    packet -> transports.acceptProof(stream.remotePeer(), packet)), result);
                        } catch (IOException | IllegalArgumentException error) {
                            client.execute(() -> result.accept("Could not share this world. " + readableError(error)));
                        } catch (RuntimeException | LinkageError error) {
                            hookFailed("enable world protection", error);
                        }
                    });
                }));
            } catch (IOException error) {
                client.execute(() -> {
                    if (hostingGeneration.get() == generation) result.accept(readableError(error));
                });
            } catch (RuntimeException | LinkageError error) {
                hookFailed("prepare the world for sharing", error);
            }
        });
    }

    private static String readableError(Exception error) {
        return error.getMessage() == null ? "See latest.log for details." : error.getMessage();
    }

    void stopHosting() {
        hostingGeneration.incrementAndGet();
        var guests = connectedGuests;
        connectedGuests = Set.of();
        hostServer = null;
        hostedPacks = List.of();
        if (!guests.isEmpty() && party != null) party.announceLeaving(guests);
        transports.stopHosting();
        if (!steam.loop().isShuttingDown()) steam.stopHosting();
    }

    public static boolean sharing(IntegratedServer server) {
        var link = instance;
        return server != null && SafeMode.failure() == null && link != null
                && link.hostServer == server && (link.steam.hosting() || link.transports.sharing());
    }

    static String steamDisplayName(long peer) {
        var link = instance;
        if (link == null || link.steam == null || peer == 0) return "";
        var steam = link.steam;
        if (peer == steam.localPeer()) return steam.localName();
        return steam.friends().stream().filter(friend -> friend.id() == peer)
                .map(SteamService.Friend::name).findFirst().orElse("");
    }

    void join(Screen back, long peer) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (back == null) back = new GameMenuScreen(true);
        Screen returnTo = back;
        if (client.world != null) {
            client.setScreen(new ConfirmScreen(confirmed -> {
                if (!confirmed) {
                    client.setScreen(returnTo);
                    return;
                }
                stopHosting();
                var title = new TitleScreen();
                if (client.world != null) client.world.disconnect();
                client.disconnect(title);
                join(new FriendsScreen(title, this), peer);
            }, Text.literal("Leave your current world?"), Text.literal("EnderLink will connect you to your friend's world.")));
            return;
        }
        if (SafeMode.failure() != null) {
            openFriends(client, returnTo);
            return;
        }
        var alternate = steam.friends().stream().filter(friend -> friend.id() == peer && !friend.epicRoute().isEmpty())
                .map(friend -> PeerIdentity.epic(friend.epicRoute())).findFirst().orElse(null);
        JoiningScreen.connect(client, returnTo, worldFiles,
                transports.route(new JoinCode(PeerIdentity.steam(peer), alternate)), null, "");
    }

    void joinCode(Screen back, JoinCode code) {
        if (code.peer().backend() == PeerIdentity.Backend.STEAM && code.alternate() == null) {
            join(back, code.peer().steamId());
            return;
        }
        var client = MinecraftClient.getInstance();
        if (client.world != null) {
            client.setScreen(new ConfirmScreen(confirmed -> {
                if (!confirmed) {
                    client.setScreen(back);
                    return;
                }
                stopHosting();
                var title = new TitleScreen();
                if (client.world != null) client.world.disconnect();
                client.disconnect(title);
                joinCode(new FriendsScreen(title, this), code);
            }, Text.literal("Leave your current world?"), Text.literal("EnderLink will connect you to your friend's world.")));
            return;
        }
        if (SafeMode.failure() != null) {
            openFriends(client, back);
            return;
        }
        JoiningScreen.connect(client, back, worldFiles, transports.route(code), null, "");
    }

    List<SteamService.Notice> notices() {
        return notices.values().stream().map(PendingNotice::notice).filter(this::pending).toList();
    }

    private static NoticeKey key(SteamService.Notice notice) { return new NoticeKey(notice.from(), notice.kind()); }

    boolean pending(SteamService.Notice notice) {
        return pending(notice, System.nanoTime(), notices.get(key(notice)));
    }

    private boolean pending(SteamService.Notice notice, long now, PendingNotice entry) {
        return entry != null && now - entry.expiresAt() < 0 && (notice.kind() != SteamService.NoticeKind.REQUEST
                || steam.hosting());
    }

    void review(Screen back, SteamService.Notice notice) {
        if (!pending(notice)) return;
        var key = key(notice);
        var entry = notices.get(key);
        notices.put(key, new PendingNotice(notice, entry.expiresAt(), true));
        MinecraftClient.getInstance().setScreen(new PartyPromptScreen(back, this, notice));
    }

    void answer(Screen back, SteamService.Notice notice, boolean accept) {
        var client = MinecraftClient.getInstance();
        if (!pending(notice)) {
            client.setScreen(back);
            toast(INVITE_TOAST, "EnderLink", "That invitation or request has expired.");
            return;
        }
        notices.remove(key(notice));
        chat.worldActivity(notice.from(), notice.name(), accept
                ? notice.kind() == SteamService.NoticeKind.INVITE ? "You accepted the world invitation." : "You approved the join request."
                : notice.kind() == SteamService.NoticeKind.INVITE ? "You declined the world invitation." : "You declined the join request.", true);
        if (notice.kind() == SteamService.NoticeKind.INVITE && accept) {
            join(back, notice.from());
            return;
        }
        client.setScreen(back);
        if (notice.kind() == SteamService.NoticeKind.REQUEST) {
            steam.respond(notice.from(), accept, message -> client.execute(() ->
                    toast(INVITE_TOAST, "EnderLink", message)));
        }
    }

    private void steamReady() { toast(STEAM_TOAST, "EnderLink", steam.status().message()); }

    private void receive(SteamService.Notice notice) {
        if (SafeMode.failure() != null) return;
        if (notice.kind() == SteamService.NoticeKind.DECLINED || notice.kind() == SteamService.NoticeKind.UNAVAILABLE) {
            String message = notice.name() + (notice.kind() == SteamService.NoticeKind.DECLINED
                    ? " declined your join request." : " is unavailable for join requests.");
            chat.worldActivity(notice.from(), notice.name(), message, false);
            toast(INVITE_TOAST, "EnderLink", message);
            return;
        }
        var key = key(notice);
        if (pending(notice)) return;
        if (notices.size() >= 16) notices.remove(notices.keySet().iterator().next());
        notices.put(key, new PendingNotice(notice, System.nanoTime() + INVITE_LIFETIME, false));
        chat.worldActivity(notice.from(), notice.name(), notice.kind() == SteamService.NoticeKind.INVITE
                ? "You received a world invitation." : "You received a join request.", false);
        if (notice.kind() == SteamService.NoticeKind.INVITE) {
            var client = MinecraftClient.getInstance();
            Screen screen = client.currentScreen;
            if (!client.isWindowFocused() || !(screen instanceof TitleScreen || screen instanceof FriendsScreen
                    || screen instanceof GameMenuScreen menu && menu.shouldShowMenu() || screen == null && client.world != null)) {
                toast(INVITE_TOAST, "EnderLink invitation", notice.name() + " invited you to their world.");
            }
        }
    }

    private void sentWorldAction(long peer, SteamService.NoticeKind kind) {
        if (SafeMode.failure() != null) return;
        String name = steam.friends().stream().filter(friend -> friend.id() == peer).map(SteamService.Friend::name)
                .findFirst().orElse("Steam friend");
        chat.worldActivity(peer, name, kind == SteamService.NoticeKind.INVITE
                ? "You sent a world invitation." : "You sent a join request.", true);
    }

    static void worldFileNotice(String message) { toast(SAFETY_TOAST, "EnderLink world sharing", message); }

    static void hookFailed(String action, Throwable error) {
        LoggerFactory.getLogger("EnderLink").error("Failed to {}", action, error);
        SafeMode.disable("EnderLink couldn't " + action + ". See latest.log for details.");
    }

    private static void toast(SystemToast.Type type, String title, String message) {
        var client = MinecraftClient.getInstance();
        client.getToastManager().add(SystemToast.create(client, type, Text.literal(title), Text.literal(message)));
    }
}
