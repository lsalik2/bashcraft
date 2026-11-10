package net.slk.bashcraft.exec;

import net.slk.bashcraft.chain.NodeParser;
import net.slk.bashcraft.pipe.Feedback;
import net.slk.bashcraft.pipe.PipeValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

class ChainExecutorTest {
    private static final ExecResult FAIL = ExecResult.failure();

    private static ExecResult run(FakeRunner runner, String chain) throws Exception {
        return new ChainExecutor(runner, true).execute(NodeParser.parse(chain, NodeParser.Mode.SH, 32));
    }

    private static Feedback locateVillage() {
        Feedback coords = Feedback.translatable("chat.coordinates", "312, ~, -1040", 312, "~", -1040);
        return Feedback.translatable("commands.locate.structure.success", "The nearest minecraft:village is at [312, ~, -1040] (845 blocks away)",
                "minecraft:village", Feedback.translatable("chat.square_brackets", "[312, ~, -1040]", coords), 845);
    }

    @Test
    void andRunsNextAfterSuccess() throws Exception {
        FakeRunner r = new FakeRunner();
        assertTrue(run(r, "a && b").success());
        assertEquals(List.of("a", "b"), r.ran);
    }

    @Test
    void andSkipsNextAfterFailure() throws Exception {
        FakeRunner r = new FakeRunner().on("a", FAIL);
        assertFalse(run(r, "a && b").success());
        assertEquals(List.of("a"), r.ran);
    }

    @Test
    void orRunsOnlyAfterFailure() throws Exception {
        FakeRunner failing = new FakeRunner().on("a", FAIL);
        run(failing, "a || b");
        assertEquals(List.of("a", "b"), failing.ran);

        FakeRunner passing = new FakeRunner();
        ExecResult result = run(passing, "a || b");
        assertEquals(List.of("a"), passing.ran);
        assertTrue(result.success(), "status of a skipped segment is the previous one's");
    }

    @Test
    void semicolonAlwaysRuns() throws Exception {
        FakeRunner r = new FakeRunner().on("a", FAIL);
        assertTrue(run(r, "a && x ; b").success());
        assertEquals(List.of("a", "b"), r.ran);
    }

    @Test
    void mixedOperatorsEvaluateLeftToRight() throws Exception {
        FakeRunner r = new FakeRunner().on("b", FAIL);
        run(r, "a && b || c");
        assertEquals(List.of("a", "b", "c"), r.ran);
    }

    @Test
    void pipeAppendsExtractedCoordinates() throws Exception {
        FakeRunner r = new FakeRunner().on("locate structure minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        run(r, "locate structure minecraft:village | tp @s");
        assertEquals("tp @s 312 ~ -1040", r.ran.get(1));
    }

    @Test
    void pipePlaceholdersAndResult() throws Exception {
        FakeRunner r = new FakeRunner().on("locate structure minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        run(r, "locate structure minecraft:village | tp @s {x} 120 {z} ; say done");
        assertEquals("tp @s 312 120 -1040", r.ran.get(1));

        FakeRunner r2 = new FakeRunner().on("a", new ExecResult(true, 7, List.of(Feedback.plain("ok"))));
        run(r2, "a | say {result}");
        assertEquals("say 7", r2.ran.get(1));
    }

    @Test
    void pipedOutputIsSwallowedUnlessDisabled() throws Exception {
        FakeRunner r = new FakeRunner().on("a", new ExecResult(true, 1, List.of(Feedback.plain("5"))));
        run(r, "a | b");
        assertTrue(r.options.get(0).swallowSuccess());
        assertFalse(r.options.get(1).swallowSuccess());

        FakeRunner shown = new FakeRunner().on("a", new ExecResult(true, 1, List.of(Feedback.plain("5"))));
        new ChainExecutor(shown, false).execute(NodeParser.parse("a | b", NodeParser.Mode.SH, 32));
        assertFalse(shown.options.get(0).swallowSuccess());
    }

    @Test
    void failurePrefixesNumberSegmentsAcrossPipelines() throws Exception {
        FakeRunner single = new FakeRunner();
        run(single, "a");
        assertNull(single.options.get(0).failurePrefix());

        FakeRunner r = new FakeRunner().on("b", new ExecResult(true, 1, List.of(Feedback.plain("5"))));
        run(r, "a ; b | c");
        assertEquals(List.of("[1] ", "[2] ", "[3] "), r.options.stream().map(RunOptions::failurePrefix).toList());
    }

    @Test
    void failedPipeSourceStopsThePipelineSilently() throws Exception {
        FakeRunner r = new FakeRunner().on("a", FAIL);
        assertFalse(run(r, "a | b").success());
        assertEquals(List.of("a"), r.ran);
        assertEquals(List.of(), r.errors, "the command's own error was already shown");
    }

    @Test
    void nothingToPipeReportsAndOrRecovers() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, "say hi | tp @s || say fallback");
        assertEquals(List.of("[2] nothing to pipe from /say hi"), r.errors);
        assertEquals(List.of("say hi", "say fallback"), r.ran);
    }

    @Test
    void pipeCarriesZeroAndNegativeResults() throws Exception {
        Feedback score = Feedback.translatable("commands.scoreboard.players.get.success", "n has -1040 [bc]", "n", -1040, Feedback.plain("[bc]"));
        FakeRunner r = new FakeRunner().on("scoreboard players get n bc", new ExecResult(false, false, -1040, List.of(score)));
        run(r, "scoreboard players get n bc | setblock {value} 120 0 minecraft:stone");
        assertEquals(List.of("scoreboard players get n bc", "setblock -1040 120 0 minecraft:stone"), r.ran);
    }

    @Test
    void zeroResultStillFailsForAnd() throws Exception {
        FakeRunner r = new FakeRunner().on("a", new ExecResult(false, false, 0, List.of(Feedback.plain("0"))));
        assertFalse(run(r, "a && b").success());
        assertEquals(List.of("a"), r.ran);
    }

