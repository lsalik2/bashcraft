package net.slk.bashcraft.exec;

import net.slk.bashcraft.pipe.PipeValue;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The words of a for list (spec D2 §4). */
class LoopWordsTest {
    private static final Map<String, List<String>> CHAINS = Map.of(
            "list", List.of("Steve", "Big Bob", "Alex"),
            "none", List.of());

    private static VariableTable variables(boolean typed) {
        Map<String, String> own = new HashMap<>(Map.of("x", "a  b", "empty", "", "n", "3", "op", "{1..3}", "q", "\"a b\""));
        return new VariableTable(own, new HashMap<>(Map.of("n", "3")), typed, true);
    }

    private static List<String> words(String text, Variables variables, List<String> piped, Arguments arguments) throws ExpansionException {
        Expander.PipeInput input = piped == null ? null : new Expander.PipeInput(new PipeValue.Items(piped), 1);
        return LoopWords.of(text, variables, 0, chain -> {
            List<String> items = CHAINS.get(chain);
            return new LoopWords.Value(String.join(" ", items), items);
        }, input, piped, arguments);
    }

    private static List<String> words(String text) throws ExpansionException {
        return words(text, variables(true), null, null);
    }

    private static String error(String text) {
        return assertThrows(ExpansionException.class, () -> words(text)).getMessage();
    }

    @Test
    void writtenWordsSplitAtSpacesOutsideQuotes() throws Exception {
        assertEquals(List.of("a", "b c", "d", "e[f=\"g h\"]", "don't"), words("a  \"b c\" 'd' e[f=\"g h\"] don't"));
        assertEquals(List.of("", "a \\\" b"), words("'' \"a \\\" b\""));
    }

    @Test
    void valuesSplitAtSpacesUnlessQuoted() throws Exception {
        assertEquals(List.of("a", "b"), words("$x"));
        assertEquals(List.of("a  b"), words("\"$x\""));
        assertEquals(List.of("$x"), words("'$x'"));
        assertEquals(List.of("1a", "b2", "3"), words("1${x}2 $n"));
        assertEquals(List.of(), words("$empty"));
        assertEquals(List.of("", "z"), words("\"$empty\" z$empty"));
        assertEquals(List.of("\"a", "b\""), words("$q"), "quotes in a value are text");
    }

    @Test
    void listsKeepTheirItemsWhole() throws Exception {
        assertEquals(List.of("Steve", "Big Bob", "Alex"), words("$(list)"));
        assertEquals(List.of("Steve Big Bob Alex"), words("\"$(list)\""));
        assertEquals(List.of("x-Steve", "Big Bob", "Alex-y"), words("x-$(list)-y"));
        assertEquals(List.of("z"), words("$(none) z"));
    }

    @Test
    void pipedItemsGoInWhereValueSays() throws Exception {
        assertEquals(List.of("a b", "c", "z"), words("{value} z", variables(true), List.of("a b", "c"), null));
        assertEquals(List.of("a b c"), words("\"{value}\"", variables(true), List.of("a b", "c"), null));
    }

    @Test
    void anAliasesArgumentsAreOneWordEach() throws Exception {
        Arguments arguments = Arguments.of(List.of("Big Bob", "c"));
        assertEquals(List.of("Big Bob", "c"), words("$@", variables(true), null, arguments));
        assertEquals(List.of("Big Bob", "c", "z"), words("\"$@\" z", variables(true), null, arguments));
        assertEquals(List.of("to Big Bob c"), words("\"to $@\"", variables(true), null, arguments));
        assertEquals(List.of("Big", "Bob", "2"), words("$1 $#", variables(true), null, arguments));
        assertEquals(List.of(), words("\"$@\"", variables(true), null, Arguments.of(List.of())));
    }

    @Test
    void rangesCountUpAndDown() throws Exception {
        assertEquals(List.of("1", "2", "3"), words("{1..3}"));
        assertEquals(List.of("2", "1", "0", "-1", "x"), words("{2..-1} x"));
        assertEquals(List.of("1", "2", "3"), words("{1..$n}"));
        assertEquals(List.of("4", "5"), words("{$(( n + 1 ))..5}"));
        assertEquals(List.of("{1..3}", "{1..3}", "{1..3}", "a{1..3}", "{1..}", "{a..c}"),
                words("\"{1..3}\" '{1..3}' $op a{1..3} {1..} {a..c}"), "only written, unquoted braces count");
        assertEquals(10_000, words("{1..10000}").size());
        assertEquals("for: more than 10000 words", error("{0..10000}"));
        assertEquals("for: more than 10000 words", error("{-999999999999999999..999999999999999999}"));
        assertEquals("for: more than 10000 words", error("{1..6000} {1..6000}"));
        List<String> mixed = words("x {3..1} y {5..5} z");
        assertEquals(List.of("x", "3", "2", "1", "y", "5", "z"), mixed);
        assertEquals("1", mixed.get(3));
        assertThrows(IndexOutOfBoundsException.class, () -> mixed.get(7));
    }

    @Test
    void escapesAndErrorsAreTheUsualOnes() throws Exception {
        assertEquals(List.of("$x"), words("\\$x"));
        assertEquals("$nope is not set", error("a $nope"));
        assertEquals("bad ${…}", error("${1x}"));
        assertEquals("too many $ references (max 256)", error("$n ".repeat(257)));
    }

    @Test
    void anElevatedChainChecksEachWordFromAPlayer() throws Exception {
        VariableTable elevated = variables(false);
        assertEquals(Expander.NOT_PLAIN, assertThrows(ExpansionException.class, () -> words("$(list)", elevated, null, null)).getMessage());
        assertEquals(List.of("Steve", "Alex_1"), words("{value}", elevated, List.of("Steve", "Alex_1"), null));
        assertEquals(Expander.NOT_PLAIN,
                assertThrows(ExpansionException.class, () -> words("\"{value}\"", elevated, List.of("Steve", "Alex_1"), null)).getMessage());
        assertEquals(Expander.NOT_PLAIN,
                assertThrows(ExpansionException.class, () -> words("$@", elevated, null, Arguments.of(List.of("a;b")))).getMessage());
        assertEquals(List.of("a;b"), words("$@", elevated, null, new Arguments(List.of("a;b"), List.of(false))));
        assertEquals(List.of("3"), words("$n", elevated, null, null));
        assertEquals(List.of("a", "b"), words("$my.x", elevated, null, null), "a player's variable is checked per word too");
        assertEquals(Expander.NOT_PLAIN, assertThrows(ExpansionException.class, () -> words("\"$my.x\"", elevated, null, null)).getMessage());
        assertEquals(Expander.NOT_PLAIN, assertThrows(ExpansionException.class, () -> words("$my.q", elevated, null, null)).getMessage());
        assertEquals(List.of("a", "b"), words("$1", elevated, null, Arguments.of(List.of("a b"))));
    }
}
