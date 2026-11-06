package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderUpdate;

public final class SimExchangeAdapter implements ExchangeAdapter {
    private final String name;
    private final SimExchange exchange;

    public SimExchangeAdapter(String name, SimExchange exchange) {
        this.name = name;
        this.exchange = exchange;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public void onMarketData(MarketDataMessage message) {
        exchange.updateMarketData(new SimMarketData(
            message.instrumentId(),
            message.bidPrices(),
            message.bidQtys(),
            message.askPrices(),
            message.askQtys()
        ));
    }

    @Override
    public SimExchange.SimResult submit(SimOrderRequest request, long timestampNanos) {
        return exchange.submitOrder(request, timestampNanos);
    }

    @Override
    public SimOrderUpdate cancel(long clientOrderId) {
        return exchange.cancel(clientOrderId);
    }

    public SimExchange exchange() {
        return exchange;
    }
}
