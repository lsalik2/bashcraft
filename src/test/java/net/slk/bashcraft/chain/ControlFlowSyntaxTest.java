package net.slk.bashcraft.chain;

import net.slk.bashcraft.chain.ChainLayout.Kind;
import net.slk.bashcraft.chain.ChainLayout.Span;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** if, for, while and until as syntax (spec D2 §2–3): parsing, writing back, and the client's layout. */
class ControlFlowSyntaxTest {
    private static Node sh(String input) throws ChainSyntaxException {
        return NodeParser.parse(input, NodeParser.Mode.SH, 32);
    }

    private static Node.Command cmd(String text) {
        return new Node.Command(text);
    }

    private static Node seq(Node a, Node b) {
        return new Node.Sequence(List.of(a, b), List.of(Operator.SEQ));
    }

    private static String error(String input) {
        return assertThrows(ChainSyntaxException.class, () -> sh(input), input).getMessage();
    }

    @Test
    void ifWithElifAndElse() throws Exception {
        assertEquals(new Node.If(List.of(new Node.Branch(cmd("a"), cmd("b"))), null), sh("if a ; then b ; fi"));
        assertEquals(new Node.If(List.of(new Node.Branch(cmd("a"), seq(cmd("b"), cmd("c"))), new Node.Branch(cmd("d"), cmd("e"))), cmd("f")),
                sh("if a ; then b ; c ; elif d ; then e ; else f ; fi"));
    }

    @Test
    void forTakesANameAndWords() throws Exception {
        assertEquals(new Node.For("p", cmd("a $(b ; c) 'd ; e'"), cmd("echo $p")), sh("for p in a $(b ; c) 'd ; e' ; do echo $p ; done"));
        assertEquals("global.p", ((Node.For) sh("for global.p in a;do /b;done")).name());
    }

    @Test
    void whileAndUntil() throws Exception {
        assertEquals(new Node.While(cmd("a"), cmd("b"), false), sh("while a ; do b ; done"));
        assertEquals(new Node.While(seq(cmd("a"), cmd("[ $x = 1 ]")), cmd("b"), true), sh("until a ; [ $x = 1 ] ; do b ; done"));
    }

    @Test
    void theyAreUnitsLikeAGroup() throws Exception {
        Node loop = new Node.While(cmd("a"), cmd("b"), false);
        assertEquals(new Node.Pipeline(List.of(cmd("x"), loop, cmd("y"))), sh("x | while a ; do b ; done | y"));
        assertEquals(new Node.Sequence(List.of(loop, cmd("y")), List.of(Operator.AND)), sh("while a;do b;done&&y"));
        assertEquals(new Node.Background(loop), sh("while a ; do b ; done &"));
        assertEquals(new Node.Group(loop), sh("(while a ; do b ; done)"));
        assertEquals(new Node.If(List.of(new Node.Branch(new Node.Group(cmd("a")), loop)), null),
                sh("if (a) ; then while a ; do b ; done ; fi"));
        assertEquals(new Node.While(cmd("a"), new Node.Background(cmd("b")), false), sh("while a ; do b & done"));
    }

    @Test
    void theWordsCountOnlyWhereACommandStarts() throws Exception {
        assertEquals(cmd("echo if then done"), sh("echo if then done"));
        assertEquals(cmd("iffy"), sh("iffy"));
        assertEquals(cmd("done"), sh("/done"), "a slash makes it a command");
        assertEquals(cmd("done.x"), sh("done.x"));
        assertEquals(cmd("for"), NodeParser.parse("for", NodeParser.Mode.TRANSPARENT, 32), "not without /sh");
    }

    @Test
    void everyCommandAndAForsWordsCount() throws Exception {
        assertEquals(4, sh("for p in a b ; do if x ; then y ; else z ; fi ; done").commandCount());
        String tooMany = assertThrows(ChainSyntaxException.class,
                () -> NodeParser.parse("for p in a ; do b ; c ; done", NodeParser.Mode.SH, 2)).getMessage();
        assertEquals("too many commands (max 2) at col 21", tooMany);
    }

