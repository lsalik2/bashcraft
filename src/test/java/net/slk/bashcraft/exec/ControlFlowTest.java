package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.NodeParser;
import net.slk.bashcraft.pipe.Feedback;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Running if, for, while and until (spec D2 §5). */
class ControlFlowTest {
    private static final ExecResult FAIL = ExecResult.failure();
    private static final int BUDGET = 40;

    private final FakeRunner runner = new FakeRunner();
    private final FakeJobs jobs = new FakeJobs();
    private final Map<String, String> own = new HashMap<>();
    private final Map<String, String> aliases = new HashMap<>();
    private boolean typed = true;

    private ChainExecutor executor() {
        ShellContext context = new ShellContext(new VariableTable(own, own, typed, true),
                new AliasTable(aliases, aliases, true, true, name -> false), null, jobs);
        return new ChainExecutor(runner, context, true, BUDGET, 8, 32);
    }

    private ExecResult run(String chain) throws Exception {
        try (DepthGuard.Scope ignored = DepthGuard.enter(8).orElseThrow()) {
            return executor().execute(NodeParser.parse(chain, NodeParser.Mode.SH, 32));
        }
    }

    private void wake(Continuation continuation) {
        try (DepthGuard.Scope ignored = DepthGuard.enter(8).orElseThrow()) {
            executor().resume(continuation);
        }
    }

    /** Wakes the one waiting chain until it ends, at most {@code times} times; returns how often it woke. */
    private int wakeAll(int times) {
        Continuation next = jobs.queued.getFirst().continuation();
        for (int i = 1; i <= times; i++) {
            jobs.requeued.clear();
            wake(next);
            if (jobs.requeued.isEmpty()) {
                return i;
            }
            next = jobs.requeued.getFirst().continuation();
        }
        return times;
    }

    @Test
    void ifTakesTheFirstBranchWhoseTestPasses() throws Exception {
        String chain = "if [ $x = 1 ] ; then echo one ; elif [ $x = 2 ] ; then echo two ; else echo other ; fi ; echo after";
        for (Map.Entry<String, String> expected : Map.of("1", "one", "2", "two", "3", "other").entrySet()) {
            runner.echoed.clear();
            own.put("x", expected.getKey());
            assertTrue(run(chain).success());
            assertEquals(List.of(expected.getValue(), "after"), runner.echoed);
        }
        assertEquals(List.of(), runner.errors);
    }

    @Test
    void ifCountsAsWhatItsBranchDidAndSucceedsWithoutOne() throws Exception {
        runner.on("bad", FAIL);
        assertFalse(run("if a ; then bad ; fi").success());
        ExecResult nothing = run("if bad ; then a ; fi && echo $?");
        assertTrue(nothing.success());
        assertEquals(List.of("0"), runner.echoed);
        assertEquals(1, run("if bad ; then a ; fi").result(), "worked, so execute store and command blocks see a 1");
    }

    @Test
    void forSetsItsVariableForEveryWord() throws Exception {
        ExecResult result = run("for p in a 'b c' {1..2} ; do echo $p ; done ; echo last $p");
        assertTrue(result.success());
        assertEquals(List.of("a", "b c", "1", "2", "last 2"), runner.echoed);
        run("for global.q in x ; do echo $global.q ; done");
        assertEquals("x", own.get("q"));
    }

    @Test
    void forRunsOverAListsItems() throws Exception {
        runner.on("list", new ExecResult(true, 2, List.of(Feedback.translatable("commands.list.players", "2 online", 2, 20, "Steve, Big Bob"))));
        run("for p in $(list) ; do echo hi $p ; done ; list | for p in {value} ; do echo bye $p ; done");
        assertEquals(List.of("hi Steve", "hi Big Bob", "bye Steve", "bye Big Bob"), runner.echoed);
        runner.echoed.clear();
        runner.on("many", new ExecResult(true, 2, List.of(Feedback.plain("a b"), Feedback.plain("c d"))));
        run("for p in $(many) $(echo e f) ; do echo $p ; done");
        assertEquals(List.of("a b", "c d", "e", "f"), runner.echoed.stream().filter(line -> !line.equals("e f")).toList(),
                "one word per message, as each gets; a single text splits");
    }

    @Test
    void anEmptyListRunsNothingAndSucceeds() throws Exception {
        assertTrue(run("echo a | grep nope | for p in {value} ; do b ; done && c").success());
        assertEquals(List.of("c"), runner.ran);
    }

    @Test
    void whileAndUntilTestBeforeEveryPass() throws Exception {
        assertTrue(run("n=3 ; while [ $n -gt 0 ] ; do echo $n ; n=$(( n - 1 )) ; done && echo status $?").success());
        assertEquals(List.of("3", "2", "1", "status 0"), runner.echoed);
        runner.echoed.clear();
        run("until [ $n -ge 2 ] ; do n=$(( n + 1 )) ; echo $n ; done");
        assertEquals(List.of("1", "2"), runner.echoed);
    }

