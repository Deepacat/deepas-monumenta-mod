package net.deepacat.deepamonu.features.commands.debug;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.deepacat.deepamonu.DMMClient;
import net.deepacat.deepamonu.utils.ChatUtil;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Dumps the open Runestone Codex page to a timestamped text file.
 *
 * <p>The Codex is a container screen, so each page is read directly from the
 * current menu slots. The button stays available when the player changes
 * pages; every press writes a new file instead of overwriting the previous
 * page.</p>
 */
public final class DumpCodexGui {
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);
    private static final Component BUTTON_LABEL =
            Component.translatable("text.deepamonu.debug.codexDumpButton");
    private static final Component BUTTON_TOOLTIP =
            Component.translatable("text.deepamonu.debug.codexDumpButton.tooltip");

    /** Dump sequence per Codex title, used as a human-readable page hint. */
    private static final Map<String, Integer> PAGE_COUNTERS = new HashMap<>();

    private DumpCodexGui() {
    }

    public static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!isCodexScreen(screen)) return;

            int width = 88;
            Button button = Button.builder(BUTTON_LABEL, ignored -> run())
                    .bounds(Math.max(4, screen.width - width - 4), 4, width, 16)
                    .tooltip(Tooltip.create(BUTTON_TOOLTIP))
                    .build();
            Screens.getButtons(screen).add(button);
        });
    }

    private static boolean isCodexScreen(Screen screen) {
        if (screen == null) return false;
        String title = screen.getTitle().getString().trim().toLowerCase(Locale.ROOT);
        return title.startsWith("rs handbook")
                || title.contains("runestone codex")
                || title.contains("codex")
                || title.contains("card storage")
                || title.contains("deck overview")
                || title.contains("active deck");
    }

    public static void run() {
        Minecraft mc = Minecraft.getInstance();
        Screen screen = mc.screen;
        if (!isCodexScreen(screen)) {
            ChatUtil.sendWarn(Component.translatable("text.deepamonu.command.debugDumpCodexNoScreen"));
            return;
        }

        try {
            DumpResult result = writeDump(mc, screen);
            String relative = FabricLoader.getInstance().getGameDir()
                    .relativize(result.file).toString().replace('\\', '/');
            ChatUtil.send(Component.translatable("text.deepamonu.command.debugDumpCodex",
                    result.entries, relative));
            DMMClient.LOGGER.info("[Debug] Dumped {} Codex GUI entries to {}",
                    result.entries, relative);
        } catch (IOException exception) {
            DMMClient.LOGGER.error("[Debug] Failed to write Codex GUI dump", exception);
            ChatUtil.sendWarn(Component.translatable("text.deepamonu.command.debugDumpCodexFailed"));
        }
    }

    private record DumpResult(Path file, int entries) {
    }

    private static DumpResult writeDump(Minecraft mc, Screen screen) throws IOException {
        String title = screen.getTitle().getString();
        String pageKey = screen.getClass().getName() + "|" + title.toLowerCase(Locale.ROOT);
        int pageHint = PAGE_COUNTERS.merge(pageKey, 1, Integer::sum);

        StringBuilder out = new StringBuilder();
        out.append("Deepa's Monumenta Mod - Runestone Codex dump\n");
        out.append("Time: ").append(LocalDateTime.now()).append('\n');
        out.append("Screen: ").append(screen.getClass().getName()).append('\n');
        out.append("Title: ").append(oneLine(title)).append('\n');
        out.append("Page hint: ").append(pageHint)
                .append(" (dump sequence for this title this session)\n");
        out.append("Screen size: ").append(screen.width).append('x').append(screen.height).append('\n');

        int entryCount = 0;
        if (screen instanceof AbstractContainerScreen<?> container) {
            entryCount += dumpContainer(mc, container, out);
        }

        out.append('\n');
        dumpWidgets(mc, screen, out);

        Path directory = FabricLoader.getInstance().getGameDir().resolve("deepamonu-dumps");
        Files.createDirectories(directory);
        Path file = nextFile(directory);
        Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
        return new DumpResult(file, entryCount);
    }

    private static Path nextFile(Path directory) {
        String timestamp = FILE_TIME.format(LocalDateTime.now());
        Path file = directory.resolve("codex-" + timestamp + ".txt");
        int suffix = 2;
        while (Files.exists(file)) {
            file = directory.resolve("codex-" + timestamp + "-" + suffix++ + ".txt");
        }
        return file;
    }

    private static int dumpContainer(Minecraft mc, AbstractContainerScreen<?> container, StringBuilder out) {
        out.append("Menu: ").append(container.getMenu().getClass().getName()).append('\n');
        out.append("Container id: ").append(container.getMenu().containerId).append('\n');
        out.append("Slots: ").append(container.getMenu().slots.size()).append('\n');

        int entries = 0;
        int skippedPlayerSlots = 0;
        for (Slot slot : container.getMenu().slots) {
            if (mc.player != null && slot.container == mc.player.getInventory()) {
                skippedPlayerSlots++;
                continue;
            }

            ItemStack stack = slot.getItem();
            out.append('\n');
            out.append("Slot ").append(slot.index)
                    .append(" (container slot ").append(slot.getContainerSlot()).append(")\n");
            out.append("  gui position: ").append(slot.x).append(", ").append(slot.y).append('\n');

            if (stack.isEmpty()) {
                out.append("  empty\n");
                entries++;
                continue;
            }

            entries++;
            out.append("  item: ").append(BuiltInRegistries.ITEM.getKey(stack.getItem())).append('\n');
            out.append("  count: ").append(stack.getCount()).append('\n');
            out.append("  name: ").append(oneLine(stack.getHoverName().getString())).append('\n');
            out.append("  custom name: ").append(stack.hasCustomHoverName()).append('\n');
            if (stack.isDamageableItem()) {
                out.append("  damage: ").append(stack.getDamageValue()).append('/')
                        .append(stack.getMaxDamage()).append('\n');
            }

            CompoundTag tag = stack.getTag();
            if (tag != null) {
                out.append("  nbt: ").append(tag).append('\n');
            }

            List<Component> tooltip = screenTooltip(mc, container, stack);
            for (int i = 0; i < tooltip.size(); i++) {
                Component line = tooltip.get(i);
                out.append("  tooltip[").append(i).append("]: ")
                        .append(oneLine(line.getString())).append('\n');
                out.append("  tooltipJson[").append(i).append("]: ")
                        .append(Component.Serializer.toJson(line)).append('\n');
            }
        }

        out.append("\nSkipped player inventory slots: ").append(skippedPlayerSlots).append('\n');
        return entries;
    }

    private static List<Component> screenTooltip(Minecraft mc, Screen screen, ItemStack stack) {
        try {
            return screen.getTooltipFromItem(mc, stack);
        } catch (RuntimeException exception) {
            DMMClient.LOGGER.warn("[Debug] Failed to build Codex tooltip for {}", stack.getItem(), exception);
            return List.of();
        }
    }

    private static void dumpWidgets(Minecraft mc, Screen screen, StringBuilder out) {
        out.append("Widgets:\n");
        for (var child : screen.children()) {
            if (!(child instanceof AbstractWidget widget)) continue;
            if (widget.getMessage().getString().equals(BUTTON_LABEL.getString())) continue;

            out.append("  ").append(widget.getClass().getSimpleName())
                    .append(": '").append(oneLine(widget.getMessage().getString())).append('\'')
                    .append(" at ").append(widget.getX()).append(", ").append(widget.getY())
                    .append(" size ").append(widget.getWidth()).append('x').append(widget.getHeight())
                    .append(" visible=").append(widget.visible)
                    .append(" active=").append(widget.active)
                    .append('\n');

            Tooltip tooltip = widget.getTooltip();
            if (tooltip != null) {
                for (FormattedCharSequence line : tooltip.toCharSequence(mc)) {
                    StringBuilder text = new StringBuilder();
                    line.accept((index, style, codePoint) -> {
                        text.appendCodePoint(codePoint);
                        return true;
                    });
                    out.append("    tooltip: ").append(oneLine(text.toString())).append('\n');
                }
            }
        }
    }

    private static String oneLine(String text) {
        return text.replace("\r", "\\r").replace("\n", "\\n");
    }
}
