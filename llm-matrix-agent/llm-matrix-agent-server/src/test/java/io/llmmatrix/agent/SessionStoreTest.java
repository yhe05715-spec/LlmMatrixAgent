package io.llmmatrix.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import io.llmmatrix.agent.core.session.SessionStore;

class SessionStoreTest {

    private final MutableClock clock = new MutableClock();
    private final SessionStore store = new SessionStore(clock, Duration.ofMinutes(30), 2);

    @Test
    void idleTimeoutStartsAtLastUseAndDoesNotExpireAnInFlightSession() {
        var session = store.acquire(null, "visitor");
        clock.advance(Duration.ofHours(1));
        assertThatThrownBy(() -> store.acquire(session.id(), "visitor"))
                .isInstanceOf(SessionStore.BusySession.class);
        store.release(session);
        clock.advance(Duration.ofMinutes(29));
        assertThat(store.acquire(session.id(), "visitor")).isSameAs(session);
        store.release(session);
        clock.advance(Duration.ofMinutes(30));
        assertThatThrownBy(() -> store.acquire(session.id(), "visitor"))
                .isInstanceOf(SessionStore.MissingSession.class);
    }

    @Test
    void capacityEvictsTheLeastRecentlyUsedSessionThatIsNotBusy() {
        var first = store.acquire(null, "visitor1");
        var second = store.acquire(null, "visitor2");
        assertThatThrownBy(() -> store.acquire(null, "visitor3"))
                .isInstanceOf(SessionStore.BusySession.class);
        store.release(second);
        assertThat(store.acquire(null, "visitor3")).isNotSameAs(second);
        assertThatThrownBy(() -> store.acquire(second.id(), "visitor2"))
                .isInstanceOf(SessionStore.MissingSession.class);
        assertThatThrownBy(() -> store.acquire(first.id(), "visitor1"))
                .isInstanceOf(SessionStore.BusySession.class);
    }

    private static final class MutableClock extends Clock {

        private Instant instant = Instant.EPOCH;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }
}
