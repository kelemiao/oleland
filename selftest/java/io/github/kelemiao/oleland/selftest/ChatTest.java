package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.FilterMask;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.SignedMessageBody;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;

import java.time.Instant;

/**
 * Scenario "chat": the real server goes on talking while the sandbox is in charge, and the first
 * signed chat message after leaving is to be taken as any other.
 *
 * <p>The test server is in offline mode and never sends a signed chat message, so the messages the
 * real server would send are made here and handed to the real listener the way every packet of the
 * real server goes ({@code SandboxSession.dispatch}); no command with an argument is sent to the real
 * server after them, for a client's chat state belongs to the server's by then.
 *
 * <p>The user's popup, 2026-12-16: after leaving the sandbox the client disconnected itself from the
 * real server with {@code multiplayer.disconnect.bad_chat_index}, "Detected a missed or reordered chat
 * message from the server": the real listener's count of chat messages had stood still while the
 * messages of the real server were left out of the sandbox's screen, and the first message after
 * leaving came with an index it had never counted up to.
 */
final class ChatTest implements SelfTestRun.Stage {
    /** Ticks before the game is asked to connect: mods open screens and reload resources of their own first. */
    private static final int GAME_READY_TICKS = 40;
    /** Ticks after joining before the player list is taken to have arrived. */
    private static final int JOIN_SETTLE_TICKS = 5;
    /** Ticks the sandbox made ready is waited for. */
    private static final int READY_WAIT_TICKS = 400;
    /** Ticks the sandbox asked for is waited to take over. */
    private static final int ENTER_WAIT_TICKS = 200;
    /** Ticks a message is waited to have shown, or not to have shown. */
    private static final int SETTLE_TICKS = 5;
    /** Ticks leaving the sandbox is waited for. */
    private static final int LEAVE_WAIT_TICKS = 200;

    private enum Part {
        JOIN, WORLD, READY, ENTER, IN, LEAVING, AFTER
    }

    private Part part = Part.JOIN;
    private int ticks;
    private String address = "";
    /** The index the next signed chat message made to come from the real server is to have. */
    private int nextIndex;
    private ClientPacketListener realListener;
    private ClientLevel realLevel;
    private String wordInSandbox = "";
    private int chatInSandbox;

