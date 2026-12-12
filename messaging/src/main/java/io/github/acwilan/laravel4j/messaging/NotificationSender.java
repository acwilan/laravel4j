package io.github.acwilan.laravel4j.messaging;

/** Delivers a notification to its recipient. */
@FunctionalInterface
public interface NotificationSender {
    /** Sends the supplied notification. */
    void send(Notification notification) throws Exception;
}
