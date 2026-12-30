package fr.kneaxy.apparition;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/** The /spawnpoints command: a chart of the rule in chat, with buttons. Players do not need the mod to see it. */
public final class Panel {
    private static final int[] PLAYERS = {1, 5, 10, 15, 20, 30, 40, 50, 60, 80};
    private static final int[] THREADS = {1, 2, 3, 4, 6, 8, 12, 16};
    private static final ChatFormatting[] COLORS = {
        ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.YELLOW, ChatFormatting.GOLD, ChatFormatting.RED,
        ChatFormatting.LIGHT_PURPLE
    };

    private Panel() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> set = Commands.literal("set");
        for (Map.Entry<String, Settings.Entry> setting : Settings.ENTRIES.entrySet()) {
            Settings.Entry entry = setting.getValue();
            set.then(Commands.literal(setting.getKey())
                .then(Commands.argument("value", IntegerArgumentType.integer(entry.min, entry.max))
                    .executes(context -> {
                        if (!Settings.started()) return notReady(context.getSource());
                        Settings.reload(); // keep changes just made in the file
                        if (Settings.unreadable) return unreadable(context.getSource());
                        entry.value = IntegerArgumentType.getInteger(context, "value");
                        Settings.save();
                        return show(context.getSource());
                    })));
        }
        dispatcher.register(Commands.literal("spawnpoints")
            .requires(source -> source.hasPermission(3))
            .executes(context -> show(context.getSource()))
            .then(set)
            .then(Commands.literal("reset").executes(context -> {
                if (!Settings.started()) return notReady(context.getSource());
                Settings.reset();
                return show(context.getSource());
            })));
    }

    private static int notReady(CommandSourceStack source) {
        source.sendFailure(text("The server is still starting. Try again in a moment.", ChatFormatting.RED));
        return 0;
    }

    /** Saving now would replace the settings that could not be read. */
    private static int unreadable(CommandSourceStack source) {
        source.sendFailure(text("The config file cannot be read, so nothing was changed. See the server log.", ChatFormatting.RED));
        return 0;
    }

    private static int show(CommandSourceStack source) {
        int players = source.getServer().getPlayerCount();
        for (Component line : lines(players, Settings.threads(), Apparition.readyCount())) {
            source.sendSuccess(() -> line, false);
        }
        return Settings.points(players, Settings.threads());
    }

    static List<Component> lines(int players, int threads, int ready) {
        List<Component> lines = new ArrayList<>();
        int now = Settings.points(players, threads);
        lines.add(text("--- Instant Spawn Points ---", ChatFormatting.AQUA));
        lines.add(text(count(players, "player") + ", " + count(threads, "thread") + ": ", ChatFormatting.WHITE)
            .append(text("keeps " + count(now, "point"), color(now)))
            .append(text(" (" + ready + " ready)", ChatFormatting.GRAY)));
        if (Settings.FIXED_POINTS != null) {
            lines.add(text("Fixed by the Java argument -Dkneaxyapparition.points. Remove it to use the rule.",
                ChatFormatting.YELLOW));
            return lines;
        }

        if (Settings.contradictory()) {
            lines.add(text("minPoints is above maxPoints: maxPoints is used.", ChatFormatting.YELLOW));
        }
        int column = nearest(PLAYERS, players);
        int row = nearest(THREADS, threads);
        MutableComponent header = text("", ChatFormatting.WHITE);
        for (int i = 0; i < PLAYERS.length; i++) {
            header.append(text(
                String.format("%02d  ", PLAYERS[i]), i == column ? ChatFormatting.WHITE : ChatFormatting.DARK_GRAY));
        }
        lines.add(header.append(text("players", ChatFormatting.DARK_GRAY)));
        for (int j = 0; j < THREADS.length; j++) {
            MutableComponent line = text("", ChatFormatting.WHITE);
            for (int i = 0; i < PLAYERS.length; i++) {
                int points = Settings.points(PLAYERS[i], THREADS[j]);
                line.append(cell(
                    points, i == column && j == row,
                    count(PLAYERS[i], "player") + ", " + count(THREADS[j], "thread") + ": " + count(points, "point")));
            }
            lines.add(line.append(text(
                count(THREADS[j], "thread"), j == row ? ChatFormatting.WHITE : ChatFormatting.DARK_GRAY)));
        }

        for (Map.Entry<String, Settings.Entry> setting : Settings.ENTRIES.entrySet()) {
            Settings.Entry entry = setting.getValue();
            int value = entry.value;
            String command = "/spawnpoints set " + setting.getKey() + " ";
            lines.add(button("[-]", ChatFormatting.RED, command, value - 1, value > entry.min)
                .append(text(" " + value + " ", ChatFormatting.WHITE))
                .append(button("[+]", ChatFormatting.GREEN, command, value + 1, value < entry.max))
                .append(text(" " + entry.label, ChatFormatting.GRAY)));
        }
        lines.add(click(text("[Default values]", ChatFormatting.YELLOW), "/spawnpoints reset"));
        return lines;
    }

    /**
     * One number of the chart, four characters wide like the header. In the game font a space is 4 pixels, a digit 6,
     * and bold adds 1, so " 1" plus two bold spaces is exactly as wide as "10" plus two spaces.
     */
    private static MutableComponent cell(int points, boolean current, String hover) {
        boolean two = points > 9;
        MutableComponent number = text(Integer.toString(points), color(points));
        if (current) number.withStyle(ChatFormatting.UNDERLINE);
        number.withStyle(style -> style.withHoverEvent(
            new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
        MutableComponent cell = text(two ? "" : " ", ChatFormatting.WHITE).append(number);
        MutableComponent end = text("  ", ChatFormatting.WHITE);
        if (!two) end.withStyle(ChatFormatting.BOLD);
        return cell.append(end);
    }

    private static MutableComponent button(
            String label, ChatFormatting color, String command, int value, boolean usable) {
        return usable ? click(text(label, color), command + value) : text(label, ChatFormatting.DARK_GRAY);
    }

    private static MutableComponent click(MutableComponent text, String command) {
        return text.withStyle(style -> style
            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    private static MutableComponent text(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(color);
    }

    private static ChatFormatting color(int points) {
        return COLORS[Math.max(0, Math.min(points, COLORS.length) - 1)];
    }

    private static String count(int number, String name) {
        return number + " " + name + (number == 1 ? "" : "s");
    }

    /** Last column or row that is not above the current value. */
    private static int nearest(int[] steps, int value) {
        int found = 0;
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] <= value) found = i;
        }
        return found;
    }
}