    @Test
    void aLoopCountsAsItsLastBodyCommand() throws Exception {
        runner.on("bad", FAIL);
        assertTrue(run("while [ ] ; do a ; done").success());
        assertFalse(run("for p in a b ; do bad ; done").success());
        assertFalse(run("n=0 ; until [ $n = 1 ] ; do n=1 ; bad ; done").success(), "not as the test that ended it");
        run("for p in a b ; do echo $p ; done | say got");
        assertEquals("say got b", runner.ran.getLast());
        assertEquals(List.of("a", "b"), runner.echoed);
        assertTrue(runner.options.get(runner.options.size() - 2).swallowSuccess(), "output that goes into a pipe is hidden");
    }

    @Test
    void pipedValuesReachTheTest() throws Exception {
        run("echo 5 | if [ {value} -lt 10 ] ; then echo low ; else echo high ; fi");
        assertEquals("low", runner.echoed.getLast());
        run("n=0 ; echo 2 | while [ $n -lt {value} ] ; do n=$(( n + 1 )) ; echo $n ; done");
        assertEquals(List.of("1", "2"), runner.echoed.subList(runner.echoed.size() - 2, runner.echoed.size()));
        assertFalse(run("echo 5 | for p in a ; do b ; done").success());
        assertEquals(List.of("[2] for: use {value} for the piped value"), runner.errors);
    }

    @Test
    void errorsAreNumberedAsWritten() throws Exception {
        run("for p in $nope ; do a ; done ; if a ; then echo $nope ; fi");
        assertEquals(List.of("[1] $nope is not set", "[4] $nope is not set"), runner.errors);
        assertEquals(List.of("a"), runner.ran);
    }

    @Test
    void aLoopThatNeverEndsStopsAtTheCommandLimit() throws Exception {
        assertFalse(run("while [ 1 ] ; do a ; done").success());
        assertEquals(BUDGET / 2, runner.ran.size());
        assertEquals(List.of("[1] too many commands across nested chains (max 40)"), runner.errors);
    }

    @Test
    void passesThatRunNothingCountToo() throws Exception {
        own.put("empty", "");
        String nothing = "for q in $empty ; do a ; done";
        assertFalse(run("while " + nothing + " ; do " + nothing + " ; done").success());
        assertFalse(run("for p in {1..10000} ; do " + nothing + " ; done").success());
        assertEquals(List.of("[1] too many commands across nested chains (max 40)", "[1] too many commands across nested chains (max 40)"),
                runner.errors);
        assertEquals("41", own.get("p"), "the pass after the last allowed one is where it stops");
    }

    @Test
    void aTestThatCantRunEndsTheLoop() throws Exception {
        assertFalse(run("until [ $nope = 1 ] ; do a ; done").success());
        assertFalse(run("until [ x -eq 1 ] ; do a ; done").success());
        assertFalse(run("until [ 1 ; do a ; done").success());
        runner.on("tpyo", ExecResult.unreadable());
        assertFalse(run("until tpyo ; do a ; done").success());
        aliases.put("check", "[ $nope ]");
        assertFalse(run("until check ; do a ; done").success());
        assertEquals(List.of(), runner.ran.stream().filter(command -> !command.equals("tpyo")).toList());
        assertEquals(4, runner.errors.size());
    }

    @Test
    void aPassThatEndsRefusedEndsTheLoopButAFailedCommandDoesNot() throws Exception {
        assertFalse(run("for p in a b c ; do echo $nope ; done").success());
        assertEquals(1, runner.errors.size());
        runner.on("give a", ExecResult.unreadable()).on("give b", FAIL);
        assertTrue(run("for p in a b c ; do give $p ; done").success());
        assertEquals(List.of("give a", "give b", "give c"), runner.ran);
    }

    @Test
    void aVariableThatCantBeSetEndsTheLoop() throws Exception {
        assertFalse(run("for p in " + "x".repeat(1025) + " b ; do a ; done").success());
        assertEquals(1, runner.errors.size());
        assertTrue(runner.errors.getFirst().startsWith("[1] "), runner.errors.toString());
        assertEquals(List.of(), runner.ran);
    }

    @Test
    void aForLoopPausesAndGoesOn() throws Exception {
        run("for i in {3..1} ; do echo $i ; sleep 20 ; done ; echo go");
        assertEquals(List.of("3"), runner.echoed);
        assertEquals("for i in {3..1} ; do echo $i ; sleep 20 ; done ; echo go", jobs.queued.getFirst().text());
        assertEquals(3, wakeAll(9));
        assertEquals(List.of("3", "2", "1", "go"), runner.echoed);
    }

    @Test
    void aSleepAtTheEndOfTheLastPassLeavesNothingToRun() throws Exception {
        run("for i in a ; do sleep 20 ; done");
        assertEquals(0, jobs.queued.getFirst().continuation().depth());
        run("if a ; then sleep 20 ; fi");
        assertEquals(0, jobs.queued.getLast().continuation().depth());
    }

