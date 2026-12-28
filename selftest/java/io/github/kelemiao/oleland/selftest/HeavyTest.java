package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.FrameClock;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Scenario "heavy": the sandbox is entered in a world full of entities, the way a busy server's world
 * is. The real world has thousands of entities loaded around the player; the sandbox is to take them
 * in without the screen stopping between frames for long.
 *
 * <p>The test player must be an operator on the test server: the entities are summoned by its own
 * commands. Nothing of the launcher's markers is wanted; like {@code release} and {@code chat} this
 * joins the server itself.
 */
final class HeavyTest implements Stage {
    /** Ticks before the game is asked to connect: mods open screens and reload resources of their own first. */
    private static final int GAME_READY_TICKS = 40;
    /** Ticks after joining before the entity count is taken. */
    private static final int JOIN_SETTLE_TICKS = 5;
    /** Ticks the chunks are waited to stop arriving in number. */
    private static final int CHUNKS_QUIET_TICKS = 60;
    /** Ticks the world is waited to have no entity but the player before the entities are summoned. */
    private static final int ALONE_TICKS = 5;
    /** Commands sent per tick: what a player with a key macro would send. */
    private static final int SUMMON_PER_TICK = 24;
    /** How many entities are summoned. */
    private static final int ENTITIES = 3800;
    /** Ticks the entities are waited to come. */
    private static final int COME_TICKS = 600;
    /** Ticks the entities are let stand before the key is pressed. */
    private static final int SETTLE_TICKS = 20;
    /** Ticks the sandbox is waited to take charge. */
    private static final int ENTER_WAIT_TICKS = 200;
    /** Ticks after the sandbox took charge before the frames around entering are read. */
    private static final int AFTER_ENTER_TICKS = 40;
    /** Ticks the screen may not go without a new frame. */
    private static final long FRAME_LIMIT_MILLIS = 100L;
    /** Ticks the sandbox is waited to be left. */
    private static final int LEAVE_WAIT_TICKS = 200;
    /** Ticks after leaving before the frames around leaving are read. */
    private static final int AFTER_LEAVE_TICKS = 20;

    private enum Part {
        JOIN, WORLD, SETTLE, CLEAR, FILL, COME, ENTER, IN, LEAVING, AFTER, CANCEL_READY, CANCEL_ENTER, CANCEL_RETURN, CANCEL_VERIFY
    }

    private Part part = Part.JOIN;
    private int ticks;
    private String address = "";
    /** The commands that summon the crowd, and how many have been sent. */
    private final List<String> commands = new ArrayList<>();
    private int sent;
    /** How many entities the world had before the crowd was summoned. */
    private int before;
    private int loadedChunks = -1;
    private int chunksQuiet;
    private int aloneTicks;
    private long pauseEntering;
    private long pauseLeaving;
    private long chargeMillis;
    private boolean sandboxCountAsked;
    private volatile int sandboxEntities = -1;
    private BlockPos cancelMarker;
    private final String cancelConfirmation="OLELAND-HEAVY-CANCEL-REMOTE-UNCHANGED";

