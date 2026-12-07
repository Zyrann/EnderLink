package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.Set;

final class RequiredModsScreen extends PartyScreen {
    private final Screen back;
    private final ClientModRequirements requirements;
    private final Set<String> selected;
    private int page;

    RequiredModsScreen(Screen back, ClientModRequirements requirements, Set<String> selected) {
        super(Text.literal("Mods guests need"));
        this.back = back;
        this.requirements = requirements;
        this.selected = selected;
    }

    @Override
    protected void init() {
        int size = Math.min(360, width - 20);
        int x = (width - size) / 2;
        usePanel(x - 5, 2, size + 10, height - 4);
        int visible = Math.max(1, (height - 91) / 23);
        var mods = requirements.candidates();
        var required = requirements.expand(selected);
        int lastPage = Math.max(0, (mods.size() - 1) / visible);
        page = Math.clamp(page, 0, lastPage);
        int first = page * visible;
        for (int i = first; i < Math.min(first + visible, mods.size()); i++) {
            var mod = mods.get(i);
            boolean dependency = required.contains(mod.id()) && !selected.contains(mod.id());
            String state = dependency ? "Dependency" : selected.contains(mod.id()) ? "Required" : "Optional";
            String label = textRenderer.trimToWidth(state + "  " + mod.name(), size - 12);
            var button = button(label, x, 41 + (i - first) * 23, size, () -> {
                if (!selected.remove(mod.id())) selected.add(mod.id());
                refresh();
            });
            button.active = !dependency;
            button.setTooltip(Tooltip.of(Text.literal(mod.id())));
        }
        int half = (size - 4) / 2;
        button("Previous", x, height - 48, half, () -> { page--; refresh(); }).active = page > 0;
        button("Next", x + half + 4, height - 48, half, () -> { page++; refresh(); }).active = page < lastPage;
        button("Done", x, height - 24, size, this::close);
    }

    private ButtonWidget button(String label, int x, int y, int width, Runnable action) {
        return addDrawableChild(PartyUi.button(label, x, y, width, false, action));
    }

    private void refresh() {
        clearChildren();
        init();
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, 8, 0xffffff);
        String help = "Select mods that must run on guests' clients.";
        context.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(help, width - 14), width / 2, 23, 0xd0d0d0);
    }
}
