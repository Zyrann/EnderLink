package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.WorldIcon;
import net.minecraft.client.gui.widget.AlwaysSelectedEntryListWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.text.Text;
import net.minecraft.world.level.storage.LevelSummary;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class HostWorldScreen extends Screen {
    private static final long OPENING_DURATION = 230_000_000L;
    private static final long BACKDROP_LEAD = 28_000_000L;
    private static final int INITIAL_BACKDROP_OPACITY = 82;
    private static final int BACKDROP_OPACITY = 124;
    private static final int SEARCH_TOP = 40;
    private static final int LIST_TOP = 93;
    private final Screen back;
    private final BiConsumer<Screen, LevelSummary> load;
    private final Consumer<Screen> create;
    private long openedAt;
    private final Map<String, WorldIcon> icons = new HashMap<>();
    private List<LevelSummary> saved = List.of();
    private WorldList worlds;
    private TextFieldWidget search;
    private ButtonWidget next;
    private String status;
    private boolean loaded;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;

    HostWorldScreen(Screen back, BiConsumer<Screen, LevelSummary> load, Consumer<Screen> create) {
        super(Text.literal("Host a world"));
        this.back = back;
        this.load = load;
        this.create = create;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(336, width - 24);
        panelHeight = Math.min(266, height - 18);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        if (back.width != width || back.height != height) back.resize(client, width, height);
        var closeButton = new PartyUi.IconButton(PartyUi.Icon.CLOSE, "Close world picker",
                left + panelWidth - 33, top + 11, false, this::close);
        closeButton.setWidth(20);
        addDrawableChild(closeButton);
        String query = search == null ? "" : search.getText();
        search = addDrawableChild(new TextFieldWidget(textRenderer, left + 32, top + SEARCH_TOP + 6,
                panelWidth - 51, 13, Text.literal("Search worlds")));
        search.setDrawsBackground(false);
        search.setPlaceholder(Text.literal("Search"));
        search.setMaxLength(128);
        search.setText(query);
        addDrawableChild(PartyUi.button("Create new world", left + 14, top + 66, panelWidth - 28, false,
                () -> create.accept(this)));
        var current = addDrawableChild(new WorldList());
        worlds = current;
        int footerY = top + panelHeight - 32;
        next = addDrawableChild(PartyUi.button("Next", left + 14, footerY, panelWidth - 28, true, () -> {
            var selection = worlds.getSelectedOrNull();
            if (selection != null) load.accept(this, selection.world);
        }));
        next.active = false;
        search.setChangedListener(ignored -> filter());
        readWorlds(current);
    }

    @Override
    protected void setInitialFocus() { setInitialFocus(search); }

    private void readWorlds(WorldList current) {
        var game = client;
        var storage = game.getLevelStorage();
        loaded = false;
        status = "Loading saved worlds…";
        CompletableFuture.supplyAsync(() -> {
            try {
                return storage.getLevelList();
            } catch (Exception error) {
                throw new CompletionException(error);
            }
        }).thenCompose(storage::loadSummaries).whenComplete((summaries, error) -> game.execute(() -> {
            if (game.currentScreen != this || worlds != current) return;
            if (error != null) {
                LoggerFactory.getLogger("EnderLink").warn("Could not list worlds to host", error);
                status = "Couldn't read saved worlds. See latest.log.";
                return;
            }
            saved = summaries.stream().filter(LevelSummary::isSelectable).toList();
            loaded = true;
            filter();
        }));
    }

    private void filter() {
        if (!loaded) return;
        String query = search.getText();
        var matches = saved.stream().filter(world -> matchesQuery(world.getDisplayName(), world.getName(), query)).toList();
        worlds.populate(matches);
        status = !matches.isEmpty() ? "" : saved.isEmpty() ? "No saved worlds yet." : "No matching worlds.";
    }

    static boolean matchesQuery(String displayName, String folderName, String query) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        return displayName.toLowerCase(Locale.ROOT).contains(needle)
                || folderName.toLowerCase(Locale.ROOT).contains(needle);
    }

    @Override public void close() { client.setScreen(back); }

    @Override
    public void onDisplayed() {
        super.onDisplayed();
        openedAt = 0;
    }

    @Override
    public void removed() {
        icons.values().forEach(WorldIcon::close);
        icons.clear();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        if (openedAt == 0) openedAt = now;
        long elapsed = now - openedAt;
        double fraction = Math.clamp((double) (elapsed - BACKDROP_LEAD) / (OPENING_DURATION - BACKDROP_LEAD), 0.0, 1.0);
        double progress = fraction * fraction * (3.0 - 2.0 * fraction);
        int targetTop = (height - panelHeight) / 2 + (int) Math.round(9 * (1 - progress));
        if (targetTop != top) {
            int shift = targetTop - top;
            for (var child : children()) {
                if (child instanceof ClickableWidget widget) widget.setY(widget.getY() + shift);
            }
            top = targetTop;
        }
        back.render(context, -1, -1, delta);
        // Flush title text before drawing the backdrop and modal over it.
        context.draw();
        double dim = Math.clamp((double) elapsed / OPENING_DURATION, 0.0, 1.0);
        int opacity = INITIAL_BACKDROP_OPACITY + (int) Math.round((BACKDROP_OPACITY - INITIAL_BACKDROP_OPACITY) * dim);
        context.fill(0, 0, width, height, opacity << 24 | 0x080e0e);
        context.draw();
        if (elapsed < BACKDROP_LEAD) return;

        var matrices = context.getMatrices();
        matrices.push();
        try {
            matrices.translate(0, 0, 200);
            super.render(context, mouseX, mouseY, delta);
            context.draw();
        } finally {
            matrices.pop();
        }
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        PartyUi.frame(context, left, top, panelWidth, panelHeight);
        context.drawTextWithShadow(textRenderer, getTitle(), left + 14, top + 17, PartyUi.ACCENT);
        drawSearch(context);
        if (status != null && !status.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, status, width / 2, top + LIST_TOP + 12, PartyUi.MUTED);
        }
    }

    private void drawSearch(DrawContext context) {
        int x = left + 14;
        int y = top + SEARCH_TOP;
        int right = left + panelWidth - 14;
        int color = search.isFocused() ? PartyUi.ACCENT : PartyUi.MUTED;
        context.fill(x, y, right, y + 20, search.isFocused() ? PartyUi.TEAL : PartyUi.RULE);
        context.fill(x + 1, y + 1, right - 1, y + 19, PartyUi.CARD);

        PartyUi.Icon.SEARCH.render(context, x + 4, y + 5, color);
    }

    private WorldIcon loadIcon(LevelSummary world) {
        var icon = WorldIcon.forWorld(client.getTextureManager(), "enderlink/" + world.getName());
        var path = world.getIconPath();
        if (path != null && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                icon.load(NativeImage.read(input));
            } catch (IOException | RuntimeException error) {
                LoggerFactory.getLogger("EnderLink").debug("Couldn't read the preview for {}", world.getName(), error);
            }
        }
        return icon;
    }

    private final class WorldList extends AlwaysSelectedEntryListWidget<WorldEntry> {
        WorldList() {
            super(HostWorldScreen.this.client, panelWidth - 28, Math.max(1, panelHeight - LIST_TOP - 42), top + LIST_TOP, 34);
            setX(left + 14);
            centerListVertically = false;
        }

        void populate(List<LevelSummary> summaries) {
            setFocused(null);
            setSelected(null);
            replaceEntries(summaries.stream().map(WorldEntry::new).toList());
            setScrollAmount(0);
        }

        @Override public int getRowWidth() { return getWidth() - 24; }
        @Override protected int getScrollbarX() { return getX() + getWidth() - 6; }
        @Override protected void drawMenuListBackground(DrawContext context) {}
        @Override protected void drawHeaderAndFooterSeparators(DrawContext context) {}
        @Override protected void drawSelectionHighlight(DrawContext context, int y, int width, int height,
                                                        int borderColor, int fillColor) {}

        @Override
        public void setSelected(WorldEntry entry) {
            super.setSelected(entry);
            if (next != null) next.active = entry != null;
        }
    }

    private final class WorldEntry extends AlwaysSelectedEntryListWidget.Entry<WorldEntry> {
        private final LevelSummary world;

        WorldEntry(LevelSummary world) { this.world = world; }

        @Override public Text getNarration() { return Text.literal(world.getDisplayName()); }

        @Override
        public void render(DrawContext context, int index, int y, int x, int width, int height,
                           int mouseX, int mouseY, boolean hovered, float delta) {
            boolean selected = worlds.getSelectedOrNull() == this;
            int fill = selected ? PartyUi.CARD_SELECTED : hovered ? PartyUi.CARD_HOVER : PartyUi.CARD;
            context.fill(x, y, x + width, y + height, fill);
            if (selected) context.fill(x, y, x + 2, y + height, PartyUi.TEAL);
            var icon = icons.computeIfAbsent(world.getName(), ignored -> loadIcon(world));
            context.drawTexture(icon.getTextureId(), x + 6, y + 4, 22, 22, 0f, 0f, 64, 64, 64, 64);
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(world.getDisplayName(), width - 42),
                    x + 34, y + 5, PartyUi.INK);
            String details = world.getVersion().getString() + "  ·  " + world.getName();
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(details, width - 42),
                    x + 34, y + 17, PartyUi.MUTED);
        }
    }
}
