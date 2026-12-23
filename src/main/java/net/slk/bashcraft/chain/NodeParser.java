package net.slk.bashcraft.chain;

import net.slk.bashcraft.chain.Tokenizer.Kind;
import net.slk.bashcraft.chain.Tokenizer.Token;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recursive-descent parser for chains (spec §2). {@code &&}, {@code ||} and {@code ;} are kept in one left-to-right
 * {@link Node.Sequence}; {@code &} wraps the {@code &&}/{@code ||} list before it in a {@link Node.Background}.
 * Evaluating them in order with bash's status rules gives the same result as nesting {@code &&}/{@code ||} inside
 * {@code ;}. {@code if}, {@code for}, {@code while} and {@code until} are units, like a group (spec D2 §3).
 */
public final class NodeParser {
    public enum Mode {
        /** {@code /sh}: every unquoted operator counts. */
        SH,
        /** Typed directly: an operator only counts when the next non-space character is {@code /} or {@code (}. */
        TRANSPARENT
    }

    static final int MAX_GROUP_DEPTH = 16;

    /** Words that end the list before them. */
    private static final Set<Kind> CLOSERS = EnumSet.of(Kind.THEN, Kind.ELIF, Kind.ELSE, Kind.FI, Kind.DO, Kind.DONE);
    private static final Pattern FOR_HEADER = Pattern.compile("((?:(?:my|global)\\.)?[A-Za-z_][A-Za-z0-9_]*)\\s+in\\s+(\\S.*)", Pattern.DOTALL);

    private final List<Token> tokens;
    private final List<Integer> commandColumns = new ArrayList<>();
    private int pos;
    private int depth;
    private Token lastOperator;

    private NodeParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static Node parse(String input, Mode mode, int maxSegments) throws ChainSyntaxException {
        NodeParser parser = new NodeParser(Tokenizer.tokenize(input, mode));
        Node node = parser.sequence();
        Token end = parser.peek();
        if (end.kind() != Kind.END) {
            throw new ChainSyntaxException("unexpected '" + end.text() + "'", end.column());
        }
        if (node.commandCount() > maxSegments) {
            throw new ChainSyntaxException("too many commands (max " + maxSegments + ")", parser.commandColumns.get(maxSegments));
        }
        return node;
    }

    /** Words like {@code if} and {@code done} that {@code /sh} reads as syntax where a command could start. */
    public static Set<String> keywords() {
        return Tokenizer.keywords();
    }

    private Node sequence() throws ChainSyntaxException {
        List<Node> items = new ArrayList<>(List.of(pipeline()));
        List<Operator> joins = new ArrayList<>();
        // The first item of the current &&/|| list: an '&' backgrounds the items from here on (bash's precedence).
        int listStart = 0;
        while (true) {
            Kind kind = peek().kind();
            if (kind == Kind.BACKGROUND) {
                lastOperator = next();
                background(items, joins, listStart);
                if (peek().kind() == Kind.END || peek().kind() == Kind.CLOSE || CLOSERS.contains(peek().kind())) {
                    break;
                }
                joins.add(Operator.SEQ);
                items.add(pipeline());
                listStart = items.size() - 1;
                continue;
            }
            Operator op = switch (kind) {
                case AND -> Operator.AND;
                case OR -> Operator.OR;
                case SEQ -> Operator.SEQ;
                default -> null;
            };
            if (op == null) {
                break;
            }
            lastOperator = next();
            if (op == Operator.SEQ && CLOSERS.contains(peek().kind())) {
                // The ; before then, do, fi and so on ends the list rather than joining it to something.
                break;
            }
            items.add(pipeline());
            joins.add(op);
            if (op == Operator.SEQ) {
                listStart = items.size() - 1;
            }
        }
        return items.size() == 1 ? items.getFirst() : new Node.Sequence(items, joins);
    }

    /** Replaces items[from…] (one &&/|| list) and the joins between them with one Background item. */
    private static void background(List<Node> items, List<Operator> joins, int from) {
        List<Node> list = new ArrayList<>(items.subList(from, items.size()));
        List<Operator> listJoins = new ArrayList<>(joins.subList(from, joins.size()));
        items.subList(from, items.size()).clear();
        joins.subList(from, joins.size()).clear();
        items.add(new Node.Background(list.size() == 1 ? list.getFirst() : new Node.Sequence(list, listJoins)));
    }

    private Node pipeline() throws ChainSyntaxException {
        List<Node> stages = new ArrayList<>(List.of(unit()));
        while (peek().kind() == Kind.PIPE) {
            lastOperator = next();
            stages.add(unit());
        }
        return stages.size() == 1 ? stages.getFirst() : new Node.Pipeline(stages);
    }

