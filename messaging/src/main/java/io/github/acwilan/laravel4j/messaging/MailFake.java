package io.github.acwilan.laravel4j.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Captures mail deliveries in memory for inspection. */
public final class MailFake implements MailTransport {
    private final LinkedBlockingQueue<MailMessage> messages = new LinkedBlockingQueue<>();

    /** {@inheritDoc} */
    @Override
    public void send(MailMessage message) {
        messages.add(message);
    }

    /** Returns a snapshot of captured mail messages. */
    public List<MailMessage> messages() {
        return List.copyOf(messages);
    }

    /** Waits up to the timeout for a captured message. */
    public Optional<MailMessage> poll(Duration timeout) throws InterruptedException {
        return Optional.ofNullable(messages.poll(timeout.toNanos(), TimeUnit.NANOSECONDS));
    }
}
