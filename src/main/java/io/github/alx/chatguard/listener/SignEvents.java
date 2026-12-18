package io.github.alx.chatguard.listener;

import io.github.alx.chatguard.moderation.Moderation;
import org.bukkit.event.block.BlockListener;
import org.bukkit.event.block.SignChangeEvent;

import java.util.function.Supplier;

public final class SignEvents extends BlockListener {
    private final Supplier<Moderation> current;

    public SignEvents(Supplier<Moderation> current) {
        this.current = current;
    }

    @Override
    public void onSignChange(SignChangeEvent event) {
        current.get().sign(event);
    }
}
