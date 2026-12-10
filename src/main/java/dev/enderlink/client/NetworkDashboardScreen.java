package dev.enderlink.client;

import dev.enderlink.steam.SteamService;
import dev.enderlink.transport.PeerTransport;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/** A read-only dashboard for the current client-to-peer links. */
final class NetworkDashboardScreen extends PartyScreen {
    private static final int ROW_HEIGHT = 35;
    private static final int WARNING = 0xfff2bd79;
    private final Screen back;
    private final SteamService steam;
    private final Supplier<Map<String, PeerTransport.Metrics>> epic;
    private int left, top, panelWidth, panelHeight;
    private double scroll;

    private record Row(String name, PeerTransport.Metrics metric) {}

    NetworkDashboardScreen(Screen back, SteamService steam, Supplier<Map<String, PeerTransport.Metrics>> epic) {
        super(Text.literal("EnderLink network"));
        this.back = back;
        this.steam = steam;
        this.epic = epic;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(370, width - 16);
        panelHeight = Math.min(260, height - 16);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        usePanel(left, top, panelWidth, panelHeight);
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 10, top + 8, false, this::close));
    }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        draw(context, getTitle().getString(), left + 43, top + 14, panelWidth - 52, PartyUi.ACCENT);
        context.fill(left + 1, top + 34, left + panelWidth - 1, top + 35, PartyUi.RULE);

        var rows = rows();
        if (rows.isEmpty()) {
            String reason = steam.status().ready() ? "No active Steam measurements yet." : steam.status().message();
            draw(context, reason, left + 12, top + 51, panelWidth - 24, PartyUi.MUTED);
            return;
        }

        int x = left + 10;
        int start = top + 43;
        int bottom = top + panelHeight - 24;
        int lineWidth = panelWidth - 22;
        scroll = Math.clamp(scroll, 0, maxScroll(rows.size()));
        int y = start - (int) scroll;
        context.enableScissor(x, start, x + lineWidth, bottom);
        try {
            for (var row : rows) {
                var stat = row.metric();
                context.fill(x, y, x + lineWidth, y + ROW_HEIGHT - 3, PartyUi.CARD);
                boolean poor = ConnectionHealth.poor(stat);
                draw(context, row.name() + (poor ? "  •  Poor connection" : ""), x + 5, y + 3, lineWidth - 10,
                        poor ? WARNING : PartyUi.INK);
                String ping = stat.pingMillis() < 0 ? "—" : stat.pingMillis() + " ms";
                draw(context, "Ping " + ping + "   Est. loss ↓ " + loss(stat.inboundLossPercent())
                        + " / ↑ " + loss(stat.outboundLossPercent()), x + 5, y + 12, lineWidth - 10, PartyUi.MUTED);
                draw(context, route(stat) + "   ↓ " + rate(stat.inboundBytesPerSecond())
                        + "  ↑ " + rate(stat.outboundBytesPerSecond()), x + 5, y + 22, lineWidth - 10, PartyUi.MUTED);
                y += ROW_HEIGHT;
            }
        } finally {
            context.disableScissor();
        }
        draw(context, "Latest peer sample · ↓ receive · ↑ send", x, bottom + 7, lineWidth, PartyUi.MUTED);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        double max = maxScroll(steam.connectionMetrics().size() + epic.get().size()
                + NetworkRoster.hostObserved(client.getNetworkHandler()).size());
        if (max == 0 || mouseX < left || mouseX >= left + panelWidth || mouseY < top || mouseY >= top + panelHeight) {
            return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        }
        scroll = Math.clamp(scroll - vertical * ROW_HEIGHT, 0, max);
        return true;
    }

    private ArrayList<Row> rows() {
        var rows = new ArrayList<Row>();
        var friends = steam.friends();
        var links = steam.connectionMetrics();
        for (var link : links.entrySet().stream().sorted((a, b) -> Long.compareUnsigned(a.getKey(), b.getKey())).toList()) {
            String name = friends.stream().filter(friend -> friend.id() == link.getKey())
                    .map(SteamService.Friend::name).findFirst().orElse(steam.hosting() ? "Steam guest" : "Host");
            rows.add(new Row(steam.hosting() ? name : name + " (direct view)", link.getValue()));
        }
        for (var link : NetworkRoster.hostObserved(client.getNetworkHandler())) {
            String name = client.player != null && client.player.getUuid().equals(link.player()) ? "You"
                    : SteamPlayerNames.clientLabel(link.player(), Text.empty()).getString();
            rows.add(new Row((name.isBlank() ? "Guest" : name) + " (host view)", link.metrics()));
        }
        for (var link : epic.get().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            rows.add(new Row("Epic peer " + link.getKey().substring(0, 8), link.getValue()));
        }
        return rows;
    }

    private int maxScroll(int links) { return Math.max(0, links * ROW_HEIGHT - (panelHeight - 67)); }

    private void draw(DrawContext context, String text, int x, int y, int available, int color) {
        if (available > 0) context.drawText(textRenderer, textRenderer.trimToWidth(text, available), x, y, color, false);
    }

    private static String route(PeerTransport.Metrics metric) {
        return switch (metric.route()) {
            case UNKNOWN -> "Route unknown";
            case DIRECT -> "Direct";
            case RELAY -> metric.relay().isEmpty() ? "Relay" : "Relay " + metric.relay().toUpperCase(Locale.ROOT);
        };
    }

    private static String loss(float value) {
        return value < 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", value);
    }

    private static String rate(float bytesPerSecond) {
        return bytesPerSecond < 0 ? "—" : String.format(Locale.ROOT, "%.1f KiB/s", bytesPerSecond / 1024);
    }

    @Override public void close() { client.setScreen(back); }
    @Override public boolean shouldPause() { return false; }
}
