package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.CarryDeskMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Scheduled data task: turns the raw IV samples of every product / expiry into
 * the band width the carry runner applies around its model curve.
 *
 * <p>It only writes {@code carry_vol_bands}; there is no management API for it
 * and it never runs inside a request. With fewer than {@link #MIN_DAYS} days of
 * samples no band is written, which the runner reports as "Band 缺失" and
 * which blocks opening.</p>
 */
@Service
public class CarryBandTask {
    private static final Logger log = LoggerFactory.getLogger(CarryBandTask.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final int WINDOW_DAYS = 20;
    static final int MIN_DAYS = 3;
    static final double MIN_HALF_WIDTH_VOL_PT = 0.6;
    static final double WING_RATIO = 1.6;

    private final CarryDeskMapper mapper;

    public CarryBandTask(CarryDeskMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 20_000)
    public void compute() {
        try {
            run();
        } catch (RuntimeException ex) {
            // The next tick retries; a failed band update must never be served as fresh.
            log.error("[carry-band] update failed: {}", ex.toString(), QuantLinkLog.event("fin.control.market_data.carry_band_task"));
        }
    }

    void run() {
        Map<String, TreeMap<LocalDate, Double>> series = new TreeMap<>();
        for (Map<String, Object> row : mapper.listSampleMeans()) {
            String product = String.valueOf(row.get("product"));
            if (product.isBlank() || "null".equals(product) || !(row.get("trade_date") instanceof Date date)) {
                continue;
            }
            double mean = CarryBandStat.number(row.get("day_mean"));
            if (!(mean > 0)) continue;
            series.computeIfAbsent(product + "\u0000" + row.get("expiry"),
                ignored -> new TreeMap<>()).put(date.toLocalDate(), mean);
        }
        LocalDate today = LocalDate.now(ZONE);
        for (Map.Entry<String, TreeMap<LocalDate, Double>> entry : series.entrySet()) {
            List<Double> window = new ArrayList<>();
            entry.getValue().descendingMap().entrySet().stream()
                .filter(day -> !day.getKey().isAfter(today))
                .limit(WINDOW_DAYS)
                .forEach(day -> window.add(day.getValue()));
            double[] band = CarryBandStat.band(window);
            if (band == null) continue;
            String[] key = entry.getKey().split("\u0000");
            mapper.upsertBand(key[0], Integer.parseInt(key[1]), today.toString(),
                band[0], band[1], band[2], band[3], window.size());
        }
    }

    /** Percentile band of daily mean ATM vols; pure so it can be tested without a database. */
    static final class CarryBandStat {
        private CarryBandStat() {
        }

        /** {@code {halfWidthVolPt, wingHalfWidthVolPt, lowVol, highVol}} or null when under-sampled. */
        static double[] band(List<Double> dailyMeans) {
            if (dailyMeans == null || dailyMeans.size() < MIN_DAYS) return null;
            List<Double> sorted = new ArrayList<>(dailyMeans);
            Collections.sort(sorted);
            double low = percentile(sorted, 0.20);
            double high = percentile(sorted, 0.80);
            double half = Math.max(MIN_HALF_WIDTH_VOL_PT, (high - low) / 2 * 100d);
            return new double[]{round4(half), round4(half * WING_RATIO), round6(low), round6(high)};
        }

        /** Linear interpolation between order statistics (numpy default). */
        static double percentile(List<Double> sorted, double p) {
            int size = sorted.size();
            double rank = p * (size - 1);
            int lower = (int) Math.floor(rank);
            int upper = Math.min(size - 1, lower + 1);
            double fraction = rank - lower;
            return sorted.get(lower) * (1 - fraction) + sorted.get(upper) * fraction;
        }

        static double number(Object value) {
            return value instanceof Number number ? number.doubleValue() : 0;
        }

        private static double round4(double value) {
            return Math.round(value * 1e4) / 1e4;
        }

        private static double round6(double value) {
            return Math.round(value * 1e6) / 1e6;
        }
    }
}