    private Node unit() throws ChainSyntaxException {
        Token token = peek();
        switch (token.kind()) {
            case TEXT -> {
                next();
                String command = clean(token.text());
                if (command.isEmpty()) {
                    throw new ChainSyntaxException("missing command", token.column());
                }
                commandColumns.add(token.column());
                return new Node.Command(command);
            }
            case OPEN -> {
                next();
                if (++depth > MAX_GROUP_DEPTH) {
                    throw new ChainSyntaxException("groups nested deeper than " + MAX_GROUP_DEPTH, token.column());
                }
                if (peek().kind() == Kind.CLOSE) {
                    throw new ChainSyntaxException("empty group", token.column());
                }
                Node body = sequence();
                if (peek().kind() != Kind.CLOSE) {
                    throw new ChainSyntaxException("unclosed '('", token.column());
                }
                next();
                depth--;
                if (peek().kind() == Kind.TEXT) {
                    throw new ChainSyntaxException("unexpected text after ')'", peek().column());
                }
                return new Node.Group(body);
            }
            case IF, FOR, WHILE, UNTIL -> {
                next();
                if (++depth > MAX_GROUP_DEPTH) {
                    throw new ChainSyntaxException("'" + token.text() + "' nested deeper than " + MAX_GROUP_DEPTH, token.column());
                }
                Node node = switch (token.kind()) {
                    case IF -> branches(token);
                    case FOR -> forLoop(token);
                    default -> {
                        Node test = list(token);
                        expect(Kind.DO, token);
                        Node body = sequence();
                        expect(Kind.DONE, token);
                        yield new Node.While(test, body, token.kind() == Kind.UNTIL);
                    }
                };
                depth--;
                if (peek().kind() == Kind.TEXT) {
                    throw new ChainSyntaxException("unexpected text after '" + lastOperator.text() + "'", peek().column());
                }
                return node;
            }
            case END -> throw lastOperator == null
                    ? new ChainSyntaxException("empty command", 1)
                    : new ChainSyntaxException("missing command after '" + lastOperator.text() + "'", token.column());
            default -> throw new ChainSyntaxException("unexpected '" + token.text() + "'", token.column());
        }
    }

    /** From after {@code if} to {@code fi}. */
    private Node branches(Token opener) throws ChainSyntaxException {
        List<Node.Branch> branches = new ArrayList<>();
        Token word = opener;
        while (true) {
            Node test = list(word);
            expect(Kind.THEN, word);
            branches.add(new Node.Branch(test, sequence()));
            if (peek().kind() != Kind.ELIF) {
                break;
            }
            word = next();
        }
        Node otherwise = peek().kind() == Kind.ELSE ? list(next()) : null;
        expect(Kind.FI, opener);
        return new Node.If(branches, otherwise);
    }

    /** From after {@code for} to {@code done}. */
    private Node forLoop(Token opener) throws ChainSyntaxException {
        Token header = peek();
        Matcher m = FOR_HEADER.matcher(header.kind() == Kind.TEXT ? header.text().strip() : "");
        if (!m.matches()) {
            throw new ChainSyntaxException("'for' needs NAME in WORDS", header.column());
        }
        next();
        commandColumns.add(header.column());
        if (peek().kind() == Kind.SEQ) {
            next();
        }
        expect(Kind.DO, opener);
        Node body = sequence();
        expect(Kind.DONE, opener);
        return new Node.For(m.group(1), new Node.Command(m.group(2)), body);
    }

    /** The commands after {@code word}, which was just read. */
    private Node list(Token word) throws ChainSyntaxException {
        lastOperator = word;
        return sequence();
    }

    /** Reads the word that must come next in the {@code if}, {@code for}, … that {@code opener} began. */
    private void expect(Kind kind, Token opener) throws ChainSyntaxException {
        Token token = peek();
        String word = kind.name().toLowerCase(Locale.ROOT);
        if (token.kind() == Kind.END) {
            throw new ChainSyntaxException("'" + opener.text() + "' needs '; " + word + "'", opener.column());
        }
        if (token.kind() != kind) {
            throw new ChainSyntaxException("expected '" + word + "' before '" + token.text() + "'", token.column());
        }
        lastOperator = next();
    }

    /** Trimmed, with one leading slash removed. */
    private static String clean(String text) {
        String stripped = text.strip();
        return stripped.startsWith("/") ? stripped.substring(1).strip() : stripped;
    }

    private Token peek() {
        return tokens.get(pos);
    }

    private Token next() {
        return tokens.get(pos++);
    }
}
