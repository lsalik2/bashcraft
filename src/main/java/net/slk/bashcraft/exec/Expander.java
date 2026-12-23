package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.ChainLayout;
import net.slk.bashcraft.chain.NodeParser;
import net.slk.bashcraft.chain.Quotes;
import net.slk.bashcraft.pipe.PipeValue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands {@code $} references in one command's text (spec C1 §3): {@code $NAME}, {@code ${NAME}}, scopes,
 * {@code $?}, {@code $(…)}, {@code $((…))} (spec D1 §3) and {@code \$}. Double-quoted text expands; single-quoted text
 * doesn't.
 */
public final class Expander {
    public enum Kind { VARIABLE, STATUS, SUBSTITUTION, ARITHMETIC, ESCAPED_DOLLAR, PLACEHOLDER, ESCAPED_PLACEHOLDER, POSITIONAL, BAD }

    /** {@code [start, end)} of one reference; body is the qualified name, the inner chain, or an error message. */
    public record Reference(int start, int end, Kind kind, String body) {}

    /** A value piped into the command, for {@code {x} {y} {z} {value} {result}}. */
    public record PipeInput(PipeValue value, int result) {}

    /** Runs the chain inside {@code $( … )} and returns the value it produced. */
    @FunctionalInterface
    public interface Substituter {
        String run(String chain) throws ExpansionException;
    }

