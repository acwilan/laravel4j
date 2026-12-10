package io.github.acwilan.laravel4j.messaging;

@FunctionalInterface
public interface NotificationSender {
    void send(Notification notification) throws Exception;
}
