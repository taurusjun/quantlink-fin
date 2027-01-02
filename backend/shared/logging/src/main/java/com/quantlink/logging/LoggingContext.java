package com.quantlink.logging;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.slf4j.MDC;

/** Installs the process-wide logging context used by the shared JSON fragment. */
public final class LoggingContext {
    private LoggingContext() {
    }

    /**
     * Sets the process-wide defaults <em>and</em> the current thread's MDC.
     *
     * <p>MDC is thread-local, so threads created later (timers, poll loops) would
     * otherwise log {@code service=unknown}. The system properties are the fallback
     * the JSON provider reads when the thread has no MDC.</p>
     */
    public static void install(String service) {
        final String override = System.getenv("QF_LOG_INSTANCE");
        install(service, override == null || override.isBlank() ? hostName() : override);
    }

    public static void install(String service, String instance) {
        final String host = hostName();
        System.setProperty("quantlink.service", service);
        System.setProperty("quantlink.instance", instance);
        System.setProperty("quantlink.host", host);
        final String deployEnv = System.getProperty("quantlink.deployEnv");
        if (deployEnv == null || deployEnv.isBlank()) {
            final String env = System.getenv("QF_DEPLOY_ENV");
            if (env != null && !env.isBlank()) {
                System.setProperty("quantlink.deployEnv", env);
            }
        }
        MDC.put("service", service);
        MDC.put("instance", instance);
        MDC.put("host", host);
    }

    private static String hostName() {
        String host = System.getenv("HOSTNAME");
        if (host != null && !host.isBlank()) {
            return host;
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException ignored) {
            return "unknown";
        }
    }
}
