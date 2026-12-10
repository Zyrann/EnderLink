package dev.enderlink.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.List;
import java.util.Set;
import java.util.function.LongConsumer;

final class HostPassScreen extends PartyScreen {
    private final Screen back;
    private final PartySession party;
    private final List<Long> guests;
    private final LongConsumer offer;
    private int index;
    private int left, top, panelWidth;

    HostPassScreen(Screen back, PartySession party, Set<Long> guests, LongConsumer offer) {
        super(Text.literal("Pass hosting"));
        this.back = back;
        this.party = party;
        this.guests = guests.stream().sorted().toList();
        this.offer = offer;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(320, width - 16);
        left = (width - panelWidth) / 2;
        top = (height - 132) / 2;
        usePanel(left, top, panelWidth, 132);
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 10, top + 8, false, this::close));
        var select = addDrawableChild(PartyUi.button(Text.literal(selectedName()), left + 12, top + 73,
                panelWidth - 24, false, this::nextPlayer));
        select.active = guests.size() > 1;
        addDrawableChild(PartyUi.socialButton("Offer handoff", left + 12, top + 101, panelWidth - 24, true,
                this::confirm)).active = !guests.isEmpty();
    }

    private String selectedName() {
        return guests.isEmpty() ? "No guests are connected" : textRenderer.trimToWidth(party.name(guests.get(index)), panelWidth - 38);
    }

    private void nextPlayer(ButtonWidget button) {
        index = (index + 1) % guests.size();
        button.setMessage(Text.literal(selectedName()));
    }

    private void confirm() {
        long peer = guests.get(index);
        client.setScreen(new ConfirmScreen(approved -> {
            client.setScreen(approved ? back : this);
            if (approved) offer.accept(peer);
        }, Text.literal("Pass hosting to " + party.name(peer) + "?"),
                Text.literal("Accepting closes your session and sends a full copy of this world, including player data. Your original save stays on this computer."),
                Text.literal("Send offer"), Text.literal("Cancel")));
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        context.drawText(textRenderer, title, left + 42, top + 14, PartyUi.ACCENT, false);
        var lines = textRenderer.wrapLines(Text.literal("Choose a connected friend to save and continue this world on their computer."),
                panelWidth - 24);
        int y = top + 41;
        for (var line : lines) {
            context.drawText(textRenderer, line, left + 12, y, PartyUi.MUTED, false);
            y += 11;
        }
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }
}
