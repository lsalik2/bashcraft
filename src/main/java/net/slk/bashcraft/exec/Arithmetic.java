package net.slk.bashcraft.exec;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whole-number arithmetic for {@code $(( … ))} (spec D1 §3), on a body the expander has already filled in. Values it
 * put in are single operands; written text is parsed with bash's precedence. Parsed first and evaluated after, so a
 * branch {@code &&}, {@code ||} or {@code ?:} skips never divides or looks a name up.
 */
public final class Arithmetic {
    /** Most levels of parentheses, prefix operators, {@code **}, {@code ?:} and nested {@code $(( ))}, together. */
    public static final int MAX_NESTING = 32;

    private static final Pattern VALUE = Pattern.compile("\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*");
    private static final Pattern NAME = Pattern.compile("(?:(?:my|global)\\.)?[A-Za-z_][A-Za-z0-9_]*");
    private static final List<String> TWO_CHAR = List.of("**", "<=", ">=", "==", "!=", "&&", "||", "++", "--");
    private static final String ONE_CHAR = "*/%+-<>!?:()";
    private static final String CHANGE = "can't change variables here; write x=$(( x + 1 ))";

    private Arithmetic() {}

    /**
     * @param parts the expanded body: written text, and values put in by expansion (each must be one number)
     * @param depth nesting levels already used (by the {@code $(( ))} this body sits in), 0 at the top
     */
    static long evaluate(List<Expander.Part> parts, Variables variables, int depth) throws ExpansionException {
        List<Token> tokens = lex(parts);
        if (tokens.isEmpty()) {
            throw error("nothing to compute");
        }
        Parser parser = new Parser(tokens);
        Node root = parser.ternary(depth);
        if (parser.position < tokens.size()) {
            throw error("unexpected " + tokens.get(parser.position).text());
        }
        return root.evaluate(variables);
    }

    /** One value as a whole number: an optional sign, digits and decimals, rounded down (the block it's in). */
    static long value(String text) throws ExpansionException {
        Matcher m = VALUE.matcher(text);
        if (!m.matches()) {
            throw error("\"" + text + "\" is not a number");
        }
        try {
            return new BigDecimal(m.group(1)).setScale(0, RoundingMode.FLOOR).longValueExact();
        } catch (ArithmeticException e) {
            throw error("number too big");
        }
    }

    static ExpansionException tooDeep() {
        return error("nested too deep (max " + MAX_NESTING + ")");
    }

    private static ExpansionException error(String message) {
        return new ExpansionException("$((…)): " + message);
    }

    private enum Type { NUMBER, NAME, OPERATOR }

    private record Token(Type type, String text, long number) {}

