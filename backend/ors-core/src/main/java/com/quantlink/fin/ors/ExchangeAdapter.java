package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimMarketData;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimOrderUpdate;

/**
 * An exchange adapter is the boundary between ORS Core and a venue.
 * The MVP ships a simulation adapter; the CTP adapter will implement the same
 * contract at the Aeron/SBE boundary.
 */
public interface ExchangeAdapter {
    String name();

    void onMarketData(MarketDataMessage message);

    SimExchange.SimResult submit(SimOrderRequest request, long timestampNanos);

    SimOrderUpdate cancel(long clientOrderId);
}