    @Test
    void errorsSayWhatIsMissing() {
        assertEquals("'if' needs '; then' at col 1", error("if a"));
        assertEquals("'if' needs '; then' at col 1", error("if a then b"));
        assertEquals("'if' needs '; fi' at col 1", error("if a ; then b"));
        assertEquals("'elif' needs '; then' at col 18", error("if a ; then b ;  elif c"));
        assertEquals("expected 'then' before 'fi' at col 8", error("if a ; fi"));
        assertEquals("'while' needs '; do' at col 3", error("  while a"));
        assertEquals("'for' needs '; done' at col 1", error("for p in a ; do b"));
        assertEquals("expected 'done' before ')' at col 17", error("(while a ; do b )"));
        assertEquals("unexpected 'done' at col 1", error("done"));
        assertEquals("unexpected 'done' at col 5", error("a ; done"));
        assertEquals("unexpected 'then' at col 6", error("a && then b"));
        assertEquals("unexpected 'fi' at col 13", error("if a ; then fi"));
        assertEquals("unexpected text after 'done' at col 23", error("while a ; do b ; done c"));
        assertEquals("missing command after 'do' at col 13", error("while a ; do"));
        assertEquals("missing command after 'if' at col 3", error("if"));
        assertEquals("missing command after ';' at col 4", error("a ;"), "a chain still can't end in ;");
        assertEquals("missing command after ';' at col 7", error("if a ;"));
    }

    @Test
    void forNeedsANameAndWords() {
        for (String bad : List.of("for", "for ; do a ; done", "for p ; do a ; done", "for p in ; do a ; done", "for 1p in a ; do a ; done",
                "for my.p.q in a ; do b ; done", "for p of a ; do b ; done")) {
            assertTrue(error(bad).startsWith("'for' needs NAME in WORDS at col "), bad + ": " + error(bad));
        }
    }

    @Test
    void nestingIsLimited() {
        String deep = "while a ; do ".repeat(17) + "b" + " ; done".repeat(17);
        assertEquals("'while' nested deeper than 16 at col 209", error(deep));
        assertTrue(error("(".repeat(17) + "a" + ")".repeat(17)).startsWith("groups nested deeper than 16"));
        assertDoesNotThrow(() -> sh("while a ; do ".repeat(16) + "b" + " ; done".repeat(16)));
    }

    @Test
    void writtenBackAsTheyWere() throws Exception {
        for (String chain : List.of(
                "if a ; then b ; fi",
                "if a && b ; then b ; c ; elif d ; then e ; else f ; fi | g",
                "for p in a $(b ; c) 'd ; e' ; do echo $p ; done",
                "for global.p in {1..5} ; do echo \\(a\\) ; done && x",
                "while a ; do b & done & until [ $x = 1 ] ; do c ; d & done",
                "(if a & then b & else c & fi)",
                "echo done ; /done ; /if a")) {
            Node node = sh(chain);
            assertEquals(chain, ChainFormatter.toSh(node));
            assertEquals(node, sh(ChainFormatter.toSh(node)), chain);
        }
    }

    @Test
    void aTransparentCommandNamedLikeAWordSurvivesTheRewrite() throws Exception {
        Node node = NodeParser.parse("a && /done", NodeParser.Mode.TRANSPARENT, 32);
        assertEquals("a && /done", ChainFormatter.toSh(node));
        assertEquals(node, sh(ChainFormatter.toSh(node)));
    }

    @Test
    void layoutMarksTheWords() {
        ChainLayout layout = ChainLayout.forInput("/sh for p in a ; do b ; done | c", false).orElseThrow();
        assertEquals(List.of(new Span(Kind.KEYWORD_END, 4, 7), new Span(Kind.WORDS, 8, 14), new Span(Kind.OPERATOR, 15, 16),
                new Span(Kind.KEYWORD, 17, 19), new Span(Kind.COMMAND, 20, 21), new Span(Kind.OPERATOR, 22, 23),
                new Span(Kind.KEYWORD_END, 24, 28), new Span(Kind.OPERATOR, 29, 30), new Span(Kind.COMMAND, 31, 32)), layout.spans());
        assertTrue(layout.error().isEmpty());
    }

    @Test
    void layoutKnowsWhereACommandCanStart() {
        String line = "/sh for p in a ; do  b ; done ";
        ChainLayout layout = ChainLayout.forInput(line, false).orElseThrow();
        assertFalse(layout.commandCanStartAt(line.indexOf("p in")), "not at for's name");
        assertFalse(layout.commandCanStartAt(line.indexOf(" ;")), "not in its words");
        assertFalse(layout.commandCanStartAt(line.indexOf("do") + 2), "not glued to do");
        assertTrue(layout.commandCanStartAt(line.indexOf("do") + 3), "after do and a space");
        assertFalse(layout.commandCanStartAt(line.length()), "not after done");
        assertEquals(new ChainLayout.Window(4, 6), ChainLayout.forInput("/sh fi", false).orElseThrow().window(6), "fi may become fill");
        assertTrue(ChainLayout.forInput("/sh a ; for", false).orElseThrow().commandCanStartAt(11), "for may become forceload");
        assertFalse(ChainLayout.forInput("/sh if a ; then b ; fi", false).orElseThrow().commandCanStartAt(22), "this fi is finished");
        assertTrue(ChainLayout.forInput("/sh for p in a", false).orElseThrow().error().orElseThrow().getMessage().startsWith("'for' needs '; do'"));
    }
}
