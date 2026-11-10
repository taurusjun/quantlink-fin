package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.runtime.portfolio.Portfolio;
import com.quantlink.fin.sbe.MarkSource;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.StrategyPnlEncoder;
import com.quantlink.fin.sbe.StrategyPositionEncoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.UnsafeBuffer;

import java.util.Map;

/**
 * Agent-owned real-time strategy PnL/position publisher.
 *
 * <p>The strategy process owns the ledger. The control plane only consumes
 * these events; it must never recompute PnL from SQL.</p>
 */
public final class StrategyPnlPublisher implements AutoCloseable {
    private static final int BUFFER_SIZE = 4096;

    private final Aeron aeron;
    private final Publication pnlPublication;
    private final Publication positionPublication;
    private final UnsafeBuffer pnlBuffer = new UnsafeBuffer(new byte[BUFFER_SIZE]);
    private final UnsafeBuffer positionBuffer = new UnsafeBuffer(new byte[BUFFER_SIZE]);

    public StrategyPnlPublisher(String aeronDir) {
        Aeron.Context context = new Aeron.Context();
        if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        this.aeron = Aeron.connect(context);
        this.pnlPublication = aeron.addPublication(AeronStreams.CHANNEL,
            AeronStreams.STRATEGY_PNL);
        this.positionPublication = aeron.addPublication(AeronStreams.CHANNEL,
            AeronStreams.STRATEGY_POSITION);
    }

    public void publish(String strategyId, String accountId, String counterpartyId,
                        long deploymentId, long generation, long positionEpoch,
                        Portfolio portfolio,
                        java.util.function.Function<String, String> exchangeOf) {
        long timestamp = System.currentTimeMillis() * 1_000_000L;
        double unrealized = portfolio.unrealized();
        double realized = portfolio.realized();
        double fees = portfolio.fees();
        double pnl = portfolio.pnl();
        // P2-07: a position without a scoped mark must be reported as stale,
        // never as a valid zero.
        boolean marked = portfolio.allMarked();
        StrategyPnlEncoder pnlEncoder = new StrategyPnlEncoder()
            .wrapAndApplyHeader(pnlBuffer, 0, new MessageHeaderEncoder())
            .strategyId(strategyId)
            .deploymentId(deploymentId)
            .generation(generation)
            .positionEpoch(positionEpoch)
            .cashFlow(portfolio.cashFlow())
            .realized(realized)
            .unrealized(unrealized)
            .fees(fees)
            .pnl(pnl)
            .markSource(marked ? MarkSource.SCOPED_TICK : MarkSource.NONE)
            .stale((short) (marked ? 0 : 1))
            .timestamp(timestamp);
        offer(pnlPublication, pnlBuffer, pnlEncoder.encodedLength());

        for (Map.Entry<String, Portfolio.Position> entry : portfolio.snapshot().entrySet()) {
            Portfolio.Position position = entry.getValue();
            if (position.netQty() == 0) continue;
            StrategyPositionEncoder positionEncoder = new StrategyPositionEncoder()
                .wrapAndApplyHeader(positionBuffer, 0, new MessageHeaderEncoder())
                .strategyId(strategyId)
                .accountId(accountId == null ? "" : accountId)
                .counterpartyId(counterpartyId == null ? "" : counterpartyId)
                .exchange(exchangeOf == null ? ""
                    : (exchangeOf.apply(position.instrumentId()) == null ? ""
                        : exchangeOf.apply(position.instrumentId())))
                .instrumentId(position.instrumentId())
                .longQty(Math.max(0, position.netQty()))
                .shortQty(Math.max(0, -position.netQty()))
                .avgPrice(position.avgPrice())
                .realized(0)
                .fees(0)
                .positionEpoch(positionEpoch)
                .timestamp(timestamp);
            offer(positionPublication, positionBuffer, positionEncoder.encodedLength());
        }
    }

    private static void offer(Publication publication, UnsafeBuffer buffer, int length) {
        long result = publication.offer(buffer, 0, length);
        if (result < 0 && result != Publication.BACK_PRESSURED) {
            // The next periodic sample will retry. Never block the strategy loop.
        }
    }

    @Override
    public void close() {
        pnlPublication.close();
        positionPublication.close();
        aeron.close();
    }
}
