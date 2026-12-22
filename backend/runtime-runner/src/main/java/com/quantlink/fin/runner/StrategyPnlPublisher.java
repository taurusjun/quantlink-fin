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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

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
                        Function<String, String> exchangeOf) {
        Map<String, Position> positions = new LinkedHashMap<>();
        for (Portfolio.Position position : portfolio.snapshot().values()) {
            positions.put(position.instrumentId(), new Position(position.netQty(), position.avgPrice()));
        }
        // P2-07: a position without a scoped mark must be reported as stale,
        // never as a valid zero.
        publish(strategyId, accountId, counterpartyId, deploymentId, generation, positionEpoch,
            new Totals(portfolio.cashFlow(), portfolio.realized(), portfolio.unrealized(),
                portfolio.fees(), portfolio.pnl(),
                portfolio.allMarked() ? MarkSource.SCOPED_TICK : MarkSource.NONE),
            positions, exchangeOf);
    }

    /** The ledger's figures as the strategy computed them; {@code NONE}: a position has no mark. */
    public record Totals(double cashFlow, double realized, double unrealized, double fees,
                         double pnl, MarkSource markSource) {
    }

    /** One instrument's net position and average price. */
    public record Position(int netQty, double avgPrice) {
    }

    public void publish(String strategyId, String accountId, String counterpartyId,
                        long deploymentId, long generation, long positionEpoch,
                        Totals totals, Map<String, Position> positions,
                        Function<String, String> exchangeOf) {
        long timestamp = System.currentTimeMillis() * 1_000_000L;
        StrategyPnlEncoder pnlEncoder = new StrategyPnlEncoder()
            .wrapAndApplyHeader(pnlBuffer, 0, new MessageHeaderEncoder())
            .strategyId(strategyId)
            .deploymentId(deploymentId)
            .generation(generation)
            .positionEpoch(positionEpoch)
            .cashFlow(totals.cashFlow())
            .realized(totals.realized())
            .unrealized(totals.unrealized())
            .fees(totals.fees())
            .pnl(totals.pnl())
            .markSource(totals.markSource())
            .stale((short) (totals.markSource() == MarkSource.NONE ? 1 : 0))
            .timestamp(timestamp);
        offer(pnlPublication, pnlBuffer, pnlEncoder.encodedLength());

        for (Map.Entry<String, Position> entry : positions.entrySet()) {
            Position position = entry.getValue();
            if (position.netQty() == 0) continue;
            String exchange = exchangeOf == null ? null : exchangeOf.apply(entry.getKey());
            StrategyPositionEncoder positionEncoder = new StrategyPositionEncoder()
                .wrapAndApplyHeader(positionBuffer, 0, new MessageHeaderEncoder())
                .strategyId(strategyId)
                .accountId(accountId == null ? "" : accountId)
                .counterpartyId(counterpartyId == null ? "" : counterpartyId)
                .exchange(exchange == null ? "" : exchange)
                .instrumentId(entry.getKey())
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
