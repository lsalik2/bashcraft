package net.slk.bashcraft.exec;

/**
 * How to run one segment.
 *
 * @param swallowSuccess hide success messages (the segment feeds a pipe)
 * @param failurePrefix  prepended to error messages, e.g. "[2] "; null when the chain has one command
 * @param test           the segment is the test of an {@code if}, {@code while} or {@code until}, where what
 *                       {@code /execute if} says about its own outcome is hidden
 */
public record RunOptions(boolean swallowSuccess, String failurePrefix, boolean test) {}
