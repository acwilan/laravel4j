package io.github.acwilan.laravel4j.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * An in-memory {@link MailTransport} for tests. Inject a fresh instance as
 * the transport and assert on captured recipients or message content. This
 * fake performs no SMTP delivery or address validation. It can be shared
 * with background senders and retains messages until polled or discarded.
 */
public final class MailFake implements MailTransport {
    private final LinkedBlockingQueue<MailMessage> messages = new LinkedBlockingQueue<>();

    /**
     * Captures a mail message in memory.
     *
     * @param message mail message to record
     * @throws NullPointerException if the message is null
     */
    @Override
    public void send(MailMessage message) {
        messages.add(message);
    }

    /**
     * Returns a snapshot without consuming messages.
     *
     * @return an unmodifiable list of pending messages in capture order
     */
    public List<MailMessage> messages() {
        return List.copyOf(messages);
    }

    /**
     * Waits for and removes the oldest captured message, for example when
     * asserting on mail sent by a background worker.
     *
     * @param timeout maximum wait, representable in nanoseconds
     * @return the removed message, or an empty optional if none is available by the deadline
     * @throws InterruptedException if interrupted while waiting
     * @throws ArithmeticException if the duration overflows nanoseconds
     */
    public Optional<MailMessage> poll(Duration timeout) throws InterruptedException {
        return Optional.ofNullable(messages.poll(timeout.toNanos(), TimeUnit.NANOSECONDS));
    }
}