    @Test
    void nestedChainsShareACommandBudget() throws Exception {
        try (DepthGuard.Scope outer = DepthGuard.enter(8).orElseThrow()) {
            FakeRunner r = new FakeRunner();
            new ChainExecutor(r, true, 3).execute(NodeParser.parse("a ; b", NodeParser.Mode.SH, 32));
            try (DepthGuard.Scope inner = DepthGuard.enter(8).orElseThrow()) {
                new ChainExecutor(r, true, 3).execute(NodeParser.parse("c ; d", NodeParser.Mode.SH, 32));
            }
            assertEquals(List.of("a", "b", "c"), r.ran);
            assertEquals(List.of("[2] too many commands across nested chains (max 3)"), r.errors);
        }
        try (DepthGuard.Scope next = DepthGuard.enter(8).orElseThrow()) {
            FakeRunner r = new FakeRunner();
            new ChainExecutor(r, true, 3).execute(NodeParser.parse("a ; b ; c", NodeParser.Mode.SH, 32));
            assertEquals(List.of("a", "b", "c"), r.ran, "the budget resets when the outermost chain ends");
        }
    }

    @Test
    void missingPlaceholderIsReported() throws Exception {
        FakeRunner r = new FakeRunner().on("time query gametime",
                new ExecResult(true, 50, List.of(Feedback.translatable("commands.time.query", "The time is 50", 50))));
        assertFalse(run(r, "time query gametime | tp @s {x} 0 0").success());
        assertEquals(List.of("[2] {x} is not available from a number"), r.errors);
    }

