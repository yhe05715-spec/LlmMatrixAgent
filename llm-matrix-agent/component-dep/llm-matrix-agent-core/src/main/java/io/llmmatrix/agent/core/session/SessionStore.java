package io.llmmatrix.agent.core.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import io.llmmatrix.agent.api.SupportChat.Agent;

public final class SessionStore {

    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Clock clock;
    private final Duration idleTime;
    private final int capacity;

    public SessionStore(Clock clock, Duration idleTime, int capacity) {
        this.clock = clock;
        this.idleTime = idleTime;
        this.capacity = capacity;
    }

    public synchronized Session acquire(String id, String visitor) {
        return acquire(id, visitor, Agent.JPUSH);
    }

    public synchronized Session acquire(String id, String visitor, Agent agent) {
        Instant now = clock.instant();
        sessions.values().removeIf(session -> !session.busy && !session.lastUsed.plus(idleTime).isAfter(now));
        if (id != null) {
            Session session = sessions.get(id);
            if (session == null || !session.visitor.equals(visitor) || session.agent != agent) {
                throw new MissingSession();
            }
            if (session.busy) {
                throw new BusySession();
            }
            session.busy = true;
            return session;
        }

        if (sessions.size() >= capacity) {
            Iterator<Session> oldest = sessions.values().iterator();
            while (oldest.hasNext()) {
                if (!oldest.next().busy) {
                    oldest.remove();
                    break;
                }
            }
            if (sessions.size() >= capacity) {
                throw new BusySession();
            }
        }
        Session session = new Session(UUID.randomUUID().toString(), visitor, agent, now);
        sessions.put(session.id, session);
        return session;
    }

    public synchronized void release(Session session) {
        sessions.remove(session.id);
        session.lastUsed = clock.instant();
        session.busy = false;
        sessions.put(session.id, session);
    }

    public static Session restored(String id, String visitor, HarnessContext context) {
        Session session = new Session(id,visitor,Agent.MA,Instant.now());
        session.remember(context);
        return session;
    }

    public static final class Session {

        private final String id;
        private final String visitor;
        private final Agent agent;
        private Instant lastUsed;
        private boolean busy = true;
        private ConversationContext context;

        private Session(String id, String visitor, Agent agent, Instant lastUsed) {
            this.id = id;
            this.visitor = visitor;
            this.agent = agent;
            this.lastUsed = lastUsed;
            this.context = agent == Agent.MA ? MaQuestionContext.EMPTY : QuestionContext.EMPTY;
        }

        public String id() {
            return id;
        }

        public Agent agent() {
            return agent;
        }

        public ConversationContext context() {
            return context;
        }

        public void remember(ConversationContext context) {
            this.context = context;
        }
    }

    public static final class MissingSession extends RuntimeException {
    }

    public static final class BusySession extends RuntimeException {
    }
}
