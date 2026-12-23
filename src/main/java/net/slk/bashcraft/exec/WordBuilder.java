package net.slk.bashcraft.exec;

import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * Splits text into words for {@code [ … ]} and {@code for}: at whitespace the author wrote, outside quotes they wrote.
 * A value is added whole and never splits a word or opens a quote by itself. A word wrapped in one pair of written
 * quotes loses the pair.
 */
final class WordBuilder {
    /**
     * A finished word.
     *
     * @param hasValue    a value went into it
     * @param hasQuote    the author wrote a quote in it
     * @param writtenEnds its first and last characters are ones the author wrote
     */
    record Word(String text, boolean hasValue, boolean hasQuote, boolean writtenEnds) {}

    private final Consumer<Word> words;
    private final StringBuilder word = new StringBuilder();
    private boolean started;
    private boolean hasValue;
    private boolean hasQuote;
    private boolean quoteAtStart;
    private boolean writtenStart;
    private boolean writtenEnd;
    private int firstClose = -1;
    /** The open written quote, or 0 outside quotes. */
    private char quote;

    WordBuilder(Consumer<Word> words) {
        this.words = words;
    }

    /** Adds the written text {@code [from, to)}; {@code opensQuote} says whether a quote at an index opens there. */
    void written(String text, int from, int to, IntPredicate opensQuote) {
        for (int k = from; k < to; k++) {
            char c = text.charAt(k);
            if (quote != 0) {
                append(c);
                if (c == '\\' && k + 1 < to) {
                    append(text.charAt(++k));
                } else if (c == quote) {
                    closeQuote();
                }
            } else if (Character.isWhitespace(c)) {
                finish();
            } else if ((c == '"' || c == '\'') && opensQuote.test(k)) {
                openQuote(c);
            } else {
                append(c);
            }
        }
    }

    /** Adds a value to the current word, starting one if needed (even when the value is empty). */
    void value(String text) {
        if (word.isEmpty()) {
            writtenStart = false;
        }
        word.append(text);
        started = true;
        hasValue = true;
        writtenEnd = writtenEnd && text.isEmpty();
    }

    boolean quoted() {
        return quote != 0;
    }

    /** Whether the current word is just the quote that opened it. */
    boolean onlyQuoteOpened() {
        return quote != 0 && word.length() == 1;
    }

    /** Ends the current word, if there is one. */
    void finish() {
        if (started) {
            String text = word.toString();
            if (quoteAtStart && firstClose == text.length() - 1) {
                text = text.substring(1, text.length() - 1);
            }
            words.accept(new Word(text, hasValue, hasQuote, writtenStart && writtenEnd));
        }
        reset();
    }

    /** Drops the current word. */
    void reset() {
        word.setLength(0);
        started = hasValue = hasQuote = quoteAtStart = writtenStart = writtenEnd = false;
        firstClose = -1;
        quote = 0;
    }

    private void append(char c) {
        if (!started) {
            writtenStart = true;
        }
        word.append(c);
        started = true;
        writtenEnd = true;
    }

    private void openQuote(char c) {
        if (!hasQuote && word.isEmpty()) {
            quoteAtStart = true;
        }
        hasQuote = true;
        quote = c;
        append(c);
    }

    private void closeQuote() {
        quote = 0;
        if (quoteAtStart && firstClose < 0) {
            firstClose = word.length() - 1;
        }
    }
}
