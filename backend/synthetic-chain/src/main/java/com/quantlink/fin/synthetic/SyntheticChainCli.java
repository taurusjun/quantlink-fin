package com.quantlink.fin.synthetic;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

// CLI output: intentionally uses stdout/stderr, not application logging.
public final class SyntheticChainCli {
    private SyntheticChainCli() {
    }

    public static void main(String[] args) {
        String underlying = "au2612";
        double forward = 918.42;
        YearMonth expiry = YearMonth.of(2026, 12);
        int strikes = 10;
        double step = 20.0;
        double baseIv = 0.18;
        double skew = -0.15;
        double term = 0.02;
        double rate = 0.02;
        int spreadTicks = 2;
        LocalDate date = LocalDate.of(2026, 11, 6);

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--underlying" -> underlying = args[++i];
                case "--forward" -> forward = Double.parseDouble(args[++i]);
                case "--expiry" -> expiry = YearMonth.parse(args[++i]);
                case "--strikes" -> strikes = Integer.parseInt(args[++i]);
                case "--step" -> step = Double.parseDouble(args[++i]);
                case "--base-iv" -> baseIv = Double.parseDouble(args[++i]);
                case "--skew" -> skew = Double.parseDouble(args[++i]);
                case "--term" -> term = Double.parseDouble(args[++i]);
                case "--rate" -> rate = Double.parseDouble(args[++i]);
                case "--spread-ticks" -> spreadTicks = Integer.parseInt(args[++i]);
                case "--date" -> date = LocalDate.parse(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }

        SyntheticChainConfig config = new SyntheticChainConfig(
            underlying, List.of(expiry), step, strikes, 1000, 0.02, 1,
            baseIv, skew, term, rate, spreadTicks
        );
        List<SyntheticOption> chain = SyntheticChainGenerator.generate(config, forward, date);
        System.out.printf("Synthetic chain: underlying=%s forward=%.2f expiry=%s options=%d%n",
            underlying, forward, expiry, chain.size());
        System.out.println("instrument,strike,cp,iv,theo,bid,ask,delta,vega");
        for (SyntheticOption o : chain) {
            System.out.printf("%s,%.2f,%c,%.4f,%.4f,%.4f,%.4f,%.6f,%.4f%n",
                o.instrumentId(), o.strike(), o.callPut(), o.iv(), o.theo(),
                o.bid(), o.ask(), o.delta(), o.vega());
        }
    }
}
