package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.aeron.MarketDataSubscriber;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.market.MarketDataService;
import io.aeron.Aeron;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Consumes CTP adapter 5-level market data from Aeron into MarketDataService. */
@Component
public class MarketDataAeronConsumer {
    private final MarketDataService marketData;
    private final AeronOrderMapper mapper;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private final List<MarketDataSubscriber> subscribers = new ArrayList<>();
    private Thread worker;
    private volatile boolean running;

    public MarketDataAeronConsumer(MarketDataService marketData, AeronOrderMapper mapper,
                                   @Value("${qf.aeron.enabled:false}") boolean enabled,
                                   @Value("${qf.aeron.dir:}") String aeronDir) {
        this.marketData = marketData;
        this.mapper = mapper;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            Set<String> seen = new LinkedHashSet<>();
            subscribe(AeronStreams.CHANNEL, AeronStreams.MARKET_DATA, seen);
            for (Map<String, Object> row : mapper.listRoutes()) {
                subscribe(string(row.get("md_channel")),
                    integer(row.get("md_stream")), seen);
            }
            running = true;
            worker = new Thread(this::run, "qf-market-data");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void subscribe(String channel, int stream, Set<String> seen) {
        if (stream <= 0) return;
        String actual = channel == null || channel.isBlank() ? AeronStreams.CHANNEL : channel;
        if (!seen.add(actual + "|" + stream)) return;
        subscribers.add(new MarketDataSubscriber(aeron, actual, stream));
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            for (MarketDataSubscriber subscriber : subscribers) {
                subscriber.poll(this::accept, 10);
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void accept(MarketDataMessage message) {
        double[] bidPrices = message.bidPrices();
        int[] bidQtys = message.bidQtys();
        double[] askPrices = message.askPrices();
        int[] askQtys = message.askQtys();
        if (bidPrices.length == 0 || askPrices.length == 0) return;
        marketData.accept(new MarketDataService.Tick(
            message.instrumentId(),
            message.lastPrice(),
            bidPrices[0],
            askPrices[0],
            bidQtys.length == 0 ? 0 : bidQtys[0],
            askQtys.length == 0 ? 0 : askQtys[0],
            message.timestampNanos() / 1_000_000L,
            "aeron",
            0.0,
            bidPrices, bidQtys, askPrices, askQtys
        ));
    }

    @PreDestroy
    public void stop() {
        running = false;
        subscribers.forEach(MarketDataSubscriber::close);
        if (aeron != null) aeron.close();
    }
}
