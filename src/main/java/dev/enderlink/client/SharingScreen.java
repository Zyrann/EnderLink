package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

final class SharingScreen extends Screen {
    private static final int ROW_HEIGHT = 23;
    private final Screen back;
    private final List<Path> available;
    private final LinkedHashSet<Path> selected = new LinkedHashSet<>();
    private final ClientModRequirements requirements;
    private final Set<String> selectedMods;
    private final String registryWarning;
    private final BiConsumer<List<Path>, Set<String>> proceed;
    private int page;
    private String notice;

    SharingScreen(Screen back, List<Path> available, ClientModRequirements requirements,
                  Set<String> selectedMods, Set<String> clientRegistryMods, BiConsumer<List<Path>, Set<String>> proceed) {
        super(Text.literal("Share this world"));
        this.back = back;
        this.available = new ArrayList<>(available);
        this.requirements = requirements;
        this.selectedMods = selectedMods;
        this.registryWarning = clientRegistryMods.isEmpty() ? null : "Client-only mods with synced entries: "
                + String.join(", ", clientRegistryMods.stream().sorted().toList());
        this.proceed = proceed;
    }

    @Override
    protected void init() {
        int contentWidth = Math.min(width - 16, 340);
        int left = (width - contentWidth) / 2;
        int rows = Math.max(1, (height - 112) / ROW_HEIGHT);
        int lastPage = Math.max(0, (available.size() - 1) / rows);
        page = Math.clamp(page, 0, lastPage);
        int start = page * rows;
        for (int index = start; index < Math.min(start + rows, available.size()); index++) {
            Path pack = available.get(index);
            var row = button(label(pack, contentWidth), left, 37 + (index - start) * ROW_HEIGHT, contentWidth, () -> {
                if (!selected.remove(pack)) {
                    if (selected.size() >= WorldSharing.MAX_PACKS) {
                        notice = "Select up to " + WorldSharing.MAX_PACKS + " resource packs.";
                        return;
                    }
                    selected.add(pack);
                }
                notice = null;
                refresh();
            });
            row.setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(pack.getFileName().toString())));
        }
        int half = (contentWidth - 4) / 2;
        int requiredCount = requirements.expand(selectedMods).size();
        button(Text.literal("Mods guests need (" + requiredCount + ")"), left, height - 72, contentWidth,
                () -> client.setScreen(new RequiredModsScreen(this, requirements, selectedMods)));
        button(Text.literal("Previous"), left, height - 48, half, () -> { page--; refresh(); }).active = page > 0;
        button(Text.literal("Next"), left + half + 4, height - 48, half, () -> { page++; refresh(); }).active = page < lastPage;
        button(Text.literal("Back"), left, height - 24, half, this::close);
        button(Text.literal("Open to friends"), left + half + 4, height - 24, half,
                () -> proceed.accept(List.copyOf(selected), requirements.expand(selectedMods)));
    }

    private Text label(Path pack, int space) {
        String prefix = selected.contains(pack) ? "Selected  " : "Share  ";
        return Text.literal(textRenderer.trimToWidth(prefix + pack.getFileName(), space - 10));
    }

    private ButtonWidget button(Text label, int x, int y, int width, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(label, ignored -> action.run()).dimensions(x, y, width, 20).build());
    }

    private void refresh() {
        clearChildren();
        init();
    }

    @Override
    public void filesDragged(List<Path> paths) {
        int added = 0;
        for (Path pack : paths) {
            if (!WorldSharing.isPack(pack) || selected.size() >= WorldSharing.MAX_PACKS) continue;
            if (!available.contains(pack)) available.add(pack);
            if (selected.add(pack)) added++;
        }
        notice = added == 0 ? "Drop a resource pack ZIP or a folder with pack.mcmeta." : null;
        refresh();
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, 8, 0xffffff);
        String message = notice != null ? notice : registryWarning != null ? registryWarning
                : available.isEmpty() ? "No resource packs found. Drop a ZIP or pack folder here."
                : selected.isEmpty() ? "Select resource packs to share, or open the world without them."
                : selected.size() + (selected.size() == 1 ? " resource pack selected." : " resource packs selected.");
        context.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(message, width - 14), width / 2, 22, 0xd0d0d0);
    }
}
