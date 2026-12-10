package io.github.acwilan.laravel4j.messaging;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationsTest {
    @Test
    void routesToTheNamedChannel() throws Exception {
        // Given
        var mail = new MailFake();
        var inbox = new NotificationFake();
        var sender = new Notifications(Map.of("mail", Notifications.mail(mail), "inbox", inbox));
        var notification = new Notification("inbox", "account-12", "Status", "Your report is ready");

        // When
        sender.send(notification);

        // Then
        assertThat(inbox.deliveries()).containsExactly(notification);
        assertThat(mail.messages()).isEmpty();
    }

    @Test
    void rejectsAnUnregisteredChannel() {
        // Given
        var mail = new MailFake();
        var sender = new Notifications(Map.of("mail", Notifications.mail(mail)));
        var notification = new Notification("other", "user@example.test", "Status", "Your report is ready");

        // When / Then
        assertThatThrownBy(() -> sender.send(notification)).isInstanceOf(IllegalArgumentException.class);
        assertThat(mail.messages()).isEmpty();
    }

    @Test
    void fakeRecordsWithoutConfiguredChannels() throws Exception {
        // Given
        NotificationFake fake = new NotificationFake();
        NotificationSender sender = fake;
        var notification = new Notification("mail", "user@example.test", "Status", "Your report is ready");

        // When
        sender.send(notification);

        // Then
        assertThat(fake.deliveries()).containsExactly(notification);
    }
}
