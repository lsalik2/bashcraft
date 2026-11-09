package net.slk.bashcraft.exec;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BuiltinsTest {
    @Test
    void assignments() {
        assertEquals(new Builtins.Call(Builtins.Kind.ASSIGN, "x", "5"), Builtins.classify("x=5"));
        assertEquals(new Builtins.Call(Builtins.Kind.ASSIGN, "global.home", "\"0 80 0\""), Builtins.classify("global.home=\"0 80 0\""));
        assertEquals(new Builtins.Call(Builtins.Kind.ASSIGN, "x", ""), Builtins.classify("x="));
    }

    @Test
    void unsetAndEcho() {
        assertEquals(new Builtins.Call(Builtins.Kind.UNSET, "my.x", ""), Builtins.classify("unset my.x"));
        assertEquals(new Builtins.Call(Builtins.Kind.ECHO, "", "a  b"), Builtins.classify("echo a  b"));
        assertEquals(new Builtins.Call(Builtins.Kind.ECHO, "", ""), Builtins.classify("echo"));
    }

    @Test
    void builtinsNeedExactWords() {
        assertEquals(Builtins.Kind.NONE, Builtins.classify("echoes hi").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("unsetall").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("x == y").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("1x=2").kind());
        assertEquals(new Builtins.Call(Builtins.Kind.NONE, "", "say hi"), Builtins.classify("say hi"));
    }

    @Test
    void unquoteRemovesOneMatchingPair() {
        assertEquals("0 80 0", Builtins.unquote("\"0 80 0\""));
        assertEquals("a", Builtins.unquote("'a'"));
        assertEquals("\"a'", Builtins.unquote("\"a'"));
        assertEquals("\"", Builtins.unquote("\""));
    }

    @Test
    void pipeBuiltins() {
        assertEquals(new Builtins.Call(Builtins.Kind.GREP, "", "-v Steve"), Builtins.classify("grep -v Steve"));
        assertEquals(new Builtins.Call(Builtins.Kind.GREP, "", ""), Builtins.classify("grep"));
        assertEquals(new Builtins.Call(Builtins.Kind.STORE, "", "score @s best"), Builtins.classify("store score @s best"));
        assertEquals(new Builtins.Call(Builtins.Kind.EACH, "", "msg {value} hi"), Builtins.classify("each msg {value} hi"));
        assertEquals(Builtins.Kind.NONE, Builtins.classify("grepper x").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("storefront").kind());
    }

    @Test
    void sleepIsABuiltin() {
        assertEquals(new Builtins.Call(Builtins.Kind.SLEEP, "", "20"), Builtins.classify("sleep 20"));
        assertEquals(Builtins.Kind.NONE, Builtins.classify("sleepy 20").kind());
    }

    @Test
    void killIsBuiltinOnlyWithPercent() {
        assertEquals(new Builtins.Call(Builtins.Kind.KILL, "", "%1 %2"), Builtins.classify("kill %1 %2"));
        assertEquals(new Builtins.Call(Builtins.Kind.JOBS, "", ""), Builtins.classify("jobs"));
        assertEquals(Builtins.Kind.NONE, Builtins.classify("kill @e[type=zombie]").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("kill").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("kill 2").kind());
    }

    @Test
    void eachBodyStartsAfterEveryEachWord() {
        assertEquals(5, Builtins.eachBody("each echo {value} is online"));
        assertEquals(7, Builtins.eachBody("each   tp @s ~ ~1 ~"));
        assertEquals(10, Builtins.eachBody("each each gamemode creative"));
        assertEquals(5, Builtins.eachBody("each "));
        assertEquals(0, Builtins.eachBody("each"));
        assertEquals(0, Builtins.eachBody("echo each "));
        assertEquals(0, Builtins.eachBody("eachother x"));
    }

    @Test
    void testBrackets() {
        assertEquals(new Builtins.Call(Builtins.Kind.TEST, "", "1 -lt 2 ]"), Builtins.classify("[ 1 -lt 2 ]"));
        assertEquals(new Builtins.Call(Builtins.Kind.TEST, "", ""), Builtins.classify("["));
        assertEquals(Builtins.Kind.NONE, Builtins.classify("[x ]").kind());
        assertEquals(Builtins.Kind.NONE, Builtins.classify("test 1 -lt 2").kind(), "vanilla's /test stays vanilla's");
    }
}
