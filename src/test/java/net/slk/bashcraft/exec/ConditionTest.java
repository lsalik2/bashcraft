package net.slk.bashcraft.exec;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConditionTest {
    private static final Variables V = new VariableTable(
            new HashMap<>(Map.ofEntries(Map.entry("x", "5"), Map.entry("sp", "a b"), Map.entry("e", ""), Map.entry("dash", "-n"),
                    Map.entry("bang", "!"), Map.entry("close", "]"), Map.entry("eq", "="), Map.entry("q", "\"hi\""),
                    Map.entry("word", "abc"), Map.entry("minus", "-"), Map.entry("letter", "a"))),
            new HashMap<>(Map.of("round", "3")));
    private static final Expander.Substituter SUB = chain -> chain.strip().equals("echo a b") ? "a b" : "x";

    /** The words after {@code [}, closing {@code ]} included, as the executor hands them over. */
    private static boolean t(String afterBracket) throws ExpansionException {
        return Condition.test(Expander.expandParts(afterBracket, V, 0, SUB, null), V);
    }

    private static String err(String afterBracket) {
        return assertThrows(ExpansionException.class, () -> t(afterBracket), afterBracket).getMessage();
    }

    @Test
    void numbers() throws Exception {
        assertTrue(t("1 -lt 2 ]"));
        assertFalse(t("2 -lt 1 ]"));
        assertTrue(t("2 -le 2 ]"));
        assertTrue(t("3 -gt 2 ]"));
        assertTrue(t("2 -ge 2 ]"));
        assertTrue(t("$x -eq 5 ]"));
        assertTrue(t("4 -ne 5 ]"));
        assertTrue(t("12.5 -gt 12 ]"), "decimals compare exactly");
        assertTrue(t("12.0 -eq 12 ]"));
        assertTrue(t("-3 -lt 2 ]"));
        assertEquals("[ ]: \"abc\" is not a number", err("abc -lt 2 ]"));
    }

    @Test
    void text() throws Exception {
        assertTrue(t("a = a ]"));
        assertFalse(t("a == b ]"));
        assertTrue(t("a != b ]"));
        assertFalse(t("A = a ]"), "text compares case-sensitively");
    }

    @Test
    void wordCounts() throws Exception {
        assertFalse(t("]"));
        assertTrue(t("hi ]"));
        assertFalse(t("\"\" ]"));
        assertTrue(t("! ]"));
        assertTrue(t("-z \"\" ]"));
        assertFalse(t("-n \"\" ]"));
        assertTrue(t("-n hi ]"));
        assertFalse(t("-z hi ]"));
        assertFalse(t("! a = a ]"));
        assertTrue(t("! -z hi ]"));
        assertFalse(t("! hi ]"));
        assertTrue(t("! a = b ]"));
        assertTrue(t("-v x ]"));
        assertFalse(t("-v nope ]"));
        assertTrue(t("-v global.round ]"));
        assertTrue(t("-v my.x ]"));
        assertEquals("[ ]: bad name 1bad", err("-v 1bad ]"));
    }

    @Test
    void splitting() throws Exception {
        assertTrue(t("$sp = \"a b\" ]"), "a value is one word even with a space in it");
        assertTrue(t("-z $e ]"), "an empty value is still a word");
        assertTrue(t("$e = \"\" ]"));
        assertTrue(t("\"$sp\" = 'a b' ]"));
        assertTrue(t("$q = '\"hi\"' ]"), "quotes inside a value stay");
        assertTrue(t("'$x' = '$x' ]"));
    }

    @Test
    void substitutionWithSpacesIsOneWord() throws Exception {
        assertTrue(t("$(echo a b) = \"a b\" ]"));
    }

    @Test
    void valuesAreNeverOperators() throws Exception {
        assertTrue(t("$dash ]"));
        assertTrue(t("$dash = -n ]"));
        assertFalse(t("$bang = a ]"));
        assertTrue(t("\"-z\" ]"));
        assertEquals("[ ]: needs a closing ]", err("a = $close"));
        assertTrue(err("a $eq a ]").startsWith("[ ]: "));
        assertTrue(err("a \"=\" a ]").startsWith("[ ]: "));
    }

    @Test
    void refusals() {
        assertEquals("[ ]: use -lt or -gt to compare numbers", err("5 < 6 ]"));
        assertEquals("[ ]: use -lt or -gt to compare numbers", err("5 > 6 ]"));
        assertEquals("[ ]: unknown test -f", err("-f x ]"));
        assertEquals("[ ]: unknown test -foo", err("a -foo b ]"));
        assertEquals("[ ]: needs a closing ]", err("1 -lt 2"));
        assertEquals("[ ]: needs a closing ]", err(""));
        assertEquals("[ ]: too many words; join tests with && or ||", err("a = a = a ]"));
    }

    @Test
    void quotesOpenAsWrittenWhateverTheValueBeforeThem() throws Exception {
        // ${…} ends in a brace, so the quote after it opens, as the tokenizer reads the source: one word.
        assertTrue(t("${word}\"b c\" = 'abc\"b c\"' ]"));
        // $name ends in a letter, so the quote after it is plain text, whatever the value is: three words, never one.
        assertFalse(t("$minus\"x = y\" ]"));
        assertFalse(t("$letter\"x = y\" ]"));
    }
}
