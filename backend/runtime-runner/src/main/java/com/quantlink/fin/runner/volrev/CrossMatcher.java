package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runtime.order.OrderIntent;
import com.quantlink.fin.runtime.order.Side;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The replay's stand-in for the ORS: an order fills in full, at its own price,
 * when it crosses the latest quote (a buy at or above the ask, a sell at or below
 * the bid); otherwise the FAK is cancelled. Size on the book is ignored.
 *
 * <p>Replay only. Fills are queued and handed to the engine after
 * {@link #submit} returns, as the venue's reports arrive after the order.</p>
 */
final class CrossMatcher implements VolRevEngine.Orders {
    /** One fill, as the replay reports it. */
    record Fill(long timeMs, long orderId, String instrumentId, Side side, String offset, double price, int qty,
                double fee) {
    }

    private record Event(long orderId, Fill fill, String status, int filled) {
    }

    private final Map<String, double[]> book = new HashMap<>();
    private final Deque<Event> events = new ArrayDeque<>();
    private final List<Fill> fills = new ArrayList<>();
    private final String futures;
    private final double optionFee;
    private final double futuresFee;
    private long nextId = 1;
    private long nowMs;

    /**
     * @param futures    the chain's futures contract; every other instrument is an option
     * @param optionFee  fee per option lot and side, as the research charges it
     * @param futuresFee fee per futures lot and side
     */
    CrossMatcher(String futures, double optionFee, double futuresFee) {
        this.futures = futures;
        this.optionFee = optionFee;
        this.futuresFee = futuresFee;
    }

    /** A new session: the previous session's book is gone. */
    void newSession() {
        book.clear();
    }

    void onQuote(String instrumentId, double bid, double ask, long nowMs) {
        this.nowMs = nowMs;
        book.put(instrumentId, new double[] {bid, ask});
    }

    @Override
    public long submit(OrderIntent intent) {
        long id = nextId++;
        double[] quote = book.get(intent.instrumentId());
        boolean crossed = quote != null && (intent.side() == Side.BUY
            ? quote[1] > 0 && intent.price() >= quote[1]
            : quote[0] > 0 && intent.price() <= quote[0]);
        if (crossed) {
            double fee = (intent.instrumentId().equals(futures) ? futuresFee : optionFee) * intent.qty();
            Fill fill = new Fill(nowMs, id, intent.instrumentId(), intent.side(), intent.offset(), intent.price(),
                intent.qty(), fee);
            fills.add(fill);
            events.add(new Event(id, fill, null, 0));
            events.add(new Event(id, null, "FILLED", intent.qty()));
        } else {
            events.add(new Event(id, null, "CANCELED", 0));
        }
        return id;
    }

    @Override
    public double alignPrice(String instrumentId, Side side, double price) {
        return price;
    }

    /** Hands the queued reports to the engine, including any its handling of them produced. */
    void drain(VolRevEngine engine) {
        Event event;
        while ((event = events.poll()) != null) {
            if (event.fill() != null) {
                Fill fill = event.fill();
                engine.onTrade(event.orderId(), Long.toString(event.orderId()), fill.instrumentId(),
                    fill.side(), fill.price(), fill.qty(), fill.fee());
            } else {
                engine.onOrderStatus(event.orderId(), event.status(), event.filled(), "");
            }
        }
    }

    List<Fill> fills() {
        return fills;
    }
}