    private static List<Token> lex(List<Expander.Part> parts) throws ExpansionException {
        List<Token> tokens = new ArrayList<>();
        for (Expander.Part part : parts) {
            if (part.inserted()) {
                tokens.add(new Token(Type.NUMBER, part.text(), value(part.text())));
                continue;
            }
            String s = part.text();
            int i = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isWhitespace(c)) {
                    i++;
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    int end = i;
                    while (end < s.length() && s.charAt(end) >= '0' && s.charAt(end) <= '9') {
                        end++;
                    }
                    if (end < s.length() && s.charAt(end) == '.') {
                        throw error("write whole numbers (12, not 12.5)");
                    }
                    try {
                        tokens.add(new Token(Type.NUMBER, s.substring(i, end), Long.parseLong(s.substring(i, end))));
                    } catch (NumberFormatException e) {
                        throw error("number too big");
                    }
                    i = end;
                    continue;
                }
                Matcher name = NAME.matcher(s).region(i, s.length());
                if (name.lookingAt()) {
                    tokens.add(new Token(Type.NAME, name.group(), 0));
                    i = name.end();
                    continue;
                }
                String two = i + 1 < s.length() ? s.substring(i, i + 2) : "";
                if (TWO_CHAR.contains(two)) {
                    if (two.equals("++") || two.equals("--")) {
                        throw error(CHANGE);
                    }
                    tokens.add(new Token(Type.OPERATOR, two, 0));
                    i += 2;
                    continue;
                }
                if (c == '=') {
                    throw error(CHANGE);
                }
                if (ONE_CHAR.indexOf(c) < 0) {
                    throw error("unexpected " + c);
                }
                tokens.add(new Token(Type.OPERATOR, String.valueOf(c), 0));
                i++;
            }
        }
        return tokens;
    }

    private sealed interface Node permits Num, Name, Unary, Power, Chain, Ternary {
        long evaluate(Variables variables) throws ExpansionException;
    }

    private record Num(long value) implements Node {
        @Override
        public long evaluate(Variables variables) {
            return value;
        }
    }

    private record Name(String name) implements Node {
        @Override
        public long evaluate(Variables variables) throws ExpansionException {
            Variables.Ref ref = Variables.ref(name, Variables.Scope.ANY);
            String text = variables.get(ref.scope(), ref.name()).orElseThrow(() -> error(name + " is not set"));
            return value(text);
        }
    }

    private record Unary(String operator, Node operand) implements Node {
        @Override
        public long evaluate(Variables variables) throws ExpansionException {
            long value = operand.evaluate(variables);
            return switch (operator) {
                case "-" -> exact(() -> Math.negateExact(value));
                case "!" -> value == 0 ? 1 : 0;
                default -> value;
            };
        }
    }

    private record Power(Node base, Node exponent) implements Node {
        @Override
        public long evaluate(Variables variables) throws ExpansionException {
            long b = base.evaluate(variables);
            long e = exponent.evaluate(variables);
            if (e < 0) {
                throw error("negative exponent");
            }
            long result = 1;
            while (true) {
                if ((e & 1) == 1) {
                    long r = result;
                    long f = b;
                    result = exact(() -> Math.multiplyExact(r, f));
                }
                e >>= 1;
                if (e == 0) {
                    return result;
                }
                long f = b;
                b = exact(() -> Math.multiplyExact(f, f));
            }
        }
    }

    /** One precedence level's left-associative run, evaluated in a loop so a long sum can't overflow the stack. */
    private record Chain(Node first, List<String> operators, List<Node> operands) implements Node {
        @Override
        public long evaluate(Variables variables) throws ExpansionException {
            long acc = first.evaluate(variables);
            for (int i = 0; i < operators.size(); i++) {
                Node next = operands.get(i);
                acc = switch (operators.get(i)) {
                    case "&&" -> acc != 0 && next.evaluate(variables) != 0 ? 1 : 0;
                    case "||" -> acc != 0 || next.evaluate(variables) != 0 ? 1 : 0;
                    default -> apply(operators.get(i), acc, next.evaluate(variables));
                };
            }
            return acc;
        }

        private static long apply(String operator, long a, long b) throws ExpansionException {
            return switch (operator) {
                case "+" -> exact(() -> Math.addExact(a, b));
                case "-" -> exact(() -> Math.subtractExact(a, b));
                case "*" -> exact(() -> Math.multiplyExact(a, b));
                case "/" -> {
                    if (b == 0) {
                        throw error("division by zero");
                    }
                    yield exact(() -> Math.divideExact(a, b));
                }
                case "%" -> {
                    if (b == 0) {
                        throw error("division by zero");
                    }
                    yield a % b;
                }
                case "<" -> a < b ? 1 : 0;
                case "<=" -> a <= b ? 1 : 0;
                case ">" -> a > b ? 1 : 0;
                case ">=" -> a >= b ? 1 : 0;
                case "==" -> a == b ? 1 : 0;
                case "!=" -> a != b ? 1 : 0;
                default -> throw new IllegalStateException(operator);
            };
        }
    }

    private record Ternary(Node condition, Node then, Node otherwise) implements Node {
        @Override
        public long evaluate(Variables variables) throws ExpansionException {
            return condition.evaluate(variables) != 0 ? then.evaluate(variables) : otherwise.evaluate(variables);
        }
    }

    @FunctionalInterface
    private interface LongOp {
        long apply();
    }

    private static long exact(LongOp op) throws ExpansionException {
        try {
            return op.apply();
        } catch (ArithmeticException e) {
            throw error("number too big");
        }
    }

    /** Recursive descent, tightest last: ternary, ||, &&, equality, comparison, + -, * / %, **, prefix, primary. */
    private static final class Parser {
        private static final List<List<String>> LEVELS = List.of(
                List.of("||"), List.of("&&"), List.of("==", "!="), List.of("<", "<=", ">", ">="), List.of("+", "-"),
                List.of("*", "/", "%"));

        private final List<Token> tokens;
        private int position;

        Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        Node ternary(int depth) throws ExpansionException {
            Node condition = level(0, depth);
            if (!accept("?")) {
                return condition;
            }
            Node then = ternary(nested(depth));
            if (!accept(":")) {
                throw error("expected : after ?");
            }
            return new Ternary(condition, then, ternary(nested(depth)));
        }

        private Node level(int index, int depth) throws ExpansionException {
            if (index == LEVELS.size()) {
                return power(depth);
            }
            Node first = level(index + 1, depth);
            List<String> operators = new ArrayList<>();
            List<Node> operands = new ArrayList<>();
            while (position < tokens.size() && tokens.get(position).type() == Type.OPERATOR
                    && LEVELS.get(index).contains(tokens.get(position).text())) {
                operators.add(tokens.get(position++).text());
                operands.add(level(index + 1, depth));
            }
            return operators.isEmpty() ? first : new Chain(first, operators, operands);
        }

        private Node power(int depth) throws ExpansionException {
            Node base = unary(depth);
            return accept("**") ? new Power(base, power(nested(depth))) : base;
        }

        private Node unary(int depth) throws ExpansionException {
            for (String prefix : List.of("-", "+", "!")) {
                if (accept(prefix)) {
                    return new Unary(prefix, unary(nested(depth)));
                }
            }
            return primary(depth);
        }

        private Node primary(int depth) throws ExpansionException {
            if (position == tokens.size()) {
                throw error(position == 0 ? "nothing to compute" : "expected a number after " + tokens.get(position - 1).text());
            }
            Token token = tokens.get(position);
            if (token.type() == Type.NUMBER) {
                position++;
                return new Num(token.number());
            }
            if (token.type() == Type.NAME) {
                position++;
                return new Name(token.text());
            }
            if (accept("(")) {
                Node inside = ternary(nested(depth));
                if (!accept(")")) {
                    throw error(position == tokens.size() ? "unclosed (" : "unexpected " + tokens.get(position).text());
                }
                return inside;
            }
            throw error(position == 0 ? "unexpected " + token.text() : "expected a number after " + tokens.get(position - 1).text());
        }

        private boolean accept(String operator) {
            if (position < tokens.size() && tokens.get(position).type() == Type.OPERATOR && tokens.get(position).text().equals(operator)) {
                position++;
                return true;
            }
            return false;
        }

        private static int nested(int depth) throws ExpansionException {
            if (depth + 1 > MAX_NESTING) {
                throw tooDeep();
            }
            return depth + 1;
        }
    }
}
