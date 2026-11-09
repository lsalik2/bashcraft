package net.slk.bashcraft.exec;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ArithmeticTest {
    private static final Variables V = new VariableTable(
            new HashMap<>(Map.of("n", "4", "pos", "12.7", "neg", "-12.3", "bad", "abc")),
            new HashMap<>(Map.of("round", "3")));

    private static long eval(String written) throws ExpansionException {
        return Arithmetic.evaluate(List.of(new Expander.Part(written, false)), V, 0);
    }

    private static String error(String written) {
        return assertThrows(ExpansionException.class, () -> eval(written), written).getMessage();
    }

    @Test
    void precedence() throws Exception {
        assertEquals(7, eval("1 + 2 * 3"));
        assertEquals(9, eval("(1 + 2) * 3"));
        assertEquals(3, eval("10 - 4 - 3"));
        assertEquals(512, eval("2 ** 3 ** 2"));
        assertEquals(4, eval("-2 ** 2"));
        assertEquals(30, eval("0 ? 10 : 0 ? 20 : 30"));
    }

    @Test
    void bashDivision() throws Exception {
        assertEquals(3, eval("7 / 2"));
        assertEquals(-3, eval("-7 / 2"));
        assertEquals(-1, eval("-7 % 3"));
        assertEquals(1, eval("7 % -3"));
    }

    @Test
    void comparisonsAndLogic() throws Exception {
        assertEquals(1, eval("1 < 2"));
        assertEquals(0, eval("2 <= 1"));
        assertEquals(1, eval("3 >= 3"));
        assertEquals(0, eval("3 > 3"));
        assertEquals(1, eval("3 == 3"));
        assertEquals(0, eval("3 != 3"));
        assertEquals(1, eval("!0"));
        assertEquals(0, eval("!5"));
        assertEquals(0, eval("1 && 0"));
        assertEquals(1, eval("2 || 0"));
        assertEquals(1, eval("+1"));
    }

    @Test
    void laziness() throws Exception {
        assertEquals(0, eval("0 && 1 / 0"));
        assertEquals(1, eval("1 || 1 / 0"));
        assertEquals(5, eval("1 ? 5 : 1 / 0"));
        assertEquals(0, eval("0 && missing"));
    }

    @Test
    void names() throws Exception {
        assertEquals(8, eval("n * 2"));
        assertEquals(8, eval("my.n * 2"));
        assertEquals(4, eval("global.round + 1"));
        assertEquals(13, eval("pos + 1"));
        assertEquals(-13, eval("neg"));
        assertEquals("$((…)): missing is not set", error("missing + 1"));
        assertEquals("$((…)): \"abc\" is not a number", error("bad"));
    }

    @Test
    void valuesAreOperandsRoundedDown() throws Exception {
        assertEquals(5, Arithmetic.evaluate(List.of(new Expander.Part("2 -", false), new Expander.Part("-3", true)), V, 0));
        assertEquals(-13, Arithmetic.value(" -12.3 "));
        assertEquals(12, Arithmetic.value("+12.7"));
        assertEquals("$((…)): \"1 2 3\" is not a number",
                assertThrows(ExpansionException.class, () -> Arithmetic.value("1 2 3")).getMessage());
        assertEquals("$((…)): \"\" is not a number",
                assertThrows(ExpansionException.class, () -> Arithmetic.value("")).getMessage());
    }

    @Test
    void exponents() throws Exception {
        assertEquals(4611686018427387904L, eval("2 ** 62"));
        assertEquals(4052555153018976267L, eval("3 ** 39"));
        assertEquals(1, eval("1 ** 9223372036854775807"));
        assertEquals(0, eval("0 ** 9223372036854775807"));
        assertEquals(-1, eval("-1 ** 9223372036854775807"));
        assertEquals(1, eval("0 ** 0"));
        assertEquals("$((…)): negative exponent", error("2 ** -1"));
    }

    @Test
    void errors() {
        assertEquals("$((…)): division by zero", error("1 / 0"));
        assertEquals("$((…)): division by zero", error("1 % 0"));
        for (String big : List.of("9223372036854775807 + 1", "3037000500 * 3037000500", "2 ** 63", "3 ** 40",
                "(-9223372036854775807 - 1) / -1", "99999999999999999999", "2 ** 9223372036854775807")) {
            assertEquals("$((…)): number too big", error(big), big);
        }
        assertEquals("$((…)): write whole numbers (12, not 12.5)", error("1.5 * 2"));
        assertEquals("$((…)): nothing to compute", error("   "));
        assertEquals("$((…)): unclosed (", error("(1 + 2"));
        for (String change : List.of("n = 1", "n += 1", "n++", "--n")) {
            assertEquals("$((…)): can't change variables here; write x=$(( x + 1 ))", error(change), change);
        }
        for (String bad : List.of("1 +", "1 2", "1 + 2)", "1 & 2", "{value}", "\"1\"", "1 ? 2", "()")) {
            assertTrue(error(bad).startsWith("$((…)): "), bad);
        }
    }

    @Test
    void nesting() throws Exception {
        assertEquals(1, eval("(".repeat(31) + "1" + ")".repeat(31)));
        assertEquals(10001, eval("1 + ".repeat(10000) + "1"), "a long run of one operator is a loop, not nesting");
        for (String deep : List.of("(".repeat(40) + "1" + ")".repeat(40), "- ".repeat(40) + "1", "!".repeat(40) + "1",
                "2 ** ".repeat(40) + "1", "1 ? ".repeat(40) + "1" + " : 0".repeat(40),
                "(".repeat(20000) + "1" + ")".repeat(20000))) {
            assertEquals("$((…)): nested too deep (max 32)", error(deep));
        }
        assertEquals("$((…)): nested too deep (max 32)", assertThrows(ExpansionException.class,
                () -> Arithmetic.evaluate(List.of(new Expander.Part("(1)", false)), V, 32)).getMessage());
    }
}
