package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimFill;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderUpdate;
import com.quantlink.fin.sim.SimSide;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

public final class OrsCore {
    public record RouteResult(String adapter, SimExchange.SimResult result) {
    }

    private final InstrumentRegistry registry;
    private final AccountLedger ledger;
    private final Map<String, ExchangeAdapter> adapters = new LinkedHashMap<>();
    private final Map<Long, ExchangeAdapter> orderRoutes = new HashMap<>();
    private final double feeRate;
    private final AtomicLong processedMarketData = new AtomicLong();
    private final AtomicLong processedOrders = new AtomicLong();
    private String defaultAccount = "TEST-001";

    public OrsCore(InstrumentRegistry registry, AccountLedger ledger, double feeRate) {
        this.registry = registry;
        this.ledger = ledger;
        this.feeRate = feeRate;
    }

    public void registerExchange(String exchange, ExchangeAdapter adapter) {
        adapters.put(exchange, adapter);
    }

    public void onMarketData(MarketDataMessage message) {
        processedMarketData.incrementAndGet();
        ledger.mark(message.instrumentId(), message.lastPrice());
        registry.find(message.instrumentId()).ifPresent(instrument -> {
            ExchangeAdapter adapter = adapters.get(instrument.exchange());
            if (adapter != null) {
                adapter.onMarketData(message);
            }
        });
    }

    public RouteResult submit(SimOrderRequest request, long timestampNanos) {
        return submit(defaultAccount, request, timestampNanos);
    }

    public RouteResult submit(String accountId, SimOrderRequest request, long timestampNanos) {
        InstrumentRegistry.Instrument instrument = registry.require(request.instrumentId());
        ExchangeAdapter adapter = adapters.get(instrument.exchange());
        if (adapter == null) {
            throw new IllegalStateException("no adapter for exchange " + instrument.exchange()
                + " (instrument " + instrument.id() + ")");
        }
        processedOrders.incrementAndGet();
        orderRoutes.put(request.clientOrderId(), adapter);
        SimExchange.SimResult result = adapter.submit(request, timestampNanos);
        for (SimFill fill : result.fills()) {
            AccountLedger.Side side = fill.side() == SimSide.BUY
                ? AccountLedger.Side.BUY : AccountLedger.Side.SELL;
            double fee = Math.abs(fill.price() * fill.qty() * instrument.multiplier()) * feeRate;
            ledger.applyFill(accountId, instrument, side, fill.price(), fill.qty(), fee);
        }
        return new RouteResult(adapter.name(), result);
    }

    public SimOrderUpdate cancel(long clientOrderId) {
        ExchangeAdapter adapter = orderRoutes.get(clientOrderId);
        if (adapter == null) {
            return new SimOrderUpdate(clientOrderId, "", SimSide.BUY,
                com.quantlink.fin.sim.SimOrderStatus.REJECTED, 0, 0, 0, "unknown order");
        }
        return adapter.cancel(clientOrderId);
    }

    public InstrumentRegistry registry() {
        return registry;
    }

    public AccountLedger ledger() {
        return ledger;
    }

    public Map<String, ExchangeAdapter> adapters() {
        return Map.copyOf(adapters);
    }

    public String defaultAccount() {
        return defaultAccount;
    }

    public void defaultAccount(String account) {
        this.defaultAccount = account;
    }

    public long processedMarketData() {
        return processedMarketData.get();
    }

    public long processedOrders() {
        return processedOrders.get();
    }

    public AccountLedger.Account account(String accountId) {
        return ledger.account(accountId);
    }

    public Map<String, AccountLedger.Position> positions(String accountId) {
        return ledger.positions(accountId);
    }

    public Health health() {
        return new Health(adapters.size(), registry.size(), processedMarketData.get(), processedOrders.get());
    }

    public record Health(int adapters, int instruments, long marketDataMessages, long orders) {
    }
}