    @Test
    void whileAndUntilPauseInTheBodyAndInTheTest() throws Exception {
        run("n=0 ; while [ $n -lt 2 ] ; do n=$(( n + 1 )) ; echo $n ; sleep 5 ; done ; echo end $?");
        assertEquals(2, wakeAll(9));
        assertEquals(List.of("1", "2", "end 0"), runner.echoed);
        runner.echoed.clear();
        jobs.queued.clear();
        runner.on("bad", FAIL);
        run("until sleep 5 && [ $n = 4 ] ; do n=$(( n + 1 )) ; echo $n ; bad ; done ; echo end $?");
        assertEquals(List.of(), runner.echoed);
        assertEquals(3, wakeAll(9));
        assertEquals(List.of("3", "4", "end 1"), runner.echoed, "the loop counts as its last pass, also across a pause");
    }

    @Test
    void ifPausesInItsTest() throws Exception {
        runner.on("bad", FAIL);
        run("if sleep 5 ; bad ; then echo a ; elif sleep 6 ; good ; then echo b ; else echo c ; fi ; echo end");
        assertEquals(5, jobs.queued.getFirst().delay());
        assertEquals(2, wakeAll(9));
        assertEquals(List.of("b", "end"), runner.echoed);
    }

    @Test
    void anEndlessLoopKeepsItsFrames() throws Exception {
        run("(while [ 1 ] ; do for i in a b ; do sleep 1 ; done ; done) ; echo never");
        assertEquals(50, wakeAll(50));
        assertTrue(jobs.requeued.getFirst().continuation().depth() <= 3);
        assertEquals(List.of(), runner.errors, "every wake has a fresh budget");
        assertEquals(List.of(), runner.echoed);
    }

    @Test
    void loopsWorkInBackgroundAndInAliases() throws Exception {
        aliases.put("count", "for i in {1..$1} ; do echo $i of $1 ; sleep 1 ; done ; echo done $1");
        run("count 2 & echo now");
        assertEquals(List.of("1 of 2", "now"), runner.echoed);
        assertEquals(2, wakeAll(9));
        assertEquals(List.of("1 of 2", "now", "2 of 2", "done 2"), runner.echoed);
    }

    @Test
    void sleepStillCantRunWhereTheAnswerIsNeededAtOnce() throws Exception {
        run("for i in a b ; do sleep 1 ; done | x ; y");
        assertEquals(List.of("[2] sleep can't run inside a pipe"), runner.errors);
        assertEquals(List.of(), runner.ran);
    }

    @Test
    void testsHideWhatAFalseExecuteIfSays() throws Exception {
        aliases.put("near", "execute if near");
        runner.on("execute if near", FAIL);
        run("if (near) ; then a ; else b ; fi ; while sleep 5 ; execute if near ; do c ; done ; execute if near");
        wakeAll(9);
        assertEquals(List.of("execute if near", "b", "execute if near", "execute if near"), runner.ran);
        assertEquals(List.of(true, false, true, false), runner.options.stream().map(RunOptions::test).toList());
    }

    @Test
    void anAliasThatEndsInALoopMustSayWhereItsWordsGo() throws Exception {
        aliases.put("all", "for p in a ; do say $p ; done");
        aliases.put("greet", "for p in \"$@\" ; do say hi $p ; done");
        aliases.put("both", "for p in a ; do say $p ; done ; say end");
        assertFalse(run("all x ; b").errored());
        assertEquals(List.of("[1] alias all: use $1 or $@ to say where its words go"), runner.errors);
        run("greet Steve 'Big Bob' ; both x ; all");
        assertEquals(List.of("b", "say hi Steve", "say hi Big Bob", "say a", "say end x", "say a"), runner.ran);
    }

    @Test
    void anElevatedLoopChecksEachWordFromAPlayer() throws Exception {
        typed = false;
        runner.on("list", new ExecResult(true, 2, List.of(Feedback.translatable("commands.list.players", "2 online", 2, 20, "Steve, Alex"))));
        run("for p in $(list) ; do say $p ; done");
        assertEquals(List.of("list", "say Steve", "say Alex"), runner.ran);
        runner.on("names", new ExecResult(true, 1, List.of(Feedback.translatable("commands.list.players", "1 online", 1, 20, "a;b"))));
        run("for p in $(names) ; do say $p ; done");
        assertEquals(List.of(Expander.NOT_PLAIN), runner.errors.stream().map(error -> error.substring(4)).toList());
    }

    @Test
    void valuesNeverMakeAWord() throws Exception {
        own.put("x", "done ; b");
        run("for p in a ; do say $x ; done");
        assertEquals(List.of("say done ; b"), runner.ran, "one command, handed to Minecraft as text");
    }
}
