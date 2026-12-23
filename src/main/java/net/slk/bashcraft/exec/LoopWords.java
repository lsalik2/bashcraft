package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.Quotes;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words a {@code for} runs through (spec D2 §4). What the author wrote splits at spaces outside quotes, as in
 * {@code [ … ]}; a value outside quotes gives a word per item (a list) or per space-separated piece (anything else);
 * {@code {A..B}} counts. A range is kept as its ends, so a long count costs nothing to work out or to keep.
 */
final class LoopWords extends AbstractList<String> {
    static final int MAX_WORDS = 10_000;
    private static final Pattern RANGE = Pattern.compile("\\{([+-]?\\d{1,18})\\.\\.([+-]?\\d{1,18})}");

    /** A word, or (when {@code word} is null) numbers from {@code first} on; {@code start} is the index of its first word. */
    private record Piece(int start, String word, long first, int step) {}

    private final List<Piece> pieces = new ArrayList<>();
    private int size;
    private int length;

    private LoopWords() {}

    @Override
    public String get(int index) {
        java.util.Objects.checkIndex(index, size);
        int low = 0;
        int high = pieces.size() - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (pieces.get(middle).start() <= index) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        Piece piece = pieces.get(low);
        return piece.word() != null ? piece.word() : Long.toString(piece.first() + (long) (index - piece.start()) * piece.step());
    }

    @Override
    public int size() {
        return size;
    }

    /** How many characters keeping these words takes, a range counting as it is written and each word one more. */
    int length() {
        return length;
    }

    private void add(String written, Piece piece, long words) throws ExpansionException {
        if (size + words > MAX_WORDS) {
            throw new ExpansionException("for: more than " + MAX_WORDS + " words");
        }
        pieces.add(piece);
        size += (int) words;
        length += written.length() + 1;
        // One more than the text itself could be: it needs no space after its last word.
        Expander.checkLength(length - 1);
    }

    /** What a chain in {@code $( … )} produced: as text, and as the words it gives outside quotes. */
    record Value(String text, List<String> items) {}

    @FunctionalInterface
    interface Substituter {
        Value run(String chain) throws ExpansionException;
    }

    /**
     * @param input       the piped value for placeholders, or null
     * @param inputItems  the words {@code {value}} gives outside quotes, or null without {@code input}
     * @param positionals the alias call's words while an alias body runs, else null
     */
    static LoopWords of(String text, Variables variables, int lastStatus, Substituter substituter, Expander.PipeInput input,
                           List<String> inputItems, Arguments positionals) throws ExpansionException {
        List<Expander.Reference> references = Expander.scan(text, input != null, positionals != null);
        Expander.checkCount(references);
        List<WordBuilder.Word> words = new ArrayList<>();
        WordBuilder builder = new WordBuilder(words::add);
        boolean elevated = variables.elevated();
        long length = text.length();
        int from = 0;
        for (Expander.Reference reference : references) {
            builder.written(text, from, reference.start(), k -> Quotes.opensQuote(text, k));
            from = reference.end();
            boolean everyArgument = reference.kind() == Expander.Kind.POSITIONAL && reference.body().equals("@");
            if (everyArgument && builder.onlyQuoteOpened() && closesWord(text, from)) {
                // "$@" by itself is one word per argument, as in bash.
                builder.reset();
                from++;
            }
            List<String> items;
            if (builder.quoted()) {
                items = List.of(whole(text, reference, variables, lastStatus, substituter, input, positionals));
            } else if (everyArgument) {
                items = positionals.words();
                for (int i = 0; i < items.size(); i++) {
                    Expander.checked(items.get(i), elevated && positionals.untrusted().get(i));
                }
            } else if (reference.kind() == Expander.Kind.SUBSTITUTION || isValue(reference)) {
                items = checked(isValue(reference) ? inputItems : substituter.run(reference.body()).items(), elevated);
            } else if (reference.kind() == Expander.Kind.VARIABLE) {
                Expander.Part value = Expander.variable(reference.body(), variables);
                items = checked(pieces(value.text()), !value.trusted());
            } else if (reference.kind() == Expander.Kind.POSITIONAL) {
                Expander.Part value = Expander.positional(reference.body(), positionals, false);
                items = checked(pieces(value.text()), elevated && !value.trusted());
            } else {
                items = pieces(whole(text, reference, variables, lastStatus, substituter, input, positionals));
            }
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    builder.finish();
                }
                builder.value(items.get(i));
                length += items.get(i).length();
            }
            Expander.checkLength(length);
        }
        builder.written(text, from, text.length(), k -> Quotes.opensQuote(text, k));
        builder.finish();
        return counted(words);
    }

    /** What one reference expands to anywhere else: a single text, checked as a whole. */
    private static String whole(String text, Expander.Reference reference, Variables variables, int lastStatus, Substituter substituter,
                                Expander.PipeInput input, Arguments positionals) throws ExpansionException {
        String written = text.substring(reference.start(), reference.end());
        // Without a placeholder the piped value would be appended.
        return Expander.expandParts(written, variables, lastStatus, chain -> substituter.run(chain).text(),
                Expander.placesInput(written) ? input : null, positionals).join(false);
    }

    private static List<String> checked(List<String> items, boolean untrusted) throws ExpansionException {
        for (String item : items) {
            Expander.checked(item, untrusted);
        }
        return items;
    }

    private static boolean isValue(Expander.Reference reference) {
        return reference.kind() == Expander.Kind.PLACEHOLDER && reference.body().equals("value");
    }

    /** The words a list gives: its items, but a single text's space-separated pieces. */
    static List<String> pieces(String text) {
        return text.isBlank() ? List.of() : List.of(text.strip().split("\\s+"));
    }

    private static boolean closesWord(String text, int i) {
        return i < text.length() && text.charAt(i) == '"' && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)));
    }

    /** The words, with every written, unquoted {@code {A..B}} as the numbers it stands for. */
    private static LoopWords counted(List<WordBuilder.Word> words) throws ExpansionException {
        LoopWords out = new LoopWords();
        for (WordBuilder.Word word : words) {
            Matcher range = RANGE.matcher(word.text());
            if (word.writtenEnds() && !word.hasQuote() && range.matches()) {
                long first = Long.parseLong(range.group(1));
                long last = Long.parseLong(range.group(2));
                out.add(word.text(), new Piece(out.size, null, first, first <= last ? 1 : -1), Math.abs(last - first) + 1);
            } else {
                out.add(word.text(), new Piece(out.size, word.text(), 0, 0), 1);
            }
        }
        return out;
    }
}
