package net.slk.bashcraft.mc;

import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.slk.bashcraft.exec.RunOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * The CommandSource one chain segment runs with: forwards output to the invoker's source and
 * records success messages. {@code CommandSourceStackMixin} feeds {@link #capture} and numbers failures.
 */
public final class TeeSource implements CommandSource {
    private final CommandSource target;
    private final RunOptions options;
    private final List<Component> captured = new ArrayList<>();

    public TeeSource(CommandSource target, RunOptions options) {
        this.target = target;
        this.options = options;
    }

    public CommandSource target() {
        return target;
    }

    public RunOptions options() {
        return options;
    }

    public List<Component> captured() {
        return captured;
    }

    public void capture(Component message) {
        captured.add(message);
    }

    /** In the test of an if or a loop, "Test passed" and "Test failed" are noise: the branch taken says it (spec D2 §5.4). */
    @Override
    public void sendSystemMessage(Component message) {
        if (!(options.test() && isConditionOutcome(message))) {
            target.sendSystemMessage(message);
        }
    }

    /** Whether this is what {@code /execute if} without {@code run} says about its outcome, maybe behind a [n] prefix. */
    private static boolean isConditionOutcome(Component message) {
        return message.getContents() instanceof TranslatableContents translatable && translatable.getKey().startsWith("commands.execute.conditional.")
                || message.getSiblings().stream().anyMatch(TeeSource::isConditionOutcome);
    }

    /** Piped segments' success output is hidden from the invoker (it still reaches the admin broadcast and log). */
    @Override
    public boolean acceptsSuccess() {
        return !options.swallowSuccess() && target.acceptsSuccess();
    }

    @Override
    public boolean acceptsFailure() {
        return target.acceptsFailure();
    }

    @Override
    public boolean shouldInformAdmins() {
        return target.shouldInformAdmins();
    }

    @Override
    public boolean alwaysAccepts() {
        return target.alwaysAccepts();
    }
}