    @Override
    public String name() {
        return "heavy/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 240_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case JOIN -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null && ticks >= GAME_READY_TICKS) {
                    address = run.address();
                    run.note("joining " + address + " to fill the world with entities");
                    ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                            new ServerData("Oleland heavy test", address, ServerData.Type.OTHER), false, null);
                    go(Part.WORLD);
                }
            }
            case WORLD -> {
                if (mc.player != null && mc.level != null) {
                    go(Part.SETTLE);
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case SETTLE -> {
                int loaded = mc.level.getChunkSource().getLoadedChunksCount();
                chunksQuiet = loaded == loadedChunks ? chunksQuiet + 1 : 0;
                loadedChunks = loaded;
                if (chunksQuiet >= CHUNKS_QUIET_TICKS) {
                    run.note("the world arrived with " + loaded + " chunks loaded");
                    go(Part.CLEAR);
                }
            }
            case CLEAR -> {
                int others = others(mc);
                if (others == 0) {
                    aloneTicks++;
                } else {
                    aloneTicks = 0;
                    if (ticks % 10 == 0) {
                        String clear = "kill @e[type=!minecraft:player]";
                        mc.getConnection().sendCommand(clear);
                        mc.getConnection().sendCommand(clear);
                    }
                }
                if (aloneTicks >= ALONE_TICKS) {
                    before = others(mc);
                    makeCommands(mc);
                    run.note("summoning " + ENTITIES + " entities round the player with " + commands.size() + " commands");
                    go(Part.FILL);
                }
            }
            case FILL -> {
                int end = Math.min(sent + SUMMON_PER_TICK, commands.size());
                while (sent < end) {
                    mc.getConnection().sendCommand(commands.get(sent++));
                }
                if (sent >= commands.size()) {
                    go(Part.COME);
                }
            }
            case COME -> {
                int now = others(mc);
                if (now >= before + ENTITIES) {
                    run.note("the screen has " + now + " entities");
                    go(Part.ENTER);
                } else if (ticks > COME_TICKS) {
                    run.check("entities-arrive", false, "the screen has " + now + " of " + (before + ENTITIES) + " entities");
                }
            }
            case ENTER -> {
                if (ticks == 1) {
                    pauseLeaving = 0L;
                    chargeMillis = 0L;
                    pauseEntering = 0L;
                }
                if(ticks==1)FrameClock.mark();
                if (ticks < SETTLE_TICKS) {
                    return this;
                }
                if (ticks == SETTLE_TICKS) {
                    run.note("idle 3800-entity control longest frame "+FrameClock.longestPauseMillis()+" ms before key");
                    FrameClock.mark();
                }
                if (ticks == SETTLE_TICKS) {
                    boolean opened = SandboxManager.enter();
                    if (!opened && SandboxSession.lastFailure() != null) {
                        run.check("the-sandbox-is-being-made", false, "the sandbox could not be entered: " + SandboxSession.lastFailure());
                    }
                }
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    chargeMillis = open.inChargeAfterMillis();
                    run.check("in-the-sandbox", true, "the sandbox is in charge " + chargeMillis + " ms after the key; the screen holds " + others(mc) + " entities");
                    go(Part.IN);
                } else if (ticks > SETTLE_TICKS + ENTER_WAIT_TICKS) {
                    run.check("in-the-sandbox", false, "the sandbox did not take over " + ticks + " ticks after it was asked for: current=" + open
                            + ", active=" + SandboxSession.isActive() + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case IN -> {
                if (!sandboxCountAsked && ticks >= AFTER_ENTER_TICKS - 5) {
                    sandboxCountAsked = true;
                    SandboxSession openForCount = SandboxSession.current();
                    if (openForCount != null) {
                        openForCount.server().execute(() -> {
                            int count = 0;
                            for (Entity entity : openForCount.server().sandboxLevel().getAllEntities()) {
                                if (!(entity instanceof Player)) {
                                    count++;
                                }
                            }
                            sandboxEntities = count;
                        });
                    }
                }
                if (ticks >= AFTER_ENTER_TICKS && sandboxEntities >= 0) {
                    pauseEntering = FrameClock.longestPauseMillis();
                    var entered=SandboxSession.current();
                    if(entered!=null)run.note("longest entry frame ended "+(FrameClock.longestPauseEndedNanos()-entered.openedNanos())/1_000_000L+" ms after key");
                    int onScreen = others(mc);
                    run.check("all-entities-in-sandbox", sandboxEntities == onScreen,
                            "the screen has " + onScreen + " entities and the sandbox server has " + sandboxEntities);
                    run.note("heavy entry: in charge " + chargeMillis + " ms after the key, longest pause " + pauseEntering
                            + " ms, " + onScreen + " entities");
                    FrameClock.mark();
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    go(Part.AFTER);
                } else if (ticks > LEAVE_WAIT_TICKS) {
                    run.check("back-in-the-real-world", false, "still not back " + ticks + " ticks after leaving was asked for: state="
                            + SandboxManager.state() + ", sandbox=" + SandboxSession.current());
                }
            }
            case AFTER -> {
                if (ticks >= AFTER_LEAVE_TICKS) {
                    pauseLeaving = FrameClock.longestPauseMillis();
                    run.note("heavy exit: longest pause " + pauseLeaving + " ms");
                    cancelMarker=mc.player.blockPosition().above(6);
                    run.check("bulk-cancel-marker-original",mc.level.getBlockState(cancelMarker).isAir(),"real marker at "+cancelMarker);
                    go(Part.CANCEL_READY);
                }
            }
            case CANCEL_READY -> {
                if(SandboxSession.parked()!=null&&SandboxSession.parked().isReady()){
                    run.check("bulk-cancel-open",SandboxManager.enter(),"warm entry requested");
                    go(Part.CANCEL_ENTER);
                }else if(ticks>ENTER_WAIT_TICKS)run.check("bulk-cancel-ready",false,"sandbox never became ready");
            }
            case CANCEL_ENTER -> {
                var opening=SandboxSession.current();
                if(opening!=null&&opening.inCharge()&&!opening.entryReady()){
                    mc.player.connection.sendCommand("setblock "+cancelCoords()+" minecraft:diamond_block");
                    run.check("bulk-command-held",opening.pendingInitialInputs()>0,
                            "queued inputs="+opening.pendingInitialInputs());
                    SandboxManager.requestReturn();
                    go(Part.CANCEL_RETURN);
                }else if(opening!=null&&opening.entryReady()||ticks>ENTER_WAIT_TICKS)
                    run.check("bulk-cancel-window",false,"did not observe ordered playback in progress");
            }
            case CANCEL_RETURN -> {
                if(SandboxManager.state()==SandboxManager.State.IDLE&&SandboxSession.current()==null){
                    // Ask the actual original server after our held command was cancelled,
                    // not only the player's restored screen.
                    mc.player.connection.sendCommand("execute if block "+cancelCoords()+" minecraft:air run tellraw @s {\"text\":\""+cancelConfirmation+"\"}");
                    go(Part.CANCEL_VERIFY);
                }else if(ticks>LEAVE_WAIT_TICKS)run.check("bulk-cancel-return",false,"did not restore remote route");
            }
            case CANCEL_VERIFY -> {
                var chat=((ChatComponentAccessor)(Object)mc.gui.getChat()).oleland$allMessages();
                boolean confirmed=chat.stream().anyMatch(m->m.content().getString().equals(cancelConfirmation));
                if(confirmed||ticks>100){
                    run.check("bulk-cancel-real-world-unchanged",confirmed&&mc.level.getBlockState(cancelMarker).is(Blocks.AIR),
                            "actual remote confirmation="+confirmed+", visible="+mc.level.getBlockState(cancelMarker));
                    run.check("bulk-cancel-real-entities",others(mc)==ENTITIES,"screen has "+others(mc));
                    // Evaluate the unchanged performance gate after independent cancellation
                    // checks; a slow frame must not hide a potentially unsafe return.
                    run.check("no-stutter-when-entering",pauseEntering<=FRAME_LIMIT_MILLIS,
                            "longest entry frame "+pauseEntering+" ms, complete takeover "+chargeMillis+" ms; 3800 entities");
                    run.check("no-stutter-when-leaving",pauseLeaving<=FRAME_LIMIT_MILLIS,
                            "longest exit frame "+pauseLeaving+" ms");
                    return null;
                }
            }
        }
        return this;
    }

    /**
     * Summons the crowd in a grid round the player, in the terms of the game's own entities. Armour
     * stands are invisible and take no room, and they are living entities with synced data, so they are
     * taken into the sandbox as any mob is.
     */
    private void makeCommands(Minecraft mc) {
        commands.clear();
        double px = mc.player.getX();
        double py = Math.floor(mc.player.getY());
        double pz = mc.player.getZ();
        int columns = 76;
        int rows = 52;
        for (int row = 0; row < rows && commands.size() < ENTITIES; row++) {
            for (int column = 0; column < columns && commands.size() < ENTITIES; column++) {
                double x = px + (column - columns / 2) * 1.5 + 0.25;
                double z = pz + (row - rows / 2) * 1.5 + 0.25;
                // Nothing within three blocks of the player, where it would stand in their way.
                if (Math.abs(x - px) < 3.0 && Math.abs(z - pz) < 3.0) {
                    continue;
                }
                commands.add(String.format(Locale.ROOT,
                        "summon minecraft:armor_stand %.2f %.2f %.2f {NoGravity:1b,Silent:1b,Invulnerable:1b,Invisible:1b,NoBasePlate:1b}",
                        x, py, z));
            }
        }
    }

    private String cancelCoords(){return cancelMarker.getX()+" "+cancelMarker.getY()+" "+cancelMarker.getZ();}

    private static int others(Minecraft mc) {
        int count = 0;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity != mc.player) {
                count++;
            }
        }
        return count;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }
}
