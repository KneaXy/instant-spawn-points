package fr.kneaxy.apparition;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.command.CommandSource;
import net.minecraft.command.Commands;
import net.minecraft.util.text.IFormattableTextComponent;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.StringTextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import net.minecraft.util.text.event.HoverEvent;

/** The /spawnpoints command: a chart of the rule in chat, with buttons. Players do not need the mod to see it. */
final class Panel {
    private static final int[] PLAYERS = {1, 5, 10, 15, 20, 30, 40, 50, 60, 80};
    private static final int[] THREADS = {1, 2, 3, 4, 6, 8, 12, 16};
    private static final TextFormatting[] COLORS = {
        TextFormatting.GRAY, TextFormatting.GREEN, TextFormatting.YELLOW, TextFormatting.GOLD, TextFormatting.RED,
        TextFormatting.LIGHT_PURPLE
    };

    private Panel() {}

    static void register(CommandDispatcher<CommandSource> dispatcher) {
        LiteralArgumentBuilder<CommandSource> set = Commands.func_197057_a("set");
        for (Map.Entry<String, Settings.Entry> setting : Settings.ENTRIES.entrySet()) {
            Settings.Entry entry = setting.getValue();
            set.then(Commands.func_197057_a(setting.getKey())
                .then(Commands.func_197056_a("value", IntegerArgumentType.integer(entry.min, entry.max))
                    .executes(context -> {
                        Settings.reload(); // keep changes just made in the file
                        if (Settings.unreadable) return unreadable(context.getSource());
                        entry.value = IntegerArgumentType.getInteger(context, "value");
                        Settings.save();
                        return show(context.getSource());
                    })));
        }
        dispatcher.register(Commands.func_197057_a("spawnpoints")
            .requires(source -> source.func_197034_c(3))
            .executes(context -> show(context.getSource()))
            .then(set)
            .then(Commands.func_197057_a("reset").executes(context -> {
                Settings.reset();
                return show(context.getSource());
            })));
    }

    /** Saving now would replace the settings that could not be read. */
    private static int unreadable(CommandSource source) {
        source.func_197021_a(text("The config file cannot be read, so nothing was changed. See the server log.", TextFormatting.RED));
        return 0;
    }

    private static int show(CommandSource source) {
        int players = source.func_197028_i().func_71233_x();
        for (ITextComponent line : lines(players, Settings.threads(), Apparition.readyCount())) {
            source.func_197030_a(line, false);
        }
        return Settings.points(players, Settings.threads());
    }

    static List<ITextComponent> lines(int players, int threads, int ready) {
        List<ITextComponent> lines = new ArrayList<>();
        int now = Settings.points(players, threads);
        lines.add(text("--- Instant Spawn Points ---", TextFormatting.AQUA));
        lines.add(text(count(players, "player") + ", " + count(threads, "thread") + ": ", TextFormatting.WHITE)
            .func_230529_a_(text("keeps " + count(now, "point"), color(now)))
            .func_230529_a_(text(" (" + ready + " ready)", TextFormatting.GRAY)));
        if (Settings.FIXED_POINTS != null) {
            lines.add(text("Fixed by the Java argument -Dkneaxyapparition.points. Remove it to use the rule.",
                TextFormatting.YELLOW));
            return lines;
        }

        if (Settings.contradictory()) {
            lines.add(text("minPoints is above maxPoints: maxPoints is used.", TextFormatting.YELLOW));
        }
        int column = nearest(PLAYERS, players);
        int row = nearest(THREADS, threads);
        IFormattableTextComponent header = text("", TextFormatting.WHITE);
        for (int i = 0; i < PLAYERS.length; i++) {
            header.func_230529_a_(text(
                String.format("%02d  ", PLAYERS[i]), i == column ? TextFormatting.WHITE : TextFormatting.DARK_GRAY));
        }
        lines.add(header.func_230529_a_(text("players", TextFormatting.DARK_GRAY)));
        for (int j = 0; j < THREADS.length; j++) {
            IFormattableTextComponent line = text("", TextFormatting.WHITE);
            for (int i = 0; i < PLAYERS.length; i++) {
                int points = Settings.points(PLAYERS[i], THREADS[j]);
                line.func_230529_a_(cell(
                    points, i == column && j == row,
                    count(PLAYERS[i], "player") + ", " + count(THREADS[j], "thread") + ": " + count(points, "point")));
            }
            lines.add(line.func_230529_a_(text(
                count(THREADS[j], "thread"), j == row ? TextFormatting.WHITE : TextFormatting.DARK_GRAY)));
        }

        for (Map.Entry<String, Settings.Entry> setting : Settings.ENTRIES.entrySet()) {
            Settings.Entry entry = setting.getValue();
            int value = entry.value;
            String command = "/spawnpoints set " + setting.getKey() + " ";
            lines.add(button("[-]", TextFormatting.RED, command, value - 1, value > entry.min)
                .func_230529_a_(text(" " + value + " ", TextFormatting.WHITE))
                .func_230529_a_(button("[+]", TextFormatting.GREEN, command, value + 1, value < entry.max))
                .func_230529_a_(text(" " + entry.label, TextFormatting.GRAY)));
        }
        lines.add(click(text("[Default values]", TextFormatting.YELLOW), "/spawnpoints reset"));
        return lines;
    }

    /**
     * One number of the chart, four characters wide like the header. In the game font a space is 4 pixels, a digit 6,
     * and bold adds 1, so " 1" plus two bold spaces is exactly as wide as "10" plus two spaces.
     */
    private static IFormattableTextComponent cell(int points, boolean current, String hover) {
        boolean two = points > 9;
        IFormattableTextComponent number = text(Integer.toString(points), color(points));
        if (current) number.func_240699_a_(TextFormatting.UNDERLINE);
        number.func_240700_a_(style -> style.func_240716_a_(
            new HoverEvent(HoverEvent.Action.field_230550_a_, new StringTextComponent(hover))));
        IFormattableTextComponent cell = text(two ? "" : " ", TextFormatting.WHITE).func_230529_a_(number);
        IFormattableTextComponent end = text("  ", TextFormatting.WHITE);
        if (!two) end.func_240699_a_(TextFormatting.BOLD);
        return cell.func_230529_a_(end);
    }

    private static IFormattableTextComponent button(
            String label, TextFormatting color, String command, int value, boolean usable) {
        return usable ? click(text(label, color), command + value) : text(label, TextFormatting.DARK_GRAY);
    }

    private static IFormattableTextComponent click(IFormattableTextComponent text, String command) {
        return text.func_240700_a_(style -> style
            .func_240715_a_(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
            .func_240716_a_(new HoverEvent(HoverEvent.Action.field_230550_a_, new StringTextComponent(command))));
    }

    private static IFormattableTextComponent text(String text, TextFormatting color) {
        return new StringTextComponent(text).func_240699_a_(color);
    }

    private static TextFormatting color(int points) {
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
