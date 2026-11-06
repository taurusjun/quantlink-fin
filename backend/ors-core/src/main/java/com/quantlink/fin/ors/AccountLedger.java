package com.quantlink.fin.ors;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Account and position ledger. Kept deliberately small for the MVP but
 * conservative: every fill updates cash, fees and net position, and margin is
 * recomputed from marked notional.
 */
public final class AccountLedger {
    public enum Side {
        BUY,
        SELL
    }

    public record Position(
        String accountId,
        String instrumentId,
        int netQty,
        int longQty,
        int shortQty,
        double avgPrice,
        double margin
    ) {
    }

    public record Account(
        String accountId,
        double balance,
        double available,
        double margin,
        double fees,
        double realisedPnl
    ) {
    }

    private static final class PositionState {
        int netQty;
        int longQty;
        int shortQty;
        double avgPrice;
        double realisedPnl;
        double margin;
    }

    private static final class AccountState {
        double balance;
        double fees;
        double realisedPnl;
        final Map<String, PositionState> positions = new LinkedHashMap<>();
    }

    private final Map<String, AccountState> accounts = new HashMap<>();
    private final Map<String, Double> marks = new HashMap<>();
    private final double defaultMarginRate;

    public AccountLedger(double defaultBalance, double defaultMarginRate) {
        this.defaultMarginRate = defaultMarginRate;
        account("TEST-001", defaultBalance);
    }

    public void account(String accountId, double balance) {
        accounts.computeIfAbsent(accountId, ignored -> {
            AccountState state = new AccountState();
            state.balance = balance;
            return state;
        });
    }

    public void applyFill(
        String accountId,
        InstrumentRegistry.Instrument instrument,
        Side side,
        double price,
        int qty,
        double fee
    ) {
        AccountState account = accounts.computeIfAbsent(accountId, ignored -> {
            AccountState state = new AccountState();
            state.balance = 0;
            return state;
        });
        PositionState position = account.positions.computeIfAbsent(instrument.id(), ignored -> new PositionState());
        applyPosition(position, side, price, qty);
        account.fees += fee;
        account.realisedPnl = account.positions.values().stream().mapToDouble(p -> p.realisedPnl).sum();
        if (side == Side.BUY) {
            account.balance -= price * qty * instrument.multiplier() + fee;
        } else {
            account.balance += price * qty * instrument.multiplier() - fee;
        }
        double mark = marks.getOrDefault(instrument.id(), price);
        position.margin = Math.abs(position.netQty) * mark * instrument.multiplier() * defaultMarginRate;
    }

    public void mark(String instrumentId, double price) {
        if (price > 0) {
            marks.put(instrumentId, price);
        }
    }

    public Account account(String accountId) {
        AccountState account = accounts.get(accountId);
        if (account == null) {
            return new Account(accountId, 0, 0, 0, 0, 0);
        }
        double margin = account.positions.values().stream().mapToDouble(p -> p.margin).sum();
        return new Account(accountId, account.balance, account.balance - margin,
            margin, account.fees, account.realisedPnl);
    }

    public Position position(String accountId, String instrumentId) {
        AccountState account = accounts.get(accountId);
        PositionState p = account == null ? null : account.positions.get(instrumentId);
        if (p == null) {
            return new Position(accountId, instrumentId, 0, 0, 0, 0, 0);
        }
        return new Position(accountId, instrumentId, p.netQty, p.longQty, p.shortQty, p.avgPrice, p.margin);
    }

    public Map<String, Position> positions(String accountId) {
        AccountState account = accounts.get(accountId);
        if (account == null) {
            return Map.of();
        }
        Map<String, Position> out = new LinkedHashMap<>();
        account.positions.forEach((instrumentId, p) -> out.put(instrumentId,
            new Position(accountId, instrumentId, p.netQty, p.longQty, p.shortQty, p.avgPrice, p.margin)));
        return out;
    }

    private static void applyPosition(PositionState p, Side side, double price, int qty) {
        if (side == Side.BUY) {
            if (p.netQty < 0) {
                int closed = Math.min(qty, -p.netQty);
                p.realisedPnl += (p.avgPrice - price) * closed;
                p.shortQty = Math.max(0, p.shortQty - closed);
                p.netQty += closed;
                qty -= closed;
            }
            if (qty > 0) {
                double total = p.avgPrice * p.netQty + price * qty;
                p.netQty += qty;
                p.longQty += qty;
                p.avgPrice = p.netQty == 0 ? 0 : total / p.netQty;
            }
        } else {
            if (p.netQty > 0) {
                int closed = Math.min(qty, p.netQty);
                p.realisedPnl += (price - p.avgPrice) * closed;
                p.longQty = Math.max(0, p.longQty - closed);
                p.netQty -= closed;
                qty -= closed;
            }
            if (qty > 0) {
                double total = p.avgPrice * -p.netQty + price * qty;
                p.netQty -= qty;
                p.shortQty += qty;
                p.avgPrice = p.netQty == 0 ? 0 : total / -p.netQty;
            }
        }
        if (p.netQty == 0) {
            p.avgPrice = 0;
        }
    }
}
