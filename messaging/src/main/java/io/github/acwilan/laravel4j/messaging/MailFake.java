package io.github.acwilan.laravel4j.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class MailFake implements MailTransport {
    private final LinkedBlockingQueue<MailMessage> messages = new LinkedBlockingQueue<>();

    @Override
    public void send(MailMessage message) {
        messages.add(message);
    }

    public List<MailMessage> messages() {
        return List.copyOf(messages);
    }

    public Optional<MailMessage> poll(Duration timeout) throws InterruptedException {
        return Optional.ofNullable(messages.poll(timeout.toNanos(), TimeUnit.NANOSECONDS));
    }
}
