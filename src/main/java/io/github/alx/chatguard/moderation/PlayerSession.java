package io.github.alx.chatguard.moderation;

import java.util.concurrent.TimeUnit;

/** Only the last accepted message and its run length are needed for consecutive repeats. */
public final class PlayerSession {
    private long lastChatNanos;
    private long lastCommandNanos;
    private boolean sentChat;
    private boolean sentCommand;
    private String lastMessage;
    private int consecutiveMessages;

    /** A rejected attempt never extends the cooldown. The first clock reading can legitimately be zero. */
    public long remainingMillis(boolean command, int cooldownMillis, long nowNanos) {
        long remaining = timeLeft(command, cooldownMillis, nowNanos);
        if (remaining > 0) {
            return remaining;
        }
        if (command) {
            lastCommandNanos = nowNanos;
            sentCommand = true;
        } else {
            lastChatNanos = nowNanos;
            sentChat = true;
        }
        return 0;
    }

    /** Retain timestamps only while at least one configured tier could still rate-limit this player. */
    public boolean hasCooldown(long nowNanos, int maxChatMillis, int maxCommandMillis) {
        return timeLeft(false, maxChatMillis, nowNanos) > 0 || timeLeft(true, maxCommandMillis, nowNanos) > 0;
    }

    private long timeLeft(boolean command, int cooldownMillis, long nowNanos) {
        if (command ? !sentCommand : !sentChat) {
            return 0;
        }
        long lastNanos = command ? lastCommandNanos : lastChatNanos;
        return cooldownMillis - TimeUnit.NANOSECONDS.toMillis(nowNanos - lastNanos);
    }

    public void clearMessageHistory() {
        lastMessage = null;
        consecutiveMessages = 0;
    }

    public boolean repeated(String normalized, int threshold) {
        if (normalized.isEmpty()) {
            return false;
        }
        if (!normalized.equals(lastMessage)) {
            lastMessage = normalized;
            consecutiveMessages = 0;
        }
        // Verification consumes the answer privately. Only different chat or quitting ends the run.
        if (consecutiveMessages < threshold) {
            consecutiveMessages++;
        }
        return consecutiveMessages >= threshold;
    }
}