    @Override
    public String name() {
        return "chat/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 120_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case JOIN -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null && ticks >= GAME_READY_TICKS) {
                    address = run.address();
                    run.note("joining " + address + " with no marker and nothing of the launcher's");
                    ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                            new ServerData("Oleland chat test", address, ServerData.Type.OTHER), false, null);
                    go(Part.WORLD);
                }
            }
            case WORLD -> {
                if (mc.player != null && mc.level != null) {
                    if (ticks < JOIN_SETTLE_TICKS) {
                        return this;
                    }
                    realListener = mc.getConnection();
                    realLevel = mc.level;
                    int before = chatCount(mc);
                    theRealServerSays(mc, "a word before the sandbox");
                    run.note("the word before the sandbox: the chat held " + before + " messages and holds " + chatCount(mc));
                    go(Part.READY);
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case READY -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    go(Part.ENTER);
                } else if (ticks > READY_WAIT_TICKS) {
                    run.check("a-sandbox-is-ready", false,
                            "no sandbox was made ready " + ticks + " ticks after the join" + (ready == null ? "" : "; one is being made"));
                }
            }
            case ENTER -> {
                SandboxSession open = SandboxSession.current();
                if (open == null) {
                    boolean opened = SandboxManager.enter();
                    if (!opened && SandboxSession.lastFailure() != null) {
                        run.check("the-sandbox-is-being-made", false, "the sandbox could not be entered: " + SandboxSession.lastFailure());
                    }
                    open = SandboxSession.current();
                }
                if (open != null && open.entryReady()) {
                    run.check("in-the-sandbox", true, "the sandbox is in charge " + open.inChargeAfterMillis() + " ms after it was asked for");
                    go(Part.IN);
                } else if (ticks > ENTER_WAIT_TICKS) {
                    run.check("in-the-sandbox", false, "the sandbox did not take over in " + ticks + " ticks: current=" + open
                            + ", active=" + SandboxSession.isActive() + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case IN -> {
                if (ticks == 1) {
                    SandboxSession open = SandboxSession.current();
                    boolean inIt = open != null && open.inCharge() && mc.getConnection() == realListener
                            && realListener.getConnection().isConnected();
                    run.check("still-in-the-sandbox", inIt, "in charge=" + (open != null && open.inCharge()) + ", listener=" + mc.getConnection()
                            + ", connected=" + realListener.getConnection().isConnected());
                    chatInSandbox = chatCount(mc);
                    wordInSandbox = "a word while the sandbox is in charge";
                    theRealServerSays(mc, wordInSandbox);
                    run.check("real-chat-not-shown-in-the-sandbox", chatCount(mc) == chatInSandbox && !chatHas(mc, wordInSandbox),
                            "the real server's word while the sandbox is in charge was written on its screen: the chat held "
                                    + chatInSandbox + " messages and holds " + chatCount(mc));
                    return this;
                }
                if (ticks == 1 + SETTLE_TICKS) {
                    run.check("real-chat-still-not-shown-in-the-sandbox", chatCount(mc) == chatInSandbox && !chatHas(mc, wordInSandbox),
                            "the chat held " + chatInSandbox + " messages in the sandbox and holds " + chatCount(mc));
                    boolean inIt = mc.getConnection() == realListener && realListener.getConnection().isConnected()
                            && SandboxSession.current() != null && SandboxSession.current().inCharge();
                    run.check("in-the-sandbox-after-the-real-servers-word", inIt, "listener=" + mc.getConnection()
                            + ", connected=" + realListener.getConnection().isConnected() + ", sandbox=" + SandboxSession.current());
                    run.note("leaving the sandbox to hear the real server's next word");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    boolean back = mc.level == realLevel && mc.player != null && mc.getConnection() == realListener;
                    run.check("back-in-the-real-world", back && mc.screen == null, "level is the real one=" + (mc.level == realLevel)
                            + ", listener is the real one=" + (mc.getConnection() == realListener) + ", screen=" + mc.screen);
                    go(Part.AFTER);
                } else if (ticks > LEAVE_WAIT_TICKS) {
                    run.check("back-in-the-real-world", false, "still not back " + ticks + " ticks after leaving was asked for: state="
                            + SandboxManager.state() + ", sandbox=" + SandboxSession.current());
                }
            }
            case AFTER -> {
                if (ticks == 1) {
                    int before = chatCount(mc);
                    int index = nextIndex;
                    theRealServerSays(mc, "a word after the sandbox");
                    boolean alive = mc.getConnection() == realListener && realListener.getConnection().isConnected()
                            && mc.screen == null && mc.level == realLevel;
                    run.check("the-servers-next-word-is-taken-at-its-index", alive, alive
                            ? "the real server's next word after the sandbox, index " + index + ", was taken; the chat held " + before + " messages and holds " + chatCount(mc)
                            : "the real server's next word after the sandbox, index " + index + ", was not taken: listener=" + mc.getConnection()
                            + ", connected=" + realListener.getConnection().isConnected() + ", screen=" + mc.screen + ", level is the real one=" + (mc.level == realLevel));
                    return this;
                }
                if (ticks >= 1 + SETTLE_TICKS) {
                    return null;
                }
            }
        }
        return this;
    }

    /**
     * A signed chat message as the real server sends one, handed to the real listener the way every
     * packet of the real server goes, through {@code SandboxSession.dispatch}. The signature is made up:
     * a server that does not enforce secure chat does not check it, and the index is what is tested.
     */
    private void theRealServerSays(Minecraft mc, String text) {
        int index = nextIndex++;
        byte[] bytes = new byte[MessageSignature.BYTES];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (index * 31 + i);
        }
        SignedMessageBody.Packed body = new SignedMessageBody.Packed(text, Instant.now(), index, LastSeenMessages.Packed.EMPTY);
        ClientPacketListener to = realListener == null ? mc.getConnection() : realListener;
        ClientboundPlayerChatPacket packet = new ClientboundPlayerChatPacket(index, mc.player.getUUID(), index, new MessageSignature(bytes),
                body, null, FilterMask.PASS_THROUGH, ChatType.bind(ChatType.CHAT, mc.player));
        SandboxSession.dispatch(to, packet, () -> packet.handle(to));
    }

    private static int chatCount(Minecraft mc) {
        return ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
    }

    private static boolean chatHas(Minecraft mc, String word) {
        for (GuiMessage message : ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages()) {
            if (message.content().getString().contains(word)) {
                return true;
            }
        }
        return false;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }
}
