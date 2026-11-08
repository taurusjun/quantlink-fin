package com.quantlink.fin.aeron;

// CLI output: intentionally uses stdout/stderr, not application logging.
public final class AeronEchoCli {
    private AeronEchoCli() {
    }

    public static void main(String[] args) throws Exception {
        String role = "client";
        String dir = null;
        int count = 10_000;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--role" -> role = args[++i];
                case "--dir" -> dir = args[++i];
                case "--count" -> count = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }

        try (AeronEcho echo = dir == null ? new AeronEcho() : new AeronEcho(dir)) {
            if ("server".equals(role)) {
                echo.runServer(count);
                System.out.println("Aeron server done: " + count);
                return;
            }
            long[] latencies = echo.runClient(count);
            System.out.printf("Aeron Java client: count=%d p50=%dns p99=%dns p999=%dns%n",
                count, AeronEcho.p50(latencies), AeronEcho.p99(latencies),
                AeronEcho.percentile(latencies, 0.999));
        }
    }
}
