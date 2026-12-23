package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.Quotes;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words a {@code for} runs through (spec D2 §4). What the author wrote splits at spaces outside quotes, as in
 * {@code [ … ]}; a value outside quotes gives a word per item (a list) or per space-separated piece (anything else);
 * {@code {A..B}} counts.
 */
final class LoopWords {
    static final int MAX_WORDS = 10_000;
    private static final Pattern RANGE = Pattern.compile("\\{([+-]?\\d{1,18})\\.\\.([+-]?\\d{1,18})}");

    private LoopWords() {}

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
    static List<String> of(String text, Variables variables, int lastStatus, Substituter substituter, Expander.PipeInput input,
                           List<String> inputItems, Arguments positionals) throws ExpansionException {
        List<Expander.Reference> references = Expander.scan(text, input != null, positionals != null);
        Expander.checkCount(references);
        List<WordBuilder.Word> words = new ArrayList<>();
        WordBuilder builder = new WordBuilder(words::add);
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
            if (builder.quoted() || !(everyArgument || reference.kind() == Expander.Kind.SUBSTITUTION || isValue(reference))) {
                String value = Expander.expandParts(text.substring(reference.start(), reference.end()), variables, lastStatus,
                        chain -> substituter.run(chain).text(), Expander.placesInput(text.substring(reference.start(), reference.end())) ? input : null,
                        positionals).join(false);
                items = builder.quoted() ? List.of(value) : pieces(value);
            } else if (everyArgument) {
                items = new ArrayList<>();
                for (int i = 0; i < positionals.words().size(); i++) {
                    items.add(Expander.checked(positionals.words().get(i), variables.elevated() && positionals.untrusted().get(i)));
                }
            } else {
                items = isValue(reference) ? inputItems : substituter.run(reference.body()).items();
                for (String item : items) {
                    Expander.checked(item, variables.elevated());
                }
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

    /** The words with every written, unquoted {@code {A..B}} counted out. */
    private static List<String> counted(List<WordBuilder.Word> words) throws ExpansionException {
        List<String> out = new ArrayList<>();
        for (WordBuilder.Word word : words) {
            Matcher range = RANGE.matcher(word.text());
            if (word.writtenEnds() && !word.hasQuote() && range.matches()) {
                long first = Long.parseLong(range.group(1));
                long last = Long.parseLong(range.group(2));
                checkWords(out.size() + Math.abs(last - first) + 1);
                for (long i = first; ; i += first <= last ? 1 : -1) {
                    out.add(Long.toString(i));
                    if (i == last) {
                        break;
                    }
                }
            } else {
                checkWords(out.size() + 1);
                out.add(word.text());
            }
        }
        return out;
    }

    private static void checkWords(long count) throws ExpansionException {
        if (count > MAX_WORDS) {
            throw new ExpansionException("for: more than " + MAX_WORDS + " words");
        }
    }
}
