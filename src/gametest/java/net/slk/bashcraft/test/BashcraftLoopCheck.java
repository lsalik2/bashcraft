package net.slk.bashcraft.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.slk.bashcraft.mc.ServerJobs;

import static net.slk.bashcraft.test.Checks.check;

/** if, for, while and until end to end (spec D2). */
@SuppressWarnings("UnstableApiUsage")
public class BashcraftLoopCheck implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        ChatLog.start();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            TestServerContext server = singleplayer.getServer();
            server.runCommand("fill 0 120 30 30 120 34 minecraft:air");
            server.runCommand("scoreboard objectives add bc dummy");

            server.runCommand("sh for x in {1..3} 5 ; do setblock $x 120 30 minecraft:stone ; done");
            check(stone(server, 1, 30) && stone(server, 2, 30) && stone(server, 3, 30) && !stone(server, 4, 30) && stone(server, 5, 30),
                    "for places a block per word");
            server.runCommand("sh for p in $(list) ; do scoreboard players set $p bc 7 ; done");
            server.runCommand("execute if score @p bc matches 7 run setblock 6 120 30 minecraft:stone");
            check(stone(server, 6, 30), "for runs over the players /list gives");
            server.runCommand("sh n=0 ; while [ $n -lt 3 ] ; do n=$(( n + 1 )) ; setblock $n 120 31 minecraft:stone ; done");
            check(stone(server, 1, 31) && stone(server, 3, 31) && !stone(server, 4, 31), "while runs until its test is false");

            // Typed by the test player, whose chat shows what the tests say.
            server.runOnServer(s -> s.getPlayerList().op(s.getPlayerList().getPlayers().getFirst().nameAndId()));
            context.waitTicks(5);
            ChatLog.clear();
            type(context, "sh if execute if block 1 120 30 minecraft:stone ; then setblock 1 120 32 minecraft:stone ; else setblock 2 120 32 minecraft:stone ; fi");
            type(context, "sh if execute if block 1 120 30 minecraft:dirt ; then setblock 3 120 32 minecraft:stone ; else setblock 4 120 32 minecraft:stone ; fi");
            check(stone(server, 1, 32) && !stone(server, 2, 32) && !stone(server, 3, 32) && stone(server, 4, 32), "if acts on /execute if");
            check(ChatLog.red().isEmpty(), "a false /execute if in a test shows no error: " + ChatLog.red());
            check(ChatLog.texts().stream().noneMatch(text -> text.contains("Test passed")), "nor does a true one say so: " + ChatLog.texts());
            type(context, "sh execute if block 1 120 30 minecraft:dirt || echo no");
            check(!ChatLog.red().isEmpty(), "outside a test it still says Test failed");

            // A typo in until's test ends the loop instead of repeating it up to the command limit.
            ChatLog.clear();
            type(context, "sh until excute if block 1 120 30 minecraft:dirt ; do setblock 5 120 32 minecraft:stone ; done");
            check(!stone(server, 5, 32) && !ChatLog.red().isEmpty(), "a test Minecraft can't read ends the loop");

            server.runCommand("execute as @p run sh my.k=if");
            server.runCommand("execute as @p run sh sh $my.k \\; setblock 6 120 32 minecraft:stone");
            check(stone(server, 6, 32), "a player's value can't act as a word in an inner chain");

            server.runCommand("sh for x in {10..12} ; do setblock $x 120 30 minecraft:stone ; sleep 10 ; done ; setblock 13 120 30 minecraft:stone");
            check(stone(server, 10, 30) && !stone(server, 11, 30), "a loop pauses at sleep");
            context.waitTicks(12);
            check(stone(server, 11, 30) && !stone(server, 12, 30), "and does one pass per wake");
            context.waitTicks(25);
            check(stone(server, 12, 30) && stone(server, 13, 30), "then the chain goes on after it");

            server.runCommand("sh until execute if block 20 120 30 minecraft:stone ; do sleep 5 ; done ; setblock 21 120 30 minecraft:stone");
            context.waitTicks(20);
            check(!stone(server, 21, 30) && server.computeOnServer(s -> ServerJobs.waiting()) == 1, "until keeps waiting as one job");
            server.runCommand("setblock 20 120 30 minecraft:stone");
            context.waitTicks(10);
            check(stone(server, 21, 30) && server.computeOnServer(s -> ServerJobs.waiting()) == 0, "and goes on once its test passes");

            server.runCommand("sh while [ 1 ] ; do scoreboard players add loops bc 1 ; sleep 1 ; done");
            context.waitTicks(10);
            server.runCommand("sh kill %1");
            check(server.computeOnServer(s -> ServerJobs.waiting()) == 0, "kill ends an endless loop");

            server.runCommand("sh while [ 1 ] ; do scoreboard players add spin bc 1 ; done");
            server.runCommand("execute if score spin bc matches 100..200 run setblock 22 120 30 minecraft:stone");
            check(stone(server, 22, 30), "a loop that never waits ends at the command limit");
        }
    }

    private static void type(ClientGameTestContext context, String command) {
        context.runOnClient(client -> client.getConnection().sendCommand(command));
        context.waitTicks(5);
    }

    private static boolean stone(TestServerContext server, int x, int z) {
        return server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(x, 120, z)).is(Blocks.STONE));
    }
}
