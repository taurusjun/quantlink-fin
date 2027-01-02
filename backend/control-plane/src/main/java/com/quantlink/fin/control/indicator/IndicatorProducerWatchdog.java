package com.quantlink.fin.control.indicator;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Marks producers lost when their lease expires without a graceful release. */
@Component
public class IndicatorProducerWatchdog {
    private static final Logger log = LoggerFactory.getLogger(IndicatorProducerWatchdog.class);
    private final IndicatorCatalogService service;

    public IndicatorProducerWatchdog(IndicatorCatalogService service) {
        this.service = service;
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 10_000)
    public void sweep() {
        int lost = service.sweepExpiredProducers();
        if (lost > 0) log.warn("[indicator] marked {} producer(s) PRODUCER_LOST", lost, QuantLinkLog.event("fin.control.system.indicator_producer_watchdog"));
    }
}
