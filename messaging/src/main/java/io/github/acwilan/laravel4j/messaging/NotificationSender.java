package io.github.acwilan.laravel4j.messaging;

/** Delivers a notification to its recipient. */
@FunctionalInterface
public interface NotificationSender {
    /**
     * Sends the supplied notification through this sender.
     *
     * @param notification notification to send
     * @throws Exception if routing or delivery fails
     */
    void send(Notification notification) throws Exception;
}
