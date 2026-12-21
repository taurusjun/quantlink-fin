package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runtime.quote.QuoteContracts;
import com.quantlink.fin.runtime.quote.RedisSnapshotClient;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lists every option of the given chains as the quote cache holds them, one CSV row each,
 * for {@code tools/db/seed-chain-options.sql}: the strategy's local risk check takes only
 * contracts the instruments table knows.
 *
 * <p>Usage: {@code ChainContractsMain ag2702 au2702 al2702 | psql ... -f tools/db/seed-chain-options.sql}.
 * The cache is {@code QF_REDIS_HOST}/{@code QF_REDIS_PORT}. It writes nothing anywhere but stdout.</p>
 */
public final class ChainContractsMain {
    private ChainContractsMain() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("usage: ChainContractsMain <underlying> [<underlying> ...]   e.g. ag2702 au2702");
            System.exit(2);
        }
        String host = System.getenv("QF_REDIS_HOST");
        if (host == null || host.isBlank()) {
            System.err.println("QF_REDIS_HOST is required");
            System.exit(2);
        }
        String port = System.getenv().getOrDefault("QF_REDIS_PORT", "6379");
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println("instrument_id,underlying_id,strike,call_put");
        int options = 0;
        try (RedisSnapshotClient redis = new RedisSnapshotClient(host, Integer.parseInt(port), 5_000)) {
            for (String id : QuoteContracts.discover(redis, List.of(args)).keySet()) {
                QuoteContracts.Option option = QuoteContracts.option(id);
                if (option == null) continue;
                out.println(id + "," + option.underlying() + "," + strike(option.strike()) + ","
                    + (option.call() ? "C" : "P"));
                options++;
            }
        }
        System.err.println("[chain-contracts] " + options + " options of " + String.join(", ", args));
    }

    private static String strike(double strike) {
        return strike == Math.rint(strike) ? String.valueOf((long) strike) : String.valueOf(strike);
    }
}
