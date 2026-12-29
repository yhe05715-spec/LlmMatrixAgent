package io.llmmatrix.agent.core.client;

public final class UpstreamUnavailable extends RuntimeException {

    private final Integer upstreamStatus;

    public UpstreamUnavailable(String operation) {
        this(operation, null);
    }

    public UpstreamUnavailable(String operation, Integer upstreamStatus) {
        super(operation);
        this.upstreamStatus = upstreamStatus;
    }

    public Integer upstreamStatus() {
        return upstreamStatus;
    }
}