    @Test
    void groupStatusDrivesTheNextOperator() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, "(a || b) && c");
        assertEquals(List.of("a", "c"), r.ran);

        FakeRunner failing = new FakeRunner().on("b", FAIL);
        run(failing, "(a && b) || c");
        assertEquals(List.of("a", "b", "c"), failing.ran);
    }

    @Test
    void skippedGroupDoesNotRun() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, "a || (b ; c)");
        assertEquals(List.of("a"), r.ran);
    }

    @Test
    void groupPipesItsLastCommandsOutput() throws Exception {
        FakeRunner r = new FakeRunner()
                .on("locate structure #minecraft:nope", FAIL)
                .on("locate structure #minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        run(r, "(locate structure #minecraft:nope || locate structure #minecraft:village) | tp @s");
        assertEquals(List.of("locate structure #minecraft:nope", "locate structure #minecraft:village", "tp @s 312 ~ -1040"), r.ran);
    }

    @Test
    void pipingIntoAGroupReachesOnlyItsFirstCommand() throws Exception {
        FakeRunner r = new FakeRunner().on("a", new ExecResult(true, 5, List.of(Feedback.plain("5"))));
        run(r, "a | (b ; c)");
        assertEquals(List.of("a", "b 5", "c"), r.ran);
    }

    @Test
    void numberingAndHiddenOutputAcrossGroups() throws Exception {
        FakeRunner r = new FakeRunner().on("b", new ExecResult(true, 1, List.of(Feedback.plain("5"))));
        run(r, "(a ; b) | c");
        assertEquals(List.of("[1] ", "[2] ", "[3] "), r.options.stream().map(RunOptions::failurePrefix).toList());
        assertEquals(List.of(true, true, false), r.options.stream().map(RunOptions::swallowSuccess).toList());
    }

    @Test
    void nothingToPipeFromAGroupNamesItsLastCommand() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, "(x ; a) | b");
        assertEquals(List.of("[3] nothing to pipe from /a"), r.errors);
    }

    private static VariableTable table() {
        Map<String, String> global = new HashMap<>();
        return new VariableTable(new HashMap<>(), global);
    }

    private static ExecResult run(FakeRunner runner, Variables variables, String chain) throws Exception {
        return new ChainExecutor(runner, variables, true, Integer.MAX_VALUE, 8).execute(NodeParser.parse(chain, NodeParser.Mode.SH, 32));
    }

    @Test
    void assignmentIsVisibleToTheNextCommand() throws Exception {
        FakeRunner r = new FakeRunner();
        VariableTable v = table();
        run(r, v, "x=11 && setblock $x 64 0 stone");
        assertEquals(List.of("setblock 11 64 0 stone"), r.ran);
        assertEquals(Optional.of("11"), v.get(Variables.Scope.OWN, "x"));
    }

    @Test
    void quotesAreStrippedAndScopesHonoured() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "home=\"0 80 0\" ; global.k=3 ; my.k=4 ; tp @s $home ; say $k $global.k");
        assertEquals(List.of("tp @s 0 80 0", "say 4 3"), r.ran);
    }

    @Test
    void unsetVariableFailsOnlyThatCommand() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "say $nope || say fallback");
        assertEquals(List.of("[1] $nope is not set"), r.errors);
        assertEquals(List.of("say fallback"), r.ran);
    }

    @Test
    void statusOfThePreviousCommand() throws Exception {
        FakeRunner r = new FakeRunner().on("a", FAIL);
        run(r, table(), "say $? ; a ; say $?");
        assertEquals(List.of("say 0", "a", "say 1"), r.ran);
    }

    @Test
    void substitutionInsertsTheExtractedValueAndHidesItsOutput() throws Exception {
        FakeRunner r = new FakeRunner().on("locate structure #minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        run(r, table(), "tp @s $(locate structure #minecraft:village)");
        assertEquals(List.of("locate structure #minecraft:village", "tp @s 312 ~ -1040"), r.ran);
        assertTrue(r.options.get(0).swallowSuccess());
        assertFalse(r.options.get(1).swallowSuccess());
    }

    @Test
    void substitutionWithoutAValueFails() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "say $(say hi) || say x");
        assertEquals(List.of("[1] $(…) produced no value"), r.errors);
        assertEquals(List.of("say hi", "say x"), r.ran);
    }

    @Test
    void unsetBuiltin() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x=1 ; unset x ; say $x");
        assertEquals(List.of("[3] $x is not set"), r.errors);
    }

    @Test
    void echoIsPipeable() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x=7 ; echo $x | scoreboard players set n obj");
        assertEquals(List.of("7"), r.echoed);
        assertEquals(List.of("scoreboard players set n obj 7"), r.ran);
    }

    @Test
    void assignmentFromAPipe() throws Exception {
        FakeRunner r = new FakeRunner().on("locate structure #minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        VariableTable v = table();
        run(r, v, "locate structure #minecraft:village | home=");
        assertEquals(Optional.of("312 ~ -1040"), v.get(Variables.Scope.OWN, "home"));
    }

    @Test
    void expandedValuesAreNotReparsed() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x='a && /b' ; say $x");
        assertEquals(List.of("say a && /b"), r.ran);
    }

    @Test
    void substitutionDepthIsLimited() throws Exception {
        FakeRunner r = new FakeRunner();
        new ChainExecutor(r, table(), true, Integer.MAX_VALUE, 2).execute(NodeParser.parse("say $(echo $(echo $(echo 1)))", NodeParser.Mode.SH, 32));
        // The innermost failure is reported first; each enclosing $( … ) then reports that it got no value.
        assertEquals("$(…) nested deeper than 2", r.errors.getFirst());
        assertTrue(r.echoed.isEmpty());
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void substitutionCommandsCountTowardTheBudget() throws Exception {
        try (DepthGuard.Scope outer = DepthGuard.enter(8).orElseThrow()) {
            FakeRunner r = new FakeRunner();
            new ChainExecutor(r, table(), true, 2, 8).execute(NodeParser.parse("say $(echo 1 ; echo 2)", NodeParser.Mode.SH, 32));
            assertEquals(List.of("1", "2"), r.echoed);
            assertEquals(List.of("too many commands across nested chains (max 2)"), r.errors);
        }
    }

    @Test
    void withoutVariablesAssignmentIsAnError() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, "x=1");
        assertEquals(List.of("variables are not available here"), r.errors);
    }

    @Test
    void variableTextIsNotAPlaceholder() throws Exception {
        FakeRunner r = new FakeRunner().on("get", new ExecResult(true, 5, List.of(Feedback.plain("5"))));
        run(r, table(), "q={value} ; get | say $q");
        assertEquals(List.of("get", "say {value} 5"), r.ran);
    }

    @Test
    void pipedTextIsNeverExpanded() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "echo \\$(danger) | say");
        assertEquals(List.of("say $(danger)"), r.ran);
    }

    @Test
    void valuesInsertedIntoANestedShAreEscaped() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x='1 && /kill @e $(y)' ; sh say $x");
        assertEquals(List.of("sh say 1 \\&\\& /kill @e \\$\\(y\\)"), r.ran);
    }

    @Test
    void pipeValuesIntoANestedShAreEscaped() throws Exception {
        FakeRunner r = new FakeRunner().on("a", new ExecResult(true, 1, List.of(Feedback.plain("x;y"))));
        run(r, table(), "a | execute as @a run sh say");
        assertEquals("execute as @a run sh say x\\;y", r.ran.get(1));
    }

    @Test
    void aValueCantBecomeTheCommandThatRunsCommands() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "c=sh ; x='1 && /kill @e' ; $c say $x");
        assertEquals(List.of("[3] a value can't decide which commands run"), r.errors);
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void aValueCantSupplyRun() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "r=run ; x='1 && /kill @e' ; execute as @a $r sh say $x ; execute as @a $(echo run) say hi");
        assertEquals(List.of("[3] a value can't decide which commands run", "[4] a value can't decide which commands run"), r.errors);
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void aCommandNamedByAVariableStillGetsEscapedValues() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "c=say ; x='a && b' ; $c $x");
        assertEquals(List.of("say a \\&\\& b"), r.ran);
    }

    @Test
    void valuesInFunctionMacroArgumentsAreEscaped() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x='1 && b' ; function ns:f {v:$x}");
        assertEquals(List.of("function ns:f {v:1 \\&\\& b}"), r.ran);
    }

    @Test
    void quotedValuesCantGoIntoCommandsThatRunCommands() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x='a\" && /kill \"b' ; execute as @a run sh say $x");
        assertEquals(List.of("[2] a value with quotes can't go into a command that runs other commands"), r.errors);
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void plainCommandsStillGetValuesAsIs() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "x='say \"hi\" && b' ; tellraw @a $x");
        assertEquals(List.of("tellraw @a say \"hi\" && b"), r.ran);
    }

    /** A chain run by a function as a player: unscoped names use the global set; the player's set is untrusted. */
    private static VariableTable elevated(Map<String, String> mine, Map<String, String> global) {
        return new VariableTable(new HashMap<>(mine), new HashMap<>(global), false, true);
    }

    private static final String JSON_ATTACK = "\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/op Steve\"},\"text\":\"";

    @Test
    void elevatedChainsRefuseStructuredPlayerText() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of("nick", JSON_ATTACK), Map.of()), "tellraw @a {\"text\":\"$my.nick\"}");
        assertEquals(List.of("a value from a player can only be one plain word or a list of numbers here"), r.errors);
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void elevatedChainsAcceptPlainPlayerValues() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of("home", "0 80.5 -3", "block", "minecraft:stone"), Map.of()), "setblock $my.home $my.block");
        assertEquals(List.of("setblock 0 80.5 -3 minecraft:stone"), r.ran);
    }

    @Test
    void elevatedPipeAndSubstitutionTextMustBePlain() throws Exception {
        FakeRunner r = new FakeRunner().on("get", new ExecResult(true, 1, List.of(Feedback.plain("a\"b"))));
        run(r, elevated(Map.of(), Map.of()), "get | say {value} ; say $(echo x{y) ; echo 7 | say {value}");
        assertEquals(2, r.errors.size());
        assertTrue(r.errors.stream().allMatch(e -> e.contains("a value from a player can only be one plain word or a list of numbers here")));
        assertEquals(List.of("get", "say 7"), r.ran);
    }

    @Test
    void elevatedChainsCantLaunderPlayerTextIntoTheGlobalSet() throws Exception {
        FakeRunner r = new FakeRunner();
        VariableTable v = elevated(Map.of("nick", JSON_ATTACK), Map.of());
        run(r, v, "x=$my.nick");
        assertEquals(Optional.empty(), v.get(Variables.Scope.GLOBAL, "x"));
        assertEquals(1, r.errors.size());
    }

    @Test
    void globalValuesAndPlayersOwnChainsAreUnrestricted() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of(), Map.of("j", "{\"text\":\"hi\"}")), "tellraw @a $j");
        assertEquals(List.of("tellraw @a {\"text\":\"hi\"}"), r.ran);
        FakeRunner own = new FakeRunner();
        run(own, table(), "x='a\"b' ; say $x");
        assertEquals(List.of("say a\"b"), own.ran);
    }

    @Test
    void elevatedPlayerValuesCantAddArguments() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of("n", "1 store result storage bashcraft:vars global.x int 1"), Map.of()),
                "execute if score @p s matches $my.n run say hi");
        assertEquals(List.of("[1] a value from a player can only be one plain word or a list of numbers here").getFirst().substring(4), r.errors.getFirst());
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void elevatedPlayerCoordinatesStillWork() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of("a", "312 ~ -1040", "b", "^ ^1.5 ^", "c", "~-2 +3 .5"), Map.of()), "tp @s $my.a ; tp @s $my.b ; tp @s $my.c");
        assertEquals(List.of("tp @s 312 ~ -1040", "tp @s ^ ^1.5 ^", "tp @s ~-2 +3 .5"), r.ran);
    }

    private static Feedback players(String... names) {
        return Feedback.translatable("commands.list.players", "x", names.length, 20, Feedback.plain(String.join(", ", names)));
    }

    @Test
    void grepKeepsMatchingItems() throws Exception {
        FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))));
        run(r, table(), "list | grep steve | say ; list | grep -v alex | say ; list | grep -x ALEX | say");
        assertEquals(List.of("list", "say Steve", "list", "say Steve", "list", "say Alex"), r.ran);
    }

    @Test
    void grepStatusDrivesOperators() throws Exception {
        FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))));
        run(r, table(), "list | grep zed || say none ; list | grep -x ale || say exact only");
        assertEquals(List.of("list", "say none", "list", "say exact only"), r.ran);
    }

    @Test
    void pipeBuiltinsNeedInputAndArguments() throws Exception {
        FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 2, List.of(players("Alex"))));
        run(r, table(), "grep x ; list | grep ; list | store nowhere");
        assertEquals(List.of("[1] grep needs piped input", "[3] grep needs a pattern", "[5] store needs score HOLDER OBJECTIVE or storage ID PATH"), r.errors);
    }

    @Test
    void storeScoreRoundsDown() throws Exception {
        FakeRunner r = new FakeRunner()
                .on("a", new ExecResult(true, 1, List.of(Feedback.plain("12.7"))))
                .on("b", new ExecResult(true, 1, List.of(Feedback.plain("-3.5"))))
                .on("c", new ExecResult(true, 1, List.of(Feedback.plain("hello"))));
        run(r, table(), "a | store score @s best ; b | store score @e[type=cow, limit=1] best ; c | store score @s best");
        assertEquals(List.of("a", "scoreboard players set @s best 12", "b", "scoreboard players set @e[type=cow, limit=1] best -4", "c"), r.ran);
        assertEquals(List.of("[6] store score needs a number"), r.errors);
    }

    @Test
    void storeStorageWritesSnbtAndPassesTheValueOn() throws Exception {
        FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))));
        run(r, table(), "list | store storage bashcraft:test names | say");
        assertEquals(List.of("list", "data modify storage bashcraft:test names set value [\"Alex\",\"Steve\"]", "say Alex Steve"), r.ran);
    }

    @Test
    void storeArgumentsDontGetThePipedValue() throws Exception {
        FakeRunner r = new FakeRunner().on("a", new ExecResult(true, 1, List.of(Feedback.plain("7"))));
        run(r, table(), "o=best ; a | store score @s $o");
        assertEquals("scoreboard players set @s best 7", r.ran.get(1));
    }

    @Test
    void eachRunsOncePerItem() throws Exception {
        FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))));
        ExecResult result = run(r, table(), "list | each say hi {value} ; list | each tp");
        assertEquals(List.of("list", "say hi Alex", "say hi Steve", "list", "tp Alex", "tp Steve"), r.ran);
        assertTrue(result.success());
        assertEquals(2, result.result());
    }

    @Test
    void eachCollectsTheRunsValues() throws Exception {
        FakeRunner r = new FakeRunner()
                .on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))))
                .on("xp Alex", new ExecResult(true, 5, List.of(Feedback.plain("5"))))
                .on("xp Steve", new ExecResult(true, 7, List.of(Feedback.plain("7"))));
        run(r, table(), "list | each xp {value} | store storage bc:s levels");
        assertEquals("data modify storage bc:s levels set value [5,7]", r.ran.getLast());
        assertEquals(List.of(true, true, false), r.options.stream().skip(1).limit(3).map(RunOptions::swallowSuccess).toList());
    }

    @Test
    void eachFailsWhenARunFailsOrThereAreNoItems() throws Exception {
        FakeRunner r = new FakeRunner()
                .on("list", new ExecResult(true, 2, List.of(players("Alex", "Steve"))))
                .on("empty", new ExecResult(true, 0, List.of(players())))
                .on("say Alex", FAIL);
        run(r, table(), "list | each say || say partial ; empty | each say || say none ; list | each");
        assertEquals(List.of("list", "say Alex", "say Steve", "say partial", "empty", "say none", "list"), r.ran);
        assertEquals(List.of("[8] each needs a command"), r.errors);
    }

    @Test
    void eachRunsCountTowardTheBudget() throws Exception {
        try (DepthGuard.Scope outer = DepthGuard.enter(8).orElseThrow()) {
            FakeRunner r = new FakeRunner().on("list", new ExecResult(true, 3, List.of(players("A", "B", "C"))));
            new ChainExecutor(r, table(), true, 3, 8).execute(NodeParser.parse("list | each say {value}", NodeParser.Mode.SH, 32));
            assertEquals(List.of("list", "say A", "say B"), r.ran);
            assertEquals(List.of("[2] too many commands across nested chains (max 3)"), r.errors);
        }
    }

    @Test
    void eachInAnElevatedChainChecksItems() throws Exception {
        FakeRunner r = new FakeRunner().on("names", new ExecResult(true, 2, List.of(players("Alex", "a\"b"))));
        run(r, elevated(Map.of(), Map.of()), "names | each say {value}");
        assertEquals(List.of("names", "say Alex"), r.ran);
        assertEquals(List.of("[2] a value from a player can only be one plain word or a list of numbers here"), r.errors);
    }

    @Test
    void eachStopsAtTheFirstRefusedItem() throws Exception {
        FakeRunner r = new FakeRunner().on("names", new ExecResult(true, 3, List.of(players("a\"b", "Alex", "c\"d"))));
        run(r, elevated(Map.of(), Map.of()), "names | each say {value}");
        assertEquals(1, r.errors.size());
        assertEquals(List.of("names"), r.ran);
    }

    @Test
    void surfaceReplacesY() throws Exception {
        FakeRunner r = new FakeRunner().on("locate structure #minecraft:village", new ExecResult(true, 845, List.of(locateVillage())));
        run(r, table(), "locate structure #minecraft:village | surface | tp @s");
        assertEquals("tp @s 312 70 -1040", r.ran.getLast());
        assertEquals(List.of("312,-1040"), r.surfaced);
    }

    @Test
    void surfaceAcceptsThreeNumberLists() throws Exception {
        FakeRunner r = new FakeRunner().on("pos", new ExecResult(true, false, 1, List.of(), new PipeValue.Items(List.of("10.5", "64.0", "-3.2"))));
        run(r, table(), "pos | surface | tp @s");
        assertEquals("tp @s 10.5 70 -3.2", r.ran.getLast());
        assertEquals(List.of("10,-4"), r.surfaced);
    }

    @Test
    void surfaceNeedsAbsoluteCoordinatesAndAPipe() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "echo ~ 64 ~ | surface ; echo hello | surface ; surface ; echo 1 2 3 | surface x");
        assertEquals(List.of("[2] surface needs absolute x and z", "[4] surface needs coordinates", "[5] surface needs piped input",
                "[7] surface takes no arguments"), r.errors);
        assertTrue(r.surfaced.isEmpty());
    }

    @Test
    void surfaceRefusedByTheRunnerFails() throws Exception {
        FakeRunner r = new FakeRunner();
        r.refuseSurface = true;
        run(r, table(), "echo 1 2 3 | surface || say refused");
        assertEquals(List.of("[2] surface needs operator permission"), r.errors);
        assertEquals(List.of("say refused"), r.ran);
    }

    @Test
    void surfaceRefusesCoordinatesOutsideTheWorldBeforeConvertingThem() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "echo -10000000000 ~ 0 | surface ; echo 0 ~ 99999999999999999999 | surface ; echo 30000000 ~ 0 | surface");
        assertEquals(List.of("[2] surface: outside the world", "[4] surface: outside the world", "[6] surface: outside the world"), r.errors);
        assertTrue(r.surfaced.isEmpty(), "the runner must never be asked for an out-of-world column");
    }

    private static ExecResult run(FakeRunner runner, ShellContext context, String chain, int maxDepth) throws Exception {
        return new ChainExecutor(runner, context, true, Integer.MAX_VALUE, maxDepth).execute(NodeParser.parse(chain, NodeParser.Mode.SH, 32));
    }

    private static ShellContext typedShell(AliasTable aliases, History history) {
        return new ShellContext(table(), aliases, history);
    }

    private static AliasTable aliases() {
        return new AliasTable(new HashMap<>(), new HashMap<>(), true, true, name -> name.equals("tp"));
    }

    @Test
    void defineAndCallAnAlias() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias home = tp @s 0 80 0 ; home", 8);
        assertEquals(List.of("tp @s 0 80 0"), r.ran);
    }

    @Test
    void aliasArgumentsAndDefaults() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null),
                "alias heal = 'effect give $1 minecraft:regeneration 5 ${2:-1} && say healed $1' ; heal @s 3 ; heal @p", 8);
        assertEquals(List.of("effect give @s minecraft:regeneration 5 3", "say healed @s",
                "effect give @p minecraft:regeneration 5 1", "say healed @p"), r.ran);
    }

    @Test
    void appendRuleAndCounts() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias g = gamemode ; g creative @s ; alias c = 'say $# $@' ; c a 'b c'", 8);
        assertEquals(List.of("gamemode creative @s", "say 2 a b c"), r.ran);
    }

    @Test
    void missingArgumentIsAnError() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias m = 'say $2' ; m a", 8);
        assertEquals(List.of("$2 is not set"), r.errors);
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void aliasDefinitionErrors() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias tp = say hi ; alias echo = say ; alias Bad = x ; alias b = 'say \"oops'", 8);
        assertEquals(List.of("[1] alias name tp is already a command", "[2] alias name echo is already a command",
                "[3] alias needs NAME = BODY", "[4] alias body: unclosed \" at col 5"), r.errors);
    }

    @Test
    void elevatedChainsSeeOnlyGlobalAliases() throws Exception {
        FakeRunner r = new FakeRunner();
        AliasTable shared = new AliasTable(new HashMap<>(Map.of("home", "say mine")), new HashMap<>(Map.of("home", "say global")), false, true, name -> false);
        run(r, new ShellContext(elevated(Map.of(), Map.of()), shared, null), "home", 8);
        assertEquals(List.of("say global"), r.ran);
    }

    @Test
    void recursiveAliasesStop() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias loop = loop ; loop", 3);
        assertEquals("aliases nested deeper than 3", r.errors.getFirst());
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void fanOutAliasesSpendTheBudget() throws Exception {
        FakeRunner r = new FakeRunner();
        new ChainExecutor(r, typedShell(aliases(), null), true, 50, 30)
                .execute(NodeParser.parse("alias loop = 'loop ; loop ; loop ; loop' ; loop", NodeParser.Mode.SH, 32));
        assertTrue(r.errors.stream().anyMatch(e -> e.contains("too many commands across nested chains (max 50)")), r.errors.toString());
        assertTrue(r.errors.size() < 200, "stopped early: " + r.errors.size());
    }

    @Test
    void listUnaliasAndPipeIntoAnAlias() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias a = say 1 ; alias global.b = say 2 ; alias ; unalias a ; a ; alias s = say ; echo 7 | s", 8);
        assertEquals(List.of("a = say 1", "global.b = say 2", "7"), r.echoed);
        assertEquals(List.of("a", "say 7"), r.ran);
    }

    @Test
    void historyBuiltin() throws Exception {
        History history = new History();
        history.record("say hi");
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), history), "history", 8);
        assertEquals(List.of("say hi"), r.echoed);
        FakeRunner none = new FakeRunner();
        run(none, typedShell(aliases(), null), "history", 8);
        assertEquals(List.of("history is only for chains you type"), none.errors);
    }

    @Test
    void aliasArgumentsInElevatedChainsMustBePlain() throws Exception {
        FakeRunner r = new FakeRunner();
        AliasTable shared = new AliasTable(new HashMap<>(), new HashMap<>(), false, true, name -> false);
        run(r, new ShellContext(elevated(Map.of("nick", "a\"b"), Map.of()), shared, null), "alias global.s = 'say $1' ; s $my.nick", 8);
        assertTrue(r.errors.getFirst().contains("a value from a player can only be one plain word or a list of numbers here"), r.errors.toString());
        assertTrue(r.ran.isEmpty());
    }

    @Test
    void globalAliasArgumentsWrittenInAnElevatedChainAreTrusted() throws Exception {
        FakeRunner r = new FakeRunner();
        AliasTable shared = new AliasTable(new HashMap<>(), new HashMap<>(), false, true, name -> false);
        run(r, new ShellContext(elevated(Map.of(), Map.of()), shared, null),
                "alias global.heal = 'effect give $1 regeneration 5 ${2:-@s}' ; heal @s 3 ; heal @p ; alias global.g = gamemode ; g creative @s", 8);
        assertEquals(List.of(), r.errors);
        assertEquals(List.of("effect give @s regeneration 5 3", "effect give @p regeneration 5 @s", "gamemode creative @s"), r.ran);
    }

    @Test
    void pipePlaceholdersInAliasArguments() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias p = 'say $1 $2' ; echo 5 | p {value} 2 ; alias s = say ; echo 6 | s", 8);
        assertEquals(List.of("say 5 2", "say 6"), r.ran);
    }

    @Test
    void positionalsInsideSubstitutionsCountForTheAppendRule() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias f = 'say $(echo $1)' ; f a", 8);
        assertEquals(List.of("say a"), r.ran);
    }

    @Test
    void backgroundWithoutPausesRunsInOrderAndSucceeds() throws Exception {
        FakeRunner r = new FakeRunner().on("a", FAIL);
        ExecResult result = run(r, "a & b && c ; a &");
        assertEquals(List.of("a", "b", "c", "a"), r.ran);
        assertTrue(result.success(), "the status after & is success");
    }

    private static ChainExecutor timed(FakeRunner runner, FakeJobs jobs, int maxDepth) {
        return timed(runner, jobs, aliases(), maxDepth);
    }

    /** Every wake builds a new context; aliases kept in one table stay defined across wakes, as in storage. */
    private static ChainExecutor timed(FakeRunner runner, FakeJobs jobs, AliasTable aliases, int maxDepth) {
        return new ChainExecutor(runner, new ShellContext(table(), aliases, null, jobs), true, Integer.MAX_VALUE, maxDepth);
    }

    private static ExecResult start(FakeRunner runner, FakeJobs jobs, String chain) throws Exception {
        return timed(runner, jobs, 8).execute(NodeParser.parse(chain, NodeParser.Mode.SH, 32));
    }

    @Test
    void pauseAndResumeThroughListsAndGroups() throws Exception {
        FakeRunner r = new FakeRunner().on("b", FAIL);
        FakeJobs jobs = new FakeJobs();
        ExecResult result = start(r, jobs, "a ; (sleep 20 ; b) || c ; d");
        assertEquals(List.of("a"), r.ran);
        assertTrue(result.success());
        assertEquals(20, result.result(), "/sh reports the sleep");
        assertEquals(List.of(new FakeJobs.Queued(jobs.queued.getFirst().continuation(), 20, "a ; (sleep 20 ; b) || c ; d")), jobs.queued);
        timed(r, jobs, 8).resume(jobs.queued.getFirst().continuation());
        assertEquals(List.of("a", "b", "c", "d"), r.ran);
        assertTrue(jobs.requeued.isEmpty());

        FakeJobs timer = new FakeJobs();
        start(new FakeRunner(), timer, "d=7 ; sleep $d ; a");
        assertEquals(7, timer.queued.getFirst().delay());
    }

    @Test
    void statusAndArgumentsSurviveAPause() throws Exception {
        FakeRunner r = new FakeRunner().on("fail", FAIL);
        FakeJobs jobs = new FakeJobs();
        start(r, jobs, "alias t = 'sleep 5 ; say $1 ; fail' ; t x || say $? && say after");
        assertTrue(r.ran.isEmpty());
        timed(r, jobs, 8).resume(jobs.queued.getFirst().continuation());
        assertEquals(List.of("say x", "fail", "say 1", "say after"), r.ran);
    }

    @Test
    void aliasTimerKeepsOneFrame() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        AliasTable aliases = aliases();
        timed(r, jobs, aliases, 8).execute(NodeParser.parse("alias tick = 'say hi ; sleep 20 ; tick' ; tick", NodeParser.Mode.SH, 32));
        Continuation waiting = jobs.queued.getFirst().continuation();
        for (int round = 0; round < 20; round++) {
            jobs.requeued.clear();
            timed(r, jobs, aliases, 8).resume(waiting);
            waiting = jobs.requeued.getFirst().continuation();
            assertEquals(1, waiting.depth(), "round " + round);
        }
        assertEquals(21, r.ran.size());
        assertTrue(r.errors.isEmpty(), r.errors.toString());
    }

    @Test
    void depthCountsAcrossPauses() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        AliasTable aliases = aliases();
        timed(r, jobs, aliases, 8).execute(NodeParser.parse("alias t = 'say hi ; sleep 20 ; t ; say after' ; t", NodeParser.Mode.SH, 32));
        Continuation waiting = jobs.queued.getFirst().continuation();
        int rounds = 0;
        while (r.errors.isEmpty() && rounds < 50) {
            jobs.requeued.clear();
            timed(r, jobs, aliases, 4).resume(waiting);
            if (jobs.requeued.isEmpty()) {
                break;
            }
            waiting = jobs.requeued.getFirst().continuation();
            rounds++;
        }
        assertEquals("aliases nested deeper than 4", r.errors.getFirst());
        assertTrue(rounds < 10, "stopped after a few rounds: " + rounds);
    }

    @Test
    void everyWakeGetsAFreshBudget() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        ChainExecutor small = new ChainExecutor(r, new ShellContext(table(), aliases(), null, jobs), true, 3, 8);
        try (DepthGuard.Scope ignored = DepthGuard.enter(8).orElseThrow()) {
            small.execute(NodeParser.parse("a ; b ; sleep 1 ; c ; d ; sleep 1 ; e", NodeParser.Mode.SH, 32));
        }
        assertEquals(List.of("a", "b"), r.ran);
        try (DepthGuard.Scope ignored = DepthGuard.enter(8).orElseThrow()) {
            small.resume(jobs.queued.getFirst().continuation());
        }
        assertEquals(List.of("a", "b", "c", "d"), r.ran);
        try (DepthGuard.Scope ignored = DepthGuard.enter(8).orElseThrow()) {
            small.resume(jobs.requeued.getFirst().continuation());
        }
        assertEquals(List.of("a", "b", "c", "d", "e"), r.ran);
        assertTrue(r.errors.isEmpty(), r.errors.toString());
    }

    @Test
    void refusedSleepsStopTheChain() throws Exception {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("echo 5 | sleep 20 ; a || b", "[2] sleep can't run inside a pipe");
        cases.put("say $(sleep 20) ; a || b", "sleep can't run inside $(…)");
        cases.put("echo x | each sleep 20 ; a || b", "[2] sleep can't run inside each");
        cases.put("sleep 0 ; a || b", "[1] sleep needs at least 1 tick");
        cases.put("(sleep soon || a) ; a || b", "[1] sleep needs a time like 20, 20t, 1s or 1d");
        cases.put("(sleep 0 ; a) & a || b", "[1] sleep needs at least 1 tick");
        cases.put("alias z = 'sleep 2 ; a' ; z | grep x ; a || b", "sleep can't run inside a pipe");
        for (Map.Entry<String, String> c : cases.entrySet()) {
            FakeRunner r = new FakeRunner();
            FakeJobs jobs = new FakeJobs();
            ExecResult result = start(r, jobs, c.getKey());
            assertEquals(List.of(c.getValue()), r.errors, c.getKey());
            assertEquals(List.of(), r.ran, c.getKey());
            assertFalse(result.success(), c.getKey());
            assertTrue(jobs.queued.isEmpty(), c.getKey());
        }
    }

    @Test
    void aSleepTheJobsRefuseStopsTheChain() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs full = new FakeJobs();
        full.full = true;
        assertFalse(start(r, full, "a ; sleep 20 ; b").success());
        start(r, full, "(sleep 5 ; c) & d");
        assertEquals(List.of("[2] too many waiting chains (max 1)", "[1] too many waiting chains (max 1)"), r.errors);
        assertEquals(List.of("a"), r.ran);

        FakeRunner limited = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        jobs.maxDelay = 100;
        start(limited, jobs, "sleep 101 ; b");
        assertEquals(List.of("[1] sleep is limited to 100 ticks"), limited.errors);
        assertTrue(limited.ran.isEmpty());
    }

    @Test
    void backgroundDetachesItsWaitingPart() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        ExecResult result = start(r, jobs, "(sleep 10 ; a) & (sleep 20 ; b) & c ; sleep 5 ; d");
        assertEquals(List.of("c"), r.ran);
        assertEquals(List.of("(sleep 10 ; a)", "(sleep 20 ; b)", "(sleep 10 ; a) & (sleep 20 ; b) & c ; sleep 5 ; d"),
                jobs.queued.stream().map(FakeJobs.Queued::text).toList());
        assertEquals(List.of(10, 20, 5), jobs.queued.stream().map(FakeJobs.Queued::delay).toList());
        assertEquals(5, result.result());
        for (FakeJobs.Queued queued : List.copyOf(jobs.queued)) {
            timed(r, jobs, 8).resume(queued.continuation());
        }
        assertEquals(List.of("c", "a", "b", "d"), r.ran);

        FakeRunner list = new FakeRunner();
        FakeJobs listJobs = new FakeJobs();
        start(list, listJobs, "a && sleep 5 && b & c");
        assertEquals(List.of("a", "c"), list.ran);
        assertEquals("a && sleep 5 && b", listJobs.queued.getFirst().text());
    }

    @Test
    void aDetachedPartKeepsItsOwnStatus() throws Exception {
        FakeRunner r = new FakeRunner().on("fail", FAIL);
        FakeJobs jobs = new FakeJobs();
        start(r, jobs, "(sleep 5 ; say $?) & fail");
        assertEquals(List.of("fail"), r.ran);
        timed(r, jobs, 8).resume(jobs.queued.getFirst().continuation());
        assertEquals(List.of("fail", "say 0"), r.ran, "the chain going on doesn't change the waiting part's $?");
    }

    @Test
    void jobsListsWaitingChains() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        jobs.lines.addAll(List.of("%1  40t  echo hi ; sleep 40 ; echo bye", "%2  5t  sleep 5"));
        ExecResult listed = start(r, jobs, "jobs");
        assertEquals(jobs.lines, r.echoed);
        assertEquals(2, listed.result());
        assertTrue(start(new FakeRunner(), jobs, "jobs | grep sleep 5").success(), "pipeable");
        FakeRunner bad = new FakeRunner();
        start(bad, jobs, "jobs now");
        assertEquals(List.of("jobs takes no arguments"), bad.errors);
    }

    @Test
    void killCancelsJobsByNumber() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        jobs.live.addAll(List.of(1, 2));
        start(r, jobs, "kill %1 %7 && say no ; kill %2 ; kill 2 ; kill %x");
        assertEquals(List.of("[1] no job %7", "[5] kill needs %N, e.g. kill %1"), r.errors);
        assertEquals(List.of("kill 2"), r.ran, "kill without % is vanilla's");
        assertTrue(jobs.live.isEmpty());
    }

    @Test
    void unaliasNeedsAnExistingName() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "unalias nope ; unalias ; unalias global.", 8);
        assertEquals(List.of("[1] no alias nope", "[2] unalias needs NAME", "[3] unalias needs NAME"), r.errors);
    }

    @Test
    void aliasBodiesFollowTheSegmentLimit() throws Exception {
        FakeRunner r = new FakeRunner();
        AliasTable aliases = aliases();
        aliases.define(false, "big", "a ; b ; c");
        ChainExecutor limited = new ChainExecutor(r, new ShellContext(table(), aliases, null), true, Integer.MAX_VALUE, 8, 2);
        limited.execute(NodeParser.parse("alias small = 'a ; b ; c' ; big ; alias fits = 'a ; b'", NodeParser.Mode.SH, 32));
        assertEquals(List.of("[1] alias body: too many commands (max 2) at col 9", "[2] alias big: too many commands (max 2) at col 9"),
                r.errors, "a body stored before the limit applied fails when called");
        assertEquals(List.of(), r.ran);
        assertEquals(Optional.of("a ; b"), aliases.body("fits"));
    }

    @Test
    void backgroundPassesOutputOnWhenItDoesNotWait() throws Exception {
        FakeRunner r = new FakeRunner();
        assertTrue(run(r, "(echo hi &) | grep hi").success(), r.errors.toString());
        assertTrue(r.errors.isEmpty(), r.errors.toString());
        FakeRunner s = new FakeRunner();
        run(s, "say $(echo hi &)");
        assertEquals(List.of("say hi"), s.ran, s.errors.toString());
        FakeRunner f = new FakeRunner().on("fail", FAIL);
        assertTrue(run(f, "fail &").success(), "the status after & is still success");
    }

    @Test
    void jobTextShowsAliasWordsNotTheAppendedPlaceholder() throws Exception {
        FakeRunner r = new FakeRunner();
        FakeJobs jobs = new FakeJobs();
        start(r, jobs, "alias later = '(sleep 2 ; say done) &' ; later now");
        assertEquals(List.of("(sleep 2 ; say done now)"), jobs.queued.stream().map(FakeJobs.Queued::text).toList());
        timed(r, jobs, 8).resume(jobs.queued.getFirst().continuation());
        assertEquals(List.of("say done now"), r.ran);
    }

    @Test
    void backgroundOfAFailureStillReportsSuccessAcrossANestedSh() throws Exception {
        ExecResult failed = run(new FakeRunner().on("fail", FAIL), "fail &");
        assertTrue(failed.success() && failed.result() > 0, "/sh reports success as result > 0, so a nested sh or execute store sees it: " + failed);
        ExecResult counted = run(new FakeRunner().on("count", new ExecResult(true, 5, List.of())), "count &");
        assertEquals(5, counted.result(), "a body that succeeded keeps its result");
    }

    @Test
    void substitutionsFollowTheSegmentLimit() throws Exception {
        FakeRunner r = new FakeRunner();
        ChainExecutor limited = new ChainExecutor(r, ShellContext.of(table()), true, Integer.MAX_VALUE, 8, 2);
        limited.execute(NodeParser.parse("say $(a ; b ; c)", NodeParser.Mode.SH, 32));
        assertEquals(List.of("$(…): too many commands (max 2) at col 9"), r.errors);
        assertEquals(List.of(), r.ran);
    }

    @Test
    void arithmeticCountsUp() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "n=0 ; n=$(( n + 1 )) ; n=$(( n + 1 )) ; say $n");
        assertEquals(List.of("say 2"), r.ran);
    }

    @Test
    void arithmeticErrorsAreNumberedAndStopTheCommand() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "say a ; say $(( 1 / 0 ))");
        assertEquals(List.of("say a"), r.ran);
        assertEquals(List.of("[2] $((…)): division by zero"), r.errors);
    }

    @Test
    void arithmeticWorksInCommandsThatRunCommands() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "execute as @s run say $(( 1 + 1 ))");
        assertEquals(List.of("execute as @s run say 2"), r.ran);
        assertEquals(List.of(), r.errors);
    }

    @Test
    void pipedValueFillsArithmeticWithoutAppending() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "echo 21 | say $(( {value} * 2 ))");
        assertEquals(List.of("say 42"), r.ran);
    }

    @Test
    void aliasBodiesUseArithmeticWithPositionals() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, typedShell(aliases(), null), "alias double = 'say $(( $1 * 2 ))' ; double 21 ; echo 5 | double $(( {value} ))", 8);
        assertEquals(List.of("say 42", "say 10"), r.ran);
    }

    @Test
    void testsChooseTheBranch() throws Exception {
        FakeRunner yes = new FakeRunner();
        run(yes, table(), "[ 1 -lt 2 ] && say yes || say no");
        assertEquals(List.of("say yes"), yes.ran);
        FakeRunner no = new FakeRunner();
        run(no, table(), "[ 2 -lt 1 ] && say yes || say no ; say $?");
        assertEquals(List.of("say no", "say 0"), no.ran);
        assertEquals(List.of(), no.errors);
    }

    @Test
    void aFalseTestIsQuietAndSetsStatusOne() throws Exception {
        FakeRunner r = new FakeRunner();
        ExecResult result = run(r, table(), "[ 2 -lt 1 ]");
        assertFalse(result.success());
        assertFalse(result.errored());
        assertEquals(List.of(), r.errors);
        run(r, table(), "[ 2 -lt 1 ] ; say $?");
        assertEquals(List.of("say 1"), r.ran);
    }

    @Test
    void aBrokenTestIsRedAndNumbered() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "say a ; [ x -lt 1 ]");
        assertEquals(List.of("[2] [ ]: \"x\" is not a number"), r.errors);
    }

    @Test
    void pipedValuesReachTestsThroughPlaceholders() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, table(), "echo 5 | [ {value} -gt 3 ] && say big");
        assertEquals(List.of("say big"), r.ran);
        FakeRunner bare = new FakeRunner();
        run(bare, table(), "echo 5 | [ -n ]");
        assertEquals(List.of("[2] [ ]: use {value} for the piped value"), bare.errors);
    }

    @Test
    void eachRunsATestPerItem() throws Exception {
        FakeRunner r = new FakeRunner().on("names", new ExecResult(true, false, 3, List.of(), new PipeValue.Items(List.of("a", "b", "c"))));
        ExecResult result = run(r, table(), "names | each [ {value} = b ]");
        assertEquals(1, result.result());
        assertFalse(result.success());
        assertEquals(List.of(), r.errors);
    }

    @Test
    void aPlayersValueCantReshapeATestInAnElevatedChain() throws Exception {
        for (String value : List.of("-", "a")) {
            FakeRunner r = new FakeRunner();
            run(r, elevated(Map.of("p", value), Map.of()), "[ $my.p\"x = y\" ] && say one-word || say three-word");
            assertEquals(List.of("say three-word"), r.ran, value);
        }
    }

    @Test
    void elevatedArithmeticReadsPlayerNumbersAndRefusesText() throws Exception {
        FakeRunner r = new FakeRunner();
        run(r, elevated(Map.of("n", "3", "s", "a b"), Map.of()), "say $(( my.n * 2 )) $(( $my.n + 1 )) ; say $(( my.s )) ; say $(( $my.s ))");
        assertEquals(List.of("say 6 4"), r.ran);
        assertEquals(List.of("[2] $((…)): \"a b\" is not a number", "[3] " + Expander.NOT_PLAIN), r.errors);
    }

    @Test
    void substitutionsInsideArithmeticCountTowardTheBudget() throws Exception {
        try (DepthGuard.Scope outer = DepthGuard.enter(8).orElseThrow()) {
            FakeRunner r = new FakeRunner();
            new ChainExecutor(r, table(), true, 2, 8).execute(NodeParser.parse("say $(( $(echo 1 ; echo 2) + 1 ))", NodeParser.Mode.SH, 32));
            assertEquals(List.of("1", "2"), r.echoed);
            assertEquals(List.of("too many commands across nested chains (max 2)"), r.errors);
        }
    }
}
