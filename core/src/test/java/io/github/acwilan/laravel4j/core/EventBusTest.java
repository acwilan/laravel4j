package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

final class EventBusTest {
    @Test
    void runsOnlyMatchingListenersInRegistrationOrder() throws Exception {
        // Given
        var events = new EventBus();
        var calls = new ArrayList<String>();
        events.listen(Message.class, event -> calls.add("first " + event.text()));
        events.listen(Object.class, event -> calls.add("object"));
        events.listen(Message.class, event -> calls.add("second " + event.text()));

        // When
        events.dispatch(new Message("hello"));

        // Then
        assertThat(calls).containsExactly("first hello", "second hello");
    }

    @Test
    void propagatesListenerFailureAndStopsDispatch() {
        // Given
        var events = new EventBus();
        var failure = new IOException("listener failed");
        var calls = new ArrayList<String>();
        events.listen(Message.class, event -> {
            throw failure;
        });
        events.listen(Message.class, event -> calls.add(event.text()));

        // When
        var thrown = catchThrowable(() -> events.dispatch(new Message("hello")));

        // Then
        assertThat(thrown).isSameAs(failure);
        assertThat(calls).isEmpty();
    }

    private record Message(String text) {
    }
}
