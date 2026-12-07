package dev.enderlink.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.text.OrderedText;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class ModSyncScreen extends PartyScreen {
    private final Screen back;
    private final Compatibility.Result result;
    private final String minecraft;
    private List<String> rows;
    private List<OrderedText> visibleLines = List.of();
    private String status = "Checking Modrinth for the host's exact files…";
    private Modrinth.Plan plan;
    private boolean checking;
    private boolean installing;
    private int page;
    private int pageSize;
    private ButtonWidget install;
    private ButtonWidget verify;
    private ButtonWidget previous;
    private ButtonWidget next;

    ModSyncScreen(Screen back, Compatibility.Result result, String minecraft) {
        super(Text.literal("Missing or different mods"));
        this.back = back;
        this.result = result;
        this.minecraft = minecraft;
        rows = rowsFor(result, null);
    }

    void verifyInstalled() {
        verifyInstalled(List.of());
    }

    private void verifyInstalled(List<String> installFailures) {
        checking = true;
        plan = null;
        status = "Verifying the files in this instance's mods folder…";
        tick();
        var game = client;
        CompletableFuture.runAsync(() -> {
            Compatibility.DiskReview review;
            try {
                review = result.verifyOnDisk(FabricLoader.getInstance().getGameDir());
            } catch (Exception error) {
                LoggerFactory.getLogger("EnderLink").warn("Couldn't verify the instance mods folder", error);
                game.execute(() -> finish(result, null, "Couldn't verify the mods folder. " + error.getMessage(), installFailures));
                return;
            }
            var remaining = review.remaining();
            String verified = review.verifiedFiles() == 0 ? "" : review.verifiedFiles() + " verified. ";
            if (remaining.missing().isEmpty()) {
                String message = remaining.different().isEmpty() ? verified + "Restart Minecraft to load them."
                        : verified + "Replace the listed files with the host's versions and restart.";
                game.execute(() -> finish(remaining, null, message, installFailures));
                return;
            }
            game.execute(() -> {
                if (game.currentScreen != this) return;
                status = verified + "Checking Modrinth for the remaining files…";
            });
            try {
                var found = Modrinth.find(remaining.missing(), minecraft);
                var instructions = found.downloads().isEmpty() ? "Install the remaining files manually."
                        : "Review the remaining files before downloading.";
                game.execute(() -> finish(remaining, found, verified + instructions, installFailures));
            } catch (Exception error) {
                LoggerFactory.getLogger("EnderLink").warn("Couldn't look up required mods on Modrinth", error);
                game.execute(() -> finish(remaining, null, verified + "Couldn't check Modrinth. " + error.getMessage(), installFailures));
            }
        });
    }

    private void finish(Compatibility.Result remaining, Modrinth.Plan found, String message, List<String> failures) {
        if (client.currentScreen != this) return;
        rows = new ArrayList<>(failures);
        rows.addAll(rowsFor(remaining, found));
        status = failures.isEmpty() ? message : failures.size() + " failed. " + message;
        plan = found;
        checking = false;
        page = 0;
        layoutRows();
        tick();
    }

    private static List<String> rowsFor(Compatibility.Result remaining, Modrinth.Plan plan) {
        var rows = new ArrayList<String>();
        if (plan == null) remaining.missing().forEach(mod -> rows.add("Missing: " + mod.label()));
        else {
            plan.downloads().forEach(file -> rows.add("Modrinth: " + file.file()));
            plan.manual().forEach(mod -> rows.add("Install manually: " + mod));
        }
        remaining.different().forEach(conflict -> rows.add("Replace manually: " + conflict.label()));
        return rows;
    }

    @Override
    protected void init() {
        usePanel(4, 2, width - 8, height - 4);
        pageSize = Math.max(1, (height - 131) / 12);
        int size = Math.min(100, (width - 24) / 2);
        addDrawableChild(PartyUi.button("Back", width / 2 - size - 2, height - 26, size, false, this::close));
        install = addDrawableChild(PartyUi.button("Download", width / 2 + 2, height - 26, size, true, this::install));
        previous = addDrawableChild(PartyUi.button("Previous", width / 2 - size - 2, height - 51, size, false,
                () -> { page--; tick(); }));
        next = addDrawableChild(PartyUi.button("Next", width / 2 + 2, height - 51, size, false,
                () -> { page++; tick(); }));
        int verifyWidth = Math.min(180, width - 24);
        verify = addDrawableChild(PartyUi.button("Verify installed files", (width - verifyWidth) / 2, height - 76,
                verifyWidth, false, this::verifyInstalled));
        layoutRows();
        tick();
    }

    private void layoutRows() {
        visibleLines = rows.stream().flatMap(row -> textRenderer.wrapLines(Text.literal(row), width - 20).stream()).toList();
    }

    private void install() {
        installing = true;
        status = "Downloading and verifying files from Modrinth…";
        tick();
        var game = client;
        var approved = plan;
        CompletableFuture.runAsync(() -> {
            try {
                var failures = Modrinth.install(approved, FabricLoader.getInstance().getGameDir());
                game.execute(() -> {
                    installing = false;
                    if (game.currentScreen == this) verifyInstalled(failures);
                });
            } catch (Exception error) {
                LoggerFactory.getLogger("EnderLink").warn("Couldn't install required mods in the current instance", error);
                game.execute(() -> {
                    installing = false;
                    status = error instanceof InterruptedException ? "Mod downloads were interrupted. Verify installed files before retrying."
                            : "Couldn't install the downloads. " + error.getMessage();
                    tick();
                });
            }
        });
    }

    @Override
    public void tick() {
        int last = Math.max(0, (visibleLines.size() - 1) / pageSize);
        page = Math.clamp(page, 0, last);
        previous.active = page > 0;
        next.active = page < last;
        verify.active = !checking && !installing;
        install.active = !checking && !installing && plan != null && !plan.downloads().isEmpty();
    }

    @Override public void close() { if (!installing) client.setScreen(back); }

    @Override
    protected void renderContents(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderContents(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, 8, 0xffffff);
        int y = 22;
        var lines = textRenderer.wrapLines(Text.literal(status), width - 20);
        for (var line : lines.subList(0, Math.min(lines.size(), 3))) {
            context.drawCenteredTextWithShadow(textRenderer, line, width / 2, y, 0xd0d0d0);
            y += 9;
        }
        y = 53;
        int first = page * pageSize;
        for (var row : visibleLines.subList(first, Math.min(first + pageSize, visibleLines.size()))) {
            context.drawTextWithShadow(textRenderer, row, 10, y, 0xffffff);
            y += 12;
        }
    }
}
