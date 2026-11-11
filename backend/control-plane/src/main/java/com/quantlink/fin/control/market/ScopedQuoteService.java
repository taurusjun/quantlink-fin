package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import org.springframework.stereotype.Service;

/**
 * Resolves a quote only inside the account's venue/exchange context.
 * There is deliberately no fallback to an unscoped instrument price.
 */
@Service
public class ScopedQuoteService {
    private final MarketDataService marketData;
    private final AeronOrderMapper orders;

    public ScopedQuoteService(MarketDataService marketData, AeronOrderMapper orders) {
        this.marketData = marketData;
        this.orders = orders;
    }

    public MarketDataService.Tick forAccount(String accountId, String instrumentId) {
        if (accountId == null || accountId.isBlank()
            || instrumentId == null || instrumentId.isBlank()) {
            return null;
        }
        String counterparty = orders.findCounterpartyForAccount(accountId);
        String exchange = orders.findExchange(instrumentId);
        return marketData.tick(counterparty, exchange, instrumentId);
    }
}
