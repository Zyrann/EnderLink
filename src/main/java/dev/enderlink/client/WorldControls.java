package dev.enderlink.client;

import com.mojang.authlib.GameProfile;
import dev.enderlink.world.MutablePlayerProfile;
import dev.enderlink.world.WorldIdentities;
import dev.enderlink.world.WorldNotice;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class WorldControls {
    private WorldControls() {}

    static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> SteamPlayerNames.disconnect());
        ClientPlayNetworking.registerGlobalReceiver(WorldNotice.ID, (notice, context) -> {
            var handler = context.player().networkHandler;
            var client = context.client();
            client.execute(() -> {
                if (!notice.type().equals(SteamPlayerNames.NOTICE)) receive(client, notice);
                else SteamPlayerNames.receive(client, handler, notice.body());
            });
        });
    }

    static void command(MinecraftClient client, String command) {
        var handler = client.getNetworkHandler();
        if (handler != null) handler.sendChatCommand(command);
    }

    private static void receive(MinecraftClient client, WorldNotice notice) {
        Screen back = client.currentScreen;
        switch (notice.type()) {
            case "menu" -> client.setScreen(new Menu(back));
            case "audit" -> {
                var data = notice.body().lines().toList();
                if (data.size() < 3) return;
                try {
                    int page = Integer.parseInt(data.get(0));
                    int pages = Integer.parseInt(data.get(1));
                    client.setScreen(new Audit(back instanceof Audit old ? old.back : back,
                            page, pages, data.subList(2, data.size())));
                } catch (NumberFormatException ignored) {
                    // Ignore an invalid page number.
                }
            }
            case "vote", "vote-info" -> {
                String[] fields = notice.body().split("\n", 2);
                if (fields.length == 2) {
                    try {
                        client.setScreen(new Ballot(back, UUID.fromString(fields[0]), fields[1], notice.type().equals("vote")));
                    } catch (IllegalArgumentException ignored) {
                        // An invalid packet cannot open a ballot.
                    }
                }
            }
            case "vote-end" -> {
                if (back instanceof Ballot ballot) ballot.close();
            }
            case "rename" -> rename(client, notice.body());
        }
    }

    private static void rename(MinecraftClient client, String body) {
        String[] fields = body.split("\n", 2);
        if (client.world == null || fields.length != 2 || !WorldIdentities.isValidName(fields[1])) return;
        UUID id;
        try {
            id = UUID.fromString(fields[0]);
        } catch (IllegalArgumentException malformed) {
            return;
        }
        for (var player : client.world.getPlayers()) {
            if (!player.getUuid().equals(id) || !(player instanceof MutablePlayerProfile renamed)) continue;
            var profile = new GameProfile(id, fields[1]);
            profile.getProperties().putAll(player.getGameProfile().getProperties());
            renamed.enderlink$setProfile(profile);
        }
    }

    private abstract static class WorldScreen extends PartyScreen {
        final Screen back;
        int left, top, panelWidth, panelHeight;

        WorldScreen(String title, Screen back) {
            super(Text.literal(title));
            this.back = back;
        }

        void panel(int maxWidth, int preferredHeight) {
            panelWidth = Math.min(maxWidth, width - 16);
            panelHeight = Math.min(preferredHeight, height - 12);
            left = (width - panelWidth) / 2;
            top = (height - panelHeight) / 2;
            usePanel(left, top, panelWidth, panelHeight);
            addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 10, top + 8, false, this::close));
        }

        ButtonWidget button(String label, int x, int y, int size, boolean primary, Runnable run) {
            return addDrawableChild(PartyUi.socialButton(label, x, y, size, primary, run));
        }

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderBackground(context, mouseX, mouseY, delta);
            context.fill(left + 1, top + 2, left + panelWidth - 1, top + 35, PartyUi.CARD);
            context.fill(left + 1, top + 34, left + panelWidth - 1, top + 35, PartyUi.RULE);
            context.drawText(textRenderer, textRenderer.trimToWidth(title.getString(), panelWidth - 52),
                    left + 42, top + 14, PartyUi.ACCENT, false);
        }

        @Override public void close() { client.setScreen(back); }
        @Override public boolean shouldPause() { return false; }
    }

    private static final class Menu extends WorldScreen {
        private ButtonWidget targetButton;
        private ButtonWidget voteButton;
        private ButtonWidget durationButton;
        private UUID target;
        private int duration;
        private static final List<Integer> DURATIONS = List.of(0, 10, 15, 20);

        private record Candidate(UUID id, String name) {}

        Menu(Screen back) { super("EnderLink World", back); }

        @Override
        protected void init() {
            panel(302, 162);
            int x = left + 17;
            int size = panelWidth - 34;
            int durationWidth = Math.min(90, size / 2);
            int recipientWidth = size - durationWidth - 8;
            targetButton = button("Choose a player", x, top + 77, recipientWidth, false, this::chooseNext);
            durationButton = button(durationLabel(), x + recipientWidth + 8, top + 77, durationWidth, false, () -> {
                duration = (duration + 1) % DURATIONS.size();
                durationButton.setMessage(Text.literal(durationLabel()));
            });
            durationButton.setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal("Change vote duration")));
            voteButton = button("Call vote", x, top + 106, size, true, () -> {
                if (target == null) return;
                command(client, "enderlink vote-id " + target + " " + DURATIONS.get(duration));
                close();
            });
            button("Integrity log", x, top + 132, size, false, () -> command(client, "enderlink audit"));
            tick();
        }

        private List<Candidate> candidates() {
            var handler = client.getNetworkHandler();
            if (handler == null) return List.of();
            return handler.getPlayerList().stream().map(entry -> {
                var profile = entry.getProfile();
                return new Candidate(profile.getId(),
                        SteamPlayerNames.clientLabel(profile.getId(), Text.literal(profile.getName())).getString());
            }).filter(candidate -> !candidate.name().isBlank())
                    .sorted(Comparator.comparing(Candidate::name, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(Candidate::id)).toList();
        }

        private void chooseNext() {
            var options = candidates();
            if (options.isEmpty()) return;
            int index = 0;
            while (index < options.size() && !options.get(index).id().equals(target)) index++;
            target = options.get(index >= options.size() - 1 ? 0 : index + 1).id();
            tick();
        }

        @Override
        public void tick() {
            var options = candidates();
            var selected = options.stream().filter(candidate -> candidate.id().equals(target)).findFirst().orElse(null);
            if (selected == null) target = null;
            targetButton.active = !options.isEmpty();
            voteButton.active = target != null;
            String label = selected == null ? "Choose a player" : selected.name();
            targetButton.setMessage(Text.literal(textRenderer.trimToWidth(label, targetButton.getWidth() - 8)));
        }

        private String durationLabel() {
            int seconds = DURATIONS.get(duration);
            return seconds == 0 ? "One command" : seconds + " seconds";
        }

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderBackground(context, mouseX, mouseY, delta);
            context.fill(left + 10, top + 42, left + panelWidth - 10, top + 102, PartyUi.CARD);
            context.drawText(textRenderer, "Temporary operator vote", left + 17, top + 49, PartyUi.ACCENT, false);
            context.drawText(textRenderer, "Recipient", left + 17, top + 65, PartyUi.MUTED, false);
            context.drawText(textRenderer, "Duration", left + panelWidth - 17 - Math.min(90, (panelWidth - 34) / 2),
                    top + 65, PartyUi.MUTED, false);
        }
    }

    private static final class Ballot extends WorldScreen {
        private final UUID id;
        private final String request;
        private final boolean eligible;
        private final long expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

        Ballot(Screen back, UUID id, String request, boolean eligible) {
            super("Temporary operator vote", back);
            this.id = id;
            this.request = request;
            this.eligible = eligible;
        }

        @Override
        protected void init() {
            panel(302, 138);
            if (eligible) {
                int half = (panelWidth - 40) / 2;
                button("Approve", left + 16, top + panelHeight - 28, half, true, () -> cast(true));
                button("Decline", left + 24 + half, top + panelHeight - 28, half, false, () -> cast(false));
            }
        }

        private void cast(boolean approve) {
            command(client, "enderlink ballot " + id + " " + approve);
            close();
        }

        @Override public void tick() { if (System.nanoTime() - expires >= 0) close(); }

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderBackground(context, mouseX, mouseY, delta);
            int x = left + 16;
            int y = top + 49;
            context.fill(left + 10, top + 42, left + panelWidth - 10, top + panelHeight - 35, PartyUi.CARD);
            for (var line : textRenderer.wrapLines(Text.literal(request), panelWidth - 32)) {
                context.drawText(textRenderer, line, x, y, PartyUi.ACCENT, false);
                y += 11;
            }
            long seconds = Math.max(0, TimeUnit.NANOSECONDS.toSeconds(expires - System.nanoTime()) + 1);
            String hint = eligible ? seconds + " seconds left" : "The recipient does not vote. " + seconds + " seconds left.";
            context.drawText(textRenderer, textRenderer.trimToWidth(hint, panelWidth - 32), x,
                    top + panelHeight - 48, PartyUi.MUTED, false);
        }
    }

    private static final class Audit extends WorldScreen {
        private final List<String> entries;
        private final int filePage;
        private final int filePages;
        private int page;

        Audit(Screen back, int filePage, int filePages, List<String> entries) {
            super("EnderLink integrity log", back);
            this.filePage = filePage;
            this.filePages = filePages;
            this.entries = entries;
        }

        @Override
        protected void init() {
            panel(490, height - 16);
            int last = Math.max(0, (lines().size() - 1) / pageSize());
            page = Math.clamp(page, 0, last);
            int footer = top + panelHeight - 27;
            int right = left + panelWidth;
            button("Previous", left + 10, footer, 68, false, () -> move(-1)).active = page > 0;
            button("Next", right - 78, footer, 68, false, () -> move(1)).active = page < last;
            button("Newer log", left + 10, footer - 24, 68, false,
                    () -> command(client, "enderlink audit " + (filePage - 1))).active = filePage > 0;
            button("Older log", right - 78, footer - 24, 68, false,
                    () -> command(client, "enderlink audit " + (filePage + 1))).active = filePage + 1 < filePages;
        }

        private void move(int delta) { page += delta; clearChildren(); init(); }
        private int pageSize() { return Math.max(1, (panelHeight - 109) / 11); }

        private List<net.minecraft.text.OrderedText> lines() {
            var result = new ArrayList<net.minecraft.text.OrderedText>();
            for (int i = 1; i < entries.size(); i++) {
                result.addAll(textRenderer.wrapLines(Text.literal(entries.get(i)), panelWidth - 32));
            }
            return result;
        }

        @Override
        public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
            super.renderBackground(context, mouseX, mouseY, delta);
            context.fill(left + 10, top + 42, left + panelWidth - 10, top + panelHeight - 56, PartyUi.CARD);
            if (!entries.isEmpty()) context.drawText(textRenderer, entries.getFirst(), left + 16, top + 48,
                    PartyUi.ACCENT, false);
            var lines = lines();
            int start = page * pageSize();
            for (int i = start; i < Math.min(start + pageSize(), lines.size()); i++) {
                context.drawText(textRenderer, lines.get(i), left + 16, top + 63 + (i - start) * 11,
                        PartyUi.MUTED, false);
            }
        }
    }
}
