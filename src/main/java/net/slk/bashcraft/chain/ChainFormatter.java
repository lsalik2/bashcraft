package net.slk.bashcraft.chain;

/** Writes a chain back as {@code /sh} syntax: {@code NodeParser.parse(toSh(n), SH)} equals {@code n}. */
public final class ChainFormatter {
    private ChainFormatter() {}

    public static String toSh(Node node) {
        return switch (node) {
            case Node.Command command -> command(command.text());
            case Node.Pipeline pipeline -> String.join(" | ", pipeline.stages().stream().map(ChainFormatter::toSh).toList());
            case Node.Sequence sequence -> {
                StringBuilder out = new StringBuilder(toSh(sequence.items().getFirst()));
                for (int i = 1; i < sequence.items().size(); i++) {
                    boolean afterBackground = sequence.items().get(i - 1) instanceof Node.Background;
                    out.append(switch (sequence.joins().get(i - 1)) {
                        case AND -> " && ";
                        case OR -> " || ";
                        case SEQ -> afterBackground ? " " : " ; ";
                    }).append(toSh(sequence.items().get(i)));
                }
                yield out.toString();
            }
            case Node.Group group -> "(" + toSh(group.body()) + ")";
            case Node.Background background -> toSh(background.body()) + " &";
            case Node.If branches -> {
                StringBuilder out = new StringBuilder();
                for (Node.Branch branch : branches.branches()) {
                    out.append(out.isEmpty() ? "if " : "elif ").append(list(branch.test())).append("then ").append(list(branch.body()));
                }
                if (branches.otherwise() != null) {
                    out.append("else ").append(list(branches.otherwise()));
                }
                yield out.append("fi").toString();
            }
            case Node.For loop -> "for " + loop.name() + " in " + escape(loop.words().text()) + " ; do " + list(loop.body()) + "done";
            case Node.While loop -> (loop.until() ? "until " : "while ") + list(loop.test()) + "do " + list(loop.body()) + "done";
        };
    }

    /** A list as it stands before a word like {@code then} or {@code done}: ended by its own {@code &}, or by {@code ;}. */
    private static String list(Node node) {
        Node last = node instanceof Node.Sequence sequence ? sequence.items().getLast() : node;
        return toSh(node) + (last instanceof Node.Background ? " " : " ; ");
    }

    /**
     * Escapes text; text that itself starts with '/' gets one more, since the parser strips one, and so does a command
     * named like a word such as {@code done}, which a slash keeps a command.
     */
    private static String command(String text) {
        String escaped = escape(text);
        return text.startsWith("/") || Tokenizer.keywordAt(text, 0) != null ? "/" + escaped : escaped;
    }

    /** Backslash-escapes {@code & | ; \ ( )} outside quoted spans, using the tokenizer's own quote rule. */
    private static String escape(String command) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < command.length()) {
            char c = command.charAt(i);
            if (c == '\\' && i + 1 < command.length() && command.charAt(i + 1) == '$') {
                out.append("\\$");
                i += 2;
                continue;
            }
            if (c == '$' && i + 1 < command.length() && command.charAt(i + 1) == '(') {
                int close = Quotes.substitutionEnd(command, i);
                int end = close < 0 ? command.length() : close + 1;
                out.append(command, i, end);
                i = end;
                continue;
            }
            if ((c == '"' || c == '\'') && Quotes.opensQuote(command, i)) {
                int close = Quotes.closingQuote(command, i);
                int end = close < 0 ? command.length() : close + 1;
                out.append(command, i, end);
                i = end;
                continue;
            }
            if ("&|;\\()".indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
