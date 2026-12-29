package io.llmmatrix.platform.api;

import java.util.Objects;
import java.util.UUID;

public final class RequestContext {
    public enum Caller {
        JPUSH_SUPPORT("jpush-support"),
        ENGAGELAB_MA("engagelab-ma"),
        DYNAMIC_PUBLIC("dynamic-public"),
        PRIVATE_TEST("private-test"),
        LOCAL_ADMIN("local-admin"),
        ANONYMOUS("anonymous");

        private final String code;

        Caller(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }

        public boolean publicApplication() {
            return this == JPUSH_SUPPORT || this == ENGAGELAB_MA || this == DYNAMIC_PUBLIC;
        }
    }

    private record Context(String request, String trace, Caller caller, String applicationCode) {}
    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private RequestContext() {}

    public static void start(String request, String trace, boolean internal) {
        start(request, trace, internal ? Caller.PRIVATE_TEST : Caller.JPUSH_SUPPORT);
    }

    public static void start(String request, String trace, Caller caller) {
        if (caller == Caller.DYNAMIC_PUBLIC) throw new IllegalArgumentException("Dynamic application code required");
        CURRENT.set(new Context(request, trace, Objects.requireNonNull(caller), caller.code()));
    }

    public static void startApplication(String request, String trace, String applicationCode) {
        CURRENT.set(new Context(request, trace, Caller.DYNAMIC_PUBLIC, Objects.requireNonNull(applicationCode)));
    }

    public static String applicationCode() {
        Context context = CURRENT.get();
        return context == null ? Caller.ANONYMOUS.code() : context.applicationCode();
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static String requestId() {
        Context context = CURRENT.get();
        return context == null ? UUID.randomUUID().toString() : context.request();
    }

    public static String traceId() {
        Context context = CURRENT.get();
        return context == null ? requestId() : context.trace();
    }

    public static boolean privateCaller() {
        return caller() == Caller.PRIVATE_TEST;
    }

    public static Caller caller() {
        Context context = CURRENT.get();
        return context == null ? Caller.ANONYMOUS : context.caller();
    }
}