    public static final int MAX_REFERENCES = 256;
    public static final int MAX_LENGTH = 32767;

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(x|y|z|value|result)}");
    private static final Pattern NESTED_SH = Pattern.compile("(?<!\\S)sh\\s+");
    private static final String ESCAPED_IN_NESTED = "\\&|;()$";
    /**
     * What player-controlled text may look like in an elevated chain: one word with no quotes, brackets, braces,
     * operators, @ or \\ (so it fills exactly one argument and can't add keywords like store/if/as), or only numbers and
     * relative coordinates separated by single spaces ({@code 312 ~ -1040}, {@code ^ ^1.5 ^}).
     */
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z0-9_.:~^+\\-]*|(?:[~^]?[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)?)(?: (?:[~^]?[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)?))+");
    static final String NOT_PLAIN = "a value from a player can only be one plain word or a list of numbers here";

    private static final Pattern NAME = Pattern.compile("(?:(?:my|global)\\.)?[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern POSITIONAL_BRACE = Pattern.compile("([1-9])(?::-(.*))?", Pattern.DOTALL);

    private Expander() {}

    public static List<Reference> scan(String text) {
        return scan(text, false);
    }

    /** With {@code placeholders}, pipe placeholders (and {@code \\{x}} escapes) are references too. */
    public static List<Reference> scan(String text, boolean placeholders) {
        return scan(text, placeholders, false);
    }

    /** With {@code positionals} (inside an alias body), {@code $1}…{@code $9}, {@code $@}, {@code $#}, {@code ${N:-d}} are references. */
    public static List<Reference> scan(String text, boolean placeholders, boolean positionals) {
        List<Reference> references = new ArrayList<>();
        boolean inDouble = false;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                if (text.charAt(i + 1) == '$') {
                    references.add(new Reference(i, i + 2, Kind.ESCAPED_DOLLAR, "$"));
                    i += 2;
                    continue;
                }
                Matcher escaped = PLACEHOLDER.matcher(text).region(i + 1, text.length());
                if (placeholders && escaped.lookingAt()) {
                    references.add(new Reference(i, escaped.end(), Kind.ESCAPED_PLACEHOLDER, escaped.group()));
                    i = escaped.end();
                    continue;
                }
                // Inside double quotes a backslash escapes the next character (as Quotes.closingQuote reads it); outside,
                // the tokenizer already resolved its escapes, and a quote after a backslash opens like any other.
                i += inDouble ? 2 : 1;
                continue;
            }
            if (placeholders && c == '{') {
                Matcher placeholder = PLACEHOLDER.matcher(text).region(i, text.length());
                if (placeholder.lookingAt()) {
                    references.add(new Reference(i, placeholder.end(), Kind.PLACEHOLDER, placeholder.group(1)));
                    i = placeholder.end();
                    continue;
                }
            }
            if (c == '"') {
                if (inDouble) {
                    inDouble = false;
                } else if (Quotes.opensQuote(text, i)) {
                    inDouble = true;
                }
                i++;
                continue;
            }
            if (c == '\'' && !inDouble && Quotes.opensQuote(text, i)) {
                int close = Quotes.closingQuote(text, i);
                i = close < 0 ? text.length() : close + 1;
                continue;
            }
            if (c == '$') {
                Reference reference = reference(text, i, positionals);
                if (reference != null) {
                    references.add(reference);
                    i = reference.end();
                    continue;
                }
            }
            i++;
        }
        return references;
    }

    /** Whether an alias body uses positional references (if not, call arguments are appended to it). */
    public static boolean hasPositionals(String text) {
        return hasPositionals(text, 0);
    }

    /** Looks at most {@link Arithmetic#MAX_NESTING} levels deep, so a huge nested line costs little and can't overflow. */
    private static boolean hasPositionals(String text, int depth) {
        for (Reference reference : scan(text, false, true)) {
            if (reference.kind() == Kind.POSITIONAL
                    || ((reference.kind() == Kind.SUBSTITUTION || reference.kind() == Kind.ARITHMETIC)
                    && depth < Arithmetic.MAX_NESTING && hasPositionals(reference.body(), depth + 1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a piped value would fill a placeholder in {@code text}, also inside {@code $(( … ))}; a {@code $( … )}
     * runs a chain of its own, so placeholders there don't count.
     */
    public static boolean placesInput(String text) {
        return placesInput(text, 0);
    }

    /** Deeper than {@code $(( … ))} may nest, expansion fails anyway, so it doesn't look (and can't overflow). */
    private static boolean placesInput(String text, int depth) {
        for (Reference reference : scan(text, true)) {
            if (reference.kind() == Kind.PLACEHOLDER || (reference.kind() == Kind.ARITHMETIC
                    && depth < Arithmetic.MAX_NESTING && placesInput(reference.body(), depth + 1))) {
                return true;
            }
        }
        return false;
    }

    private static Reference reference(String text, int i, boolean positionals) {
        if (i + 1 >= text.length()) {
            return null;
        }
        char next = text.charAt(i + 1);
        if (next == '?') {
            return new Reference(i, i + 2, Kind.STATUS, "?");
        }
        if (positionals && (next == '@' || next == '#' || (next >= '1' && next <= '9'))) {
            return new Reference(i, i + 2, Kind.POSITIONAL, String.valueOf(next));
        }
        if (next == '(') {
            int close = Quotes.substitutionEnd(text, i);
            if (close < 0) {
                return new Reference(i, text.length(), Kind.BAD, "unclosed $(");
            }
            // $(( … )) when the second ( closes just before the last ): so $((a) ; b) stays a substitution with a group.
            if (text.charAt(i + 2) == '(' && Quotes.substitutionEnd(text, i + 1) == close - 1) {
                return new Reference(i, close + 1, Kind.ARITHMETIC, text.substring(i + 3, close - 1));
            }
            return new Reference(i, close + 1, Kind.SUBSTITUTION, text.substring(i + 2, close));
        }
        if (next == '{') {
            int close = text.indexOf('}', i + 2);
            if (close >= 0 && NAME.matcher(text.substring(i + 2, close)).matches()) {
                return new Reference(i, close + 1, Kind.VARIABLE, text.substring(i + 2, close));
            }
            if (positionals && close >= 0 && POSITIONAL_BRACE.matcher(text.substring(i + 2, close)).matches()) {
                return new Reference(i, close + 1, Kind.POSITIONAL, text.substring(i + 2, close));
            }
            return new Reference(i, close < 0 ? text.length() : close + 1, Kind.BAD, "bad ${…}");
        }
        Matcher m = NAME.matcher(text).region(i + 1, text.length());
        return m.lookingAt() ? new Reference(i, m.end(), Kind.VARIABLE, m.group()) : null;
    }

    /** A variable's value and whether it is trusted; the caller checks one that isn't. */
    static Part variable(String name, Variables variables) throws ExpansionException {
        Variables.Ref ref = Variables.ref(name, Variables.Scope.ANY);
        String value = variables.get(ref.scope(), ref.name()).orElseThrow(() -> new ExpansionException("$" + name + " is not set"));
        return new Part(value, true, variables.trusted(ref.scope(), ref.name()));
    }

    /** A word keeps the trust it had in the call; a default is the alias body's own text. */
    static Part positional(String body, Arguments arguments, boolean elevated) throws ExpansionException {
        List<String> words = arguments.words();
        if (body.equals("@")) {
            boolean untrusted = arguments.anyUntrusted();
            return new Part(checked(String.join(" ", words), elevated && untrusted), true, !untrusted);
        }
        if (body.equals("#")) {
            return new Part(Integer.toString(words.size()), true, true);
        }
        Matcher m = POSITIONAL_BRACE.matcher(body);
        m.matches();
        int index = m.group(1).charAt(0) - '1';
        if (index < words.size()) {
            boolean untrusted = arguments.untrusted().get(index);
            return new Part(checked(words.get(index), elevated && untrusted), true, !untrusted);
        }
        if (m.group(2) != null) {
            return new Part(m.group(2), true, true);
        }
        throw new ExpansionException("$" + m.group(1) + " is not set");
    }

    public static String expand(String text, Variables variables, int lastStatus, Substituter substituter) throws ExpansionException {
        return expand(text, variables, lastStatus, substituter, null, false);
    }

    /**
     * One pass over the command's own text, so nothing inserted is ever read again. With {@code input}, pipe
     * placeholders are filled in, or the value is appended when there are none. With {@code escapeValues}, inserted
     * values are escaped for a nested chain (see {@link Expansion#join}).
     */
    public static String expand(String text, Variables variables, int lastStatus, Substituter substituter, PipeInput input,
                                boolean escapeValues) throws ExpansionException {
        return expandParts(text, variables, lastStatus, substituter, input).join(escapeValues);
    }

    /** One piece of an expanded command: the author's own text, or a value inserted by expansion or a pipe. */
    /**
     * @param inserted a value put into the text (escaped where the command can run commands)
     * @param trusted  not player-controlled in an elevated chain (so alias words made from it need not be plain)
     * @param glued    an inserted value whose reference ends in a letter or digit as written ({@code $name}, {@code $1}),
     *                 so a quote written right after it doesn't open ({@link Quotes#opensQuote} on the source text)
     */
    public record Part(String text, boolean inserted, boolean trusted, boolean glued) {
        public Part(String text, boolean inserted, boolean trusted) {
            this(text, inserted, trusted, false);
        }

        public Part(String text, boolean inserted) {
            this(text, inserted, !inserted);
        }

        Part withText(String other) {
            return new Part(other, inserted, trusted, glued);
        }
    }

    /** An expanded command that remembers which parts were inserted, so callers can decide how to treat them. */
    public static final class Expansion {
        private final List<Part> parts;
        /** Whether a piped value went in through a placeholder (so it isn't appended). */
        private final boolean placed;

        private Expansion(List<Part> parts, boolean placed) {
            this.parts = List.copyOf(parts);
            this.placed = placed;
        }

        /** The pieces in order: written text and inserted values (for $(( … )) operands and [ ] words). */
        List<Part> parts() {
            return parts;
        }

        /**
         * The command text. With {@code escapeValues} (the command can run other commands), inserted values get
         * {@code \\ & | ; ( ) $} backslash-escaped so an inner chain reads them as text, and a value with a quote is
         * refused, since a quote can't be escaped for the inner parser.
         */
        public String join(boolean escapeValues) throws ExpansionException {
            StringBuilder out = new StringBuilder();
            for (Part part : parts) {
                out.append(escapeValues && part.inserted() ? escape(part.text()) : part.text());
                checkLength(out.length());
            }
            return out.toString();
        }

        /**
         * {@link #join} escaped, for a command that runs others. Where a value makes a word like {@code done} at the
         * start of a command in a nested {@code sh}, that word gets a slash, which keeps it a command: only the author
         * writes an inner chain's words (spec D2 §4).
         */
        public String joinNested() throws ExpansionException {
            String text = join(true);
            Matcher sh = NESTED_SH.matcher(text);
            if (!sh.find()) {
                return text;
            }
            List<int[]> values = new ArrayList<>();
            int position = 0;
            for (Part part : parts) {
                int length = part.inserted() ? escape(part.text()).length() : part.text().length();
                if (part.inserted()) {
                    values.add(new int[] {position, position + length});
                }
                position += length;
            }
            StringBuilder out = new StringBuilder(text);
            int added = 0;
            boolean plainCommand = false;
            for (ChainLayout.Span span : ChainLayout.of(text, sh.end(), NodeParser.Mode.SH).spans()) {
                if (span.kind() == ChainLayout.Kind.OPERATOR) {
                    plainCommand = false;
                } else if (!plainCommand && (span.kind() == ChainLayout.Kind.KEYWORD || span.kind() == ChainLayout.Kind.KEYWORD_END)
                        && values.stream().anyMatch(value -> value[0] < span.end() && span.start() < value[1])) {
                    out.insert(span.start() + added++, '/');
                    // What follows is this command's own text now.
                    plainCommand = true;
                }
            }
            return out.toString();
        }

        /** Whether {@code [start, end)} of the unescaped text overlaps an inserted value. */
        public boolean insertedOverlaps(int start, int end) {
            return overlaps(start, end, false);
        }

        /** Whether {@code [start, end)} of the unescaped text overlaps an inserted value that isn't trusted. */
        public boolean untrustedOverlaps(int start, int end) {
            return overlaps(start, end, true);
        }

        private boolean overlaps(int start, int end, boolean untrustedOnly) {
            int position = 0;
            for (Part part : parts) {
                int partEnd = position + part.text().length();
                if (part.inserted() && !(untrustedOnly && part.trusted()) && position < end && start < partEnd) {
                    return true;
                }
                position = partEnd;
            }
            return false;
        }
    }

    public static Expansion expandParts(String text, Variables variables, int lastStatus, Substituter substituter,
                                        PipeInput input) throws ExpansionException {
        return expandParts(text, variables, lastStatus, substituter, input, null);
    }

    /** @param positionals the alias call's words while an alias body runs, else null */
    public static Expansion expandParts(String text, Variables variables, int lastStatus, Substituter substituter,
                                        PipeInput input, Arguments positionals) throws ExpansionException {
        return expandParts(text, variables, lastStatus, substituter, input, positionals, 0, true);
    }

    /**
     * @param depth  how many {@code $(( … ))} this text sits inside (they count toward {@link Arithmetic#MAX_NESTING})
     * @param append whether a piped value no placeholder took is appended (never inside {@code $(( … ))})
     */
    private static Expansion expandParts(String text, Variables variables, int lastStatus, Substituter substituter,
                                         PipeInput input, Arguments positionals, int depth, boolean append) throws ExpansionException {
        List<Reference> references = scan(text, input != null, positionals != null);
        checkCount(references);
        List<Part> parts = new ArrayList<>();
        int length = 0;
        boolean placed = false;
        int last = 0;
        for (Reference reference : references) {
            parts.add(new Part(text.substring(last, reference.start()), false));
            Part part = switch (reference.kind()) {
                case ESCAPED_DOLLAR -> new Part("$", false);
                case ESCAPED_PLACEHOLDER -> new Part(reference.body(), false);
                case STATUS -> new Part(Integer.toString(lastStatus), true, true);
                case VARIABLE -> {
                    Part value = variable(reference.body(), variables);
                    checked(value.text(), !value.trusted());
                    yield value;
                }
                case SUBSTITUTION -> new Part(checked(substituter.run(reference.body()), variables.elevated()), true, !variables.elevated());
                case PLACEHOLDER -> {
                    placed = true;
                    yield new Part(checked(placeholder(reference.body(), input), variables.elevated()), true, !variables.elevated());
                }
                case POSITIONAL -> positional(reference.body(), positionals, variables.elevated());
                case ARITHMETIC -> {
                    if (depth + 1 > Arithmetic.MAX_NESTING) {
                        throw Arithmetic.tooDeep();
                    }
                    // The piped value goes in only through placeholders here: it is never appended to the sum.
                    Expansion body = expandParts(reference.body(), variables, lastStatus, substituter, input, positionals, depth + 1, false);
                    placed |= body.placed;
                    long value = Arithmetic.evaluate(body.parts(), variables, depth + 1);
                    yield new Part(Long.toString(value), true, !variables.elevated());
                }
                default -> throw new ExpansionException(reference.body());
            };
            if (part.inserted() && Character.isLetterOrDigit(text.charAt(reference.end() - 1))) {
                part = new Part(part.text(), true, part.trusted(), true);
            }
            parts.add(part);
            length += reference.start() - last + part.text().length();
            checkLength(length);
            last = reference.end();
        }
        parts.add(new Part(text.substring(last), false));
        if (input != null && !placed && append) {
            stripTrailing(parts);
            parts.add(new Part(" ", false));
            parts.add(new Part(checked(input.value().asArgument(), variables.elevated()), true, !variables.elevated()));
        }
        Expansion expansion = new Expansion(parts, placed);
        expansion.join(false);
        return expansion;
    }

    /** Removes trailing whitespace across the last parts (the appended pipe value follows a single space). */
    private static void stripTrailing(List<Part> parts) {
        while (!parts.isEmpty()) {
            Part last = parts.removeLast();
            String stripped = last.text().stripTrailing();
            if (!stripped.isEmpty()) {
                parts.add(last.withText(stripped));
                return;
            }
        }
    }

    /** Player-controlled text in an elevated chain must be plain, so no parser after us can read it as syntax. */
    static String checked(String value, boolean untrusted) throws ExpansionException {
        if (untrusted && !PLAIN.matcher(value).matches()) {
            throw new ExpansionException(NOT_PLAIN);
        }
        return value;
    }

    private static String placeholder(String name, PipeInput input) throws ExpansionException {
        if (name.equals("result")) {
            return Integer.toString(input.result());
        }
        return input.value().placeholder(name)
                .orElseThrow(() -> new ExpansionException("{" + name + "} is not available from " + input.value().describe()));
    }

    private static String escape(String value) throws ExpansionException {
        if (value.indexOf('"') >= 0 || value.indexOf('\'') >= 0) {
            // A quote can't be escaped for the inner parser: it would decide what the inner chain splits on.
            throw new ExpansionException("a value with quotes can't go into a command that runs other commands");
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (ESCAPED_IN_NESTED.indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    static void checkCount(List<Reference> references) throws ExpansionException {
        if (references.size() > MAX_REFERENCES) {
            throw new ExpansionException("too many $ references (max " + MAX_REFERENCES + ")");
        }
    }

    static void checkLength(long length) throws ExpansionException {
        if (length > MAX_LENGTH) {
            throw new ExpansionException("expansion longer than " + MAX_LENGTH + " characters");
        }
    }

    /** Same-length text with every reference except {@code \$} replaced by zeros, for client-side parsing. */
    public static String mask(String text) {
        StringBuilder out = new StringBuilder(text);
        for (Reference reference : scan(text)) {
            if (reference.kind() != Kind.ESCAPED_DOLLAR && reference.kind() != Kind.BAD) {
                for (int i = reference.start(); i < reference.end(); i++) {
                    out.setCharAt(i, '0');
                }
            }
        }
        return out.toString();
    }
}
