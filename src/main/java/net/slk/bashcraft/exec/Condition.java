package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.Quotes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code [ … ]} test (spec D1 §4): POSIX's rules by word count, on words split only where the author wrote spaces,
 * so a value is always one word and never an operator.
 */
public final class Condition {
    private static final List<String> BINARY = List.of("=", "==", "!=", "-eq", "-ne", "-lt", "-le", "-gt", "-ge");
    private static final Pattern NUMBER = Pattern.compile("\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*");
    private static final Pattern NAME = Pattern.compile("(?:(?:my|global)\\.)?[A-Za-z_][A-Za-z0-9_]*");
    private static final String TOO_MANY = "too many words; join tests with && or ||";

    private Condition() {}

    /** One word of a test; {@code operator} when the author wrote it as-is (no value in it, no quotes). */
    record Word(String text, boolean operator) {}

    /**
     * Splits at whitespace the author wrote outside quotes they wrote. A value never splits and never opens or closes a
     * quote, and always makes a word (even when empty). A word wrapped in one pair of written quotes loses the pair.
     */
    static List<Word> words(Expander.Expansion expansion) {
        List<Expander.Part> parts = expansion.parts();
        WordBuilder builder = new WordBuilder();
        for (int p = 0; p < parts.size(); p++) {
            Expander.Part part = parts.get(p);
            String text = part.text();
            if (part.inserted()) {
                builder.value(text);
            } else {
                for (int k = 0; k < text.length(); k++) {
                    char c = text.charAt(k);
                    if (builder.quote != 0) {
                        builder.append(c);
                        if (c == '\\' && k + 1 < text.length()) {
                            builder.append(text.charAt(++k));
                        } else if (c == builder.quote) {
                            builder.closeQuote();
                        }
                    } else if (Character.isWhitespace(c)) {
                        builder.finish();
                    } else if ((c == '"' || c == '\'') && opensQuote(parts, p, k)) {
                        builder.openQuote(c);
                    } else {
                        builder.append(c);
                    }
                }
            }
        }
        builder.finish();
        return builder.words;
    }

    /**
     * Whether the written quote at {@code k} in part {@code p} opens, judged as the tokenizer judges the source: by the
     * written character before it, or, right after a value, by how that value's reference ends ({@code $name} glues,
     * {@code ${name}} doesn't). So a value can never decide whether a quote opens.
     */
    private static boolean opensQuote(List<Expander.Part> parts, int p, int k) {
        if (k > 0) {
            return Quotes.opensQuote(parts.get(p).text(), k);
        }
        for (int q = p - 1; q >= 0; q--) {
            Expander.Part before = parts.get(q);
            if (before.inserted()) {
                return !before.glued();
            }
            if (!before.text().isEmpty()) {
                return !Character.isLetterOrDigit(before.text().charAt(before.text().length() - 1));
            }
        }
        return true;
    }

    private static final class WordBuilder {
        final List<Word> words = new ArrayList<>();
        private final StringBuilder word = new StringBuilder();
        private boolean started;
        private boolean hasValue;
        private boolean hasQuote;
        private boolean quoteAtStart;
        private int firstClose = -1;
        char quote;

        void value(String text) {
            word.append(text);
            started = true;
            hasValue = true;
        }

        void append(char c) {
            word.append(c);
            started = true;
        }

        void openQuote(char c) {
            if (!hasQuote && word.isEmpty()) {
                quoteAtStart = true;
            }
            hasQuote = true;
            quote = c;
            append(c);
        }

        void closeQuote() {
            quote = 0;
            if (quoteAtStart && firstClose < 0) {
                firstClose = word.length() - 1;
            }
        }

        void finish() {
            if (started) {
                String text = word.toString();
                if (quoteAtStart && firstClose == text.length() - 1) {
                    text = text.substring(1, text.length() - 1);
                }
                words.add(new Word(text, !hasValue && !hasQuote));
            }
            word.setLength(0);
            started = hasValue = hasQuote = quoteAtStart = false;
            firstClose = -1;
        }
    }

    /** Evaluates a {@code [ … ]} command: the expanded text after {@code [}, closing {@code ]} included. */
    public static boolean test(Expander.Expansion expansion, Variables variables) throws ExpansionException {
        List<Word> words = new ArrayList<>(words(expansion));
        if (words.isEmpty() || !is(words.getLast(), "]")) {
            throw error("needs a closing ]");
        }
        words.removeLast();
        return switch (words.size()) {
            case 0 -> false;
            case 1 -> !words.getFirst().text().isEmpty();
            case 2 -> two(words.get(0), words.get(1), variables);
            case 3 -> three(words.get(0), words.get(1), words.get(2), variables);
            case 4 -> {
                if (!is(words.getFirst(), "!")) {
                    throw error(TOO_MANY);
                }
                yield !three(words.get(1), words.get(2), words.get(3), variables);
            }
            default -> throw error(TOO_MANY);
        };
    }

    private static boolean two(Word first, Word second, Variables variables) throws ExpansionException {
        if (is(first, "!")) {
            return second.text().isEmpty();
        }
        if (first.operator()) {
            switch (first.text()) {
                case "-z" -> {
                    return second.text().isEmpty();
                }
                case "-n" -> {
                    return !second.text().isEmpty();
                }
                case "-v" -> {
                    return isSet(second.text(), variables);
                }
                default -> {
                }
            }
        }
        throw error("unknown test " + first.text());
    }

    private static boolean three(Word left, Word op, Word right, Variables variables) throws ExpansionException {
        if (op.operator() && BINARY.contains(op.text())) {
            String a = left.text();
            String b = right.text();
            return switch (op.text()) {
                case "=", "==" -> a.equals(b);
                case "!=" -> !a.equals(b);
                default -> {
                    int order = number(a).compareTo(number(b));
                    yield switch (op.text()) {
                        case "-eq" -> order == 0;
                        case "-ne" -> order != 0;
                        case "-lt" -> order < 0;
                        case "-le" -> order <= 0;
                        case "-gt" -> order > 0;
                        default -> order >= 0;
                    };
                }
            };
        }
        if (is(op, "<") || is(op, ">")) {
            throw error("use -lt or -gt to compare numbers");
        }
        if (is(left, "!")) {
            return !two(op, right, variables);
        }
        if (op.operator()) {
            throw error("unknown test " + op.text());
        }
        throw error("expected an operator, got \"" + op.text() + "\" (operators can't come from values or quotes)");
    }

    private static boolean is(Word word, String operator) {
        return word.operator() && word.text().equals(operator);
    }

    private static BigDecimal number(String text) throws ExpansionException {
        Matcher m = NUMBER.matcher(text);
        if (!m.matches()) {
            throw error("\"" + text + "\" is not a number");
        }
        return new BigDecimal(m.group(1));
    }

    private static boolean isSet(String name, Variables variables) throws ExpansionException {
        if (!NAME.matcher(name).matches()) {
            throw error("bad name " + name);
        }
        Variables.Ref ref = Variables.ref(name, Variables.Scope.ANY);
        return variables.get(ref.scope(), ref.name()).isPresent();
    }

    private static ExpansionException error(String message) {
        return new ExpansionException("[ ]: " + message);
    }
}
