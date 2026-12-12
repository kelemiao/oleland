package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.util.ArrayListDeque;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** The chat as the client keeps it: what is written, and what was typed. */
@Mixin(ChatComponent.class)
public interface ChatComponentAccessor {
    @Accessor("allMessages")
    List<GuiMessage> oleland$allMessages();

    @Accessor("recentChat")
    ArrayListDeque<String> oleland$recentChat();

    /** Private in the game: works out what is on the screen from what is written. */
    @Invoker("refreshTrimmedMessages")
    void oleland$refreshTrimmed();
}
