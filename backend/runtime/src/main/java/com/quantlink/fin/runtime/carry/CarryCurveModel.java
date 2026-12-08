package com.quantlink.fin.runtime.carry;

import com.quantlink.fin.runtime.option.OptionPricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Valuation core of the carry volatility desk.
 *
 * <p>Everything the desk shows is produced here, inside the strategy process:
 * the fitted model curve, the effective curve after the trader's overrides,
 * the band, per-contract theoretical prices, buy caps / sell floors and the
 * resulting opportunities. The management plane only stores and forwards the
 * output; it never recomputes any of it.</p>
 *
 * <pre>
 * k            = ln(K / F)
 * model(k)     = a + b*k + c*k^2            a is the model ATM
 * effective(k) = model(k) + (pivotShift + thetaOverride) / 100
 * theo         = BS(F, K, T, r, effective)
 * buyCap       = BS(F, K, T, r, effective - halfWidth(k) * bandWidthMult)
 * sellFloor    = BS(F, K, T, r, effective + halfWidth(k) * bandWidthMult)
 * </pre>
 */
public final class CarryCurveModel {
    public static final double GRID_MIN = 0.80;
    public static final double GRID_MAX = 1.20;
    public static final double GRID_STEP = 0.01;
    /** Strikes outside this |ln(K/F)| window do not take part in the fit. */
    public static final double FIT_WINDOW = 0.15;
    /** Moneyness at which the wing half-width applies instead of the ATM half-width. */
    public static final double WING_K = 0.15;
    public static final long MAX_QUOTE_AGE_MS = 3_000;
    public static final int DEFAULT_MAX_SPREAD_TICKS = 40;
    public static final int DEFAULT_MIN_QUOTES = 5;
    public static final double MIN_VOL = 0.011;
    public static final double MAX_VOL = 5.0;
    public static final double MIN_BAND_MULT = 0.25;
    public static final double MAX_BAND_MULT = 3.0;
    public static final double MAX_PIVOT_SHIFT_VOL_PT = 20.0;
    public static final double MAX_THETA_VOL_PT = 20.0;

    public static final String BAND_OK = "OK";
    public static final String BAND_MISSING = "MISSING";
    public static final String BAND_STALE = "STALE";
    public static final String CURVE_OK = "OK";
    public static final String CURVE_INSUFFICIENT = "INSUFFICIENT";
    public static final String MARKET_OK = "OK";
    public static final String MARKET_STALE = "STALE";
    public static final String MARKET_NO_QUOTE = "NO_QUOTE";
    public static final String STATE_PENDING = "PENDING_CONFIRM";
    public static final String STATE_WATCHING = "WATCHING";
    public static final String STATE_BLOCKED = "BLOCKED";

    public static final String CHECK_QUOTE_FRESH = "QUOTE_FRESH";
    public static final String CHECK_TWO_SIDED = "TWO_SIDED";
    public static final String CHECK_SPREAD_OK = "SPREAD_OK";
    public static final String CHECK_IV_VALID = "IV_VALID";
    public static final String CHECK_CURVE_OK = "CURVE_OK";
    public static final String CHECK_BAND_OK = "BAND_OK";

    private static final double EPS = 1e-9;

    private CarryCurveModel() {
    }

    public record Option(String instrumentId, boolean call, double strike, double tickSize) {
    }

    public record Quote(double bid, double ask, int bidQty, int askQty, long ageMs) {
    }

    /** Band width published by the scheduled band task; {@code status} is OK / MISSING / STALE. */
    public record Band(String status, double halfWidthVolPt, double wingHalfWidthVolPt) {
        public static final Band MISSING = new Band(BAND_MISSING, 0, 0);
    }

    /** Trader override for one contract; a null field means "not overridden". */
    public record Override(Double thetaVolPt, Double bandWidthMult) {
    }

    /** Effective (or draft) parameters of one expiry month. */
    public record ExpiryParams(int expiry, double pivotShiftVolPt, Map<String, Override> contracts) {
        public ExpiryParams {
            contracts = contracts == null ? Map.of() : Map.copyOf(contracts);
        }

        public Override override(String instrumentId) {
            Override override = contracts.get(instrumentId);
            return override == null ? new Override(null, null) : override;
        }
    }

    /** The strategy's own working quotes on one contract; zero means none. */
    public record OurQuote(double bid, int bidQty, double ask, int askQty) {
    }

    /**
     * Everything one evaluation needs. {@code positions} maps instrument id to
     * the strategy's net quantity for this expiry's options and its underlying;
     * {@code ourQuotes} maps instrument id to the strategy's working quotes.
     */
    public record Input(ExpiryParams params, String underlyingId,
                        double forward, double underlyingBid, double underlyingAsk,
                        long underlyingAgeMs, double years, double rate,
                        Band band, int minQuotes, int maxSpreadTicks,
                        List<Option> options, Map<String, Quote> quotes,
                        Map<String, Integer> positions, Map<String, OurQuote> ourQuotes) {
        public Input withoutPositions() {
            return new Input(params, underlyingId, forward, underlyingBid, underlyingAsk,
                underlyingAgeMs, years, rate, band, minQuotes, maxSpreadTicks, options, quotes,
                null, Map.of());
        }
    }

    public record Fit(String status, int strikes, Double atmVol, Double skew, Double curvature) {
    }

    public record Contract(String instrumentId, String code, String callPut, double strike, Double k,
                           Double bid, Integer bidQty, Double ask, Integer askQty, Long ageMs,
                           Double bidIv, Double askIv,
                           Double baseThetaVolPt, double thetaOverrideVolPt, Double thetaVolPt,
                           double bandWidthMult,
                           Double modelVol, Double effectiveVol, Double theo,
                           Double buyCap, Double sellFloor, double tickSize,
                           Double ourBid, Integer ourBidQty, Double ourAsk, Integer ourAskQty,
                           Integer netQty, Double delta,
                           String opportunity, List<String> checks, List<String> failedChecks) {
    }

    public record Expiry(int expiry, String underlyingId, String expiryDate,
                         Double forwardMid, double yearsToExpiry,
                         String marketStatus, String curveStatus, String bandStatus,
                         String openState, List<String> blockReasons,
                         Fit model, double pivotShiftVolPt, Double effectiveAtmVol,
                         Band band,
                         double[] gridK, double[] gridModel, double[] gridEffective,
                         double[] gridBandLower, double[] gridBandUpper,
                         Double netDeltaLots, Integer buyOpportunities, Integer sellOpportunities,
                         List<Contract> contracts) {
    }

    public record DraftPreview(int expiry, String draftHash, double pivotShiftVolPt,
                               Double effectiveAtmVol, int movedCount,
                               List<String> movedContracts, double[] gridEffective) {
    }

    /**
     * SHFE metal options expire on the fifth-to-last trading day of the month
     * before the delivery month. Without a trading calendar this is an
     * estimate: last day of that month minus seven days.
     */
    public static String estimatedExpiryDate(int expiry) {
        YearMonth delivery = OptionPricing.expiryMonth(expiry);
        LocalDate estimated = delivery.minusMonths(1).atEndOfMonth().minusDays(7);
        return estimated.toString();
    }

    public static String code(boolean call, double strike) {
        return (call ? "C" : "P") + BigDecimal.valueOf(strike).stripTrailingZeros().toPlainString();
    }

    public static Expiry evaluate(Input in) {
        ExpiryParams params = in.params();
        String marketStatus = marketStatus(in);
        Fit fit = fit(in);
        boolean curveOk = CURVE_OK.equals(fit.status());
        boolean bandOk = in.band() != null && BAND_OK.equals(in.band().status());

        List<String> blockReasons = new ArrayList<>();
        if (MARKET_STALE.equals(marketStatus)) blockReasons.add("UNDERLYING_STALE");
        if (MARKET_NO_QUOTE.equals(marketStatus)) blockReasons.add("UNDERLYING_NO_QUOTE");
        if (!curveOk) blockReasons.add("CURVE_INSUFFICIENT");
        if (!bandOk) {
            blockReasons.add(in.band() != null && BAND_STALE.equals(in.band().status())
                ? "BAND_STALE" : "BAND_MISSING");
        }
        boolean blocked = !blockReasons.isEmpty();

        int size = gridSize();
        double[] gridK = new double[size];
        for (int i = 0; i < size; i++) {
            gridK[i] = Math.round((GRID_MIN + i * GRID_STEP) * 100d) / 100d;
        }
        double[] gridModel = curveOk ? new double[size] : null;
        double[] gridEffective = curveOk ? new double[size] : null;
        double[] gridLower = curveOk && bandOk ? new double[size] : null;
        double[] gridUpper = curveOk && bandOk ? new double[size] : null;
        if (curveOk) {
            for (int i = 0; i < size; i++) {
                double k = Math.log(gridK[i]);
                double model = modelVol(fit, k);
                gridModel[i] = round6(model);
                gridEffective[i] = round6(shifted(model, params.pivotShiftVolPt()));
                if (bandOk) {
                    double half = halfWidth(in.band(), k, 1.0) / 100d;
                    gridLower[i] = round6(model - half);
                    gridUpper[i] = round6(model + half);
                }
            }
        }

        List<Contract> contracts = new ArrayList<>();
        int buy = 0;
        int sell = 0;
        double netDelta = 0;
        boolean deltaKnown = curveOk && in.positions() != null;
        Integer underlyingNet = in.positions() == null ? null : in.positions().get(in.underlyingId());
        if (underlyingNet != null) netDelta += underlyingNet;
        for (Option option : in.options()) {
            Contract contract = contract(in, params, fit, option, blocked);
            contracts.add(contract);
            if (!blocked) {
                if ("BUY".equals(contract.opportunity())) buy++;
                if ("SELL".equals(contract.opportunity())) sell++;
            }
            if (deltaKnown && contract.netQty() != null && contract.netQty() != 0) {
                if (contract.delta() == null) {
                    deltaKnown = false;
                } else {
                    netDelta += contract.netQty() * contract.delta();
                }
            }
        }

        String openState = blocked ? STATE_BLOCKED
            : buy + sell > 0 ? STATE_PENDING : STATE_WATCHING;
        Double effectiveAtm = fit.atmVol() == null ? null
            : round6(shifted(fit.atmVol(), params.pivotShiftVolPt()));
        return new Expiry(params.expiry(), in.underlyingId(), estimatedExpiryDate(params.expiry()),
            in.forward() > 0 && Double.isFinite(in.forward()) ? round6(in.forward()) : null,
            round6(in.years()),
            marketStatus, fit.status(), bandStatus(in.band()), openState, List.copyOf(blockReasons),
            fit, params.pivotShiftVolPt(), effectiveAtm, in.band(),
            gridK, gridModel, gridEffective, gridLower, gridUpper,
            deltaKnown ? round4(netDelta) : null,
            blocked ? null : buy, blocked ? null : sell,
            List.copyOf(contracts));
    }

    /**
     * Impact of a draft relative to the effective view: a contract moves when
     * its theoretical price or either limit shifts by at least one tick.
     */
    public static DraftPreview preview(Input in, Expiry baseline, String draftHash,
                                       ExpiryParams draft) {
        Expiry draftView = evaluate(new Input(draft, in.underlyingId(), in.forward(),
            in.underlyingBid(), in.underlyingAsk(), in.underlyingAgeMs(), in.years(), in.rate(),
            in.band(), in.minQuotes(), in.maxSpreadTicks(), in.options(), in.quotes(),
            Map.of(), Map.of()));
        List<String> moved = new ArrayList<>();
        for (Contract draftContract : draftView.contracts()) {
            Contract current = baseline.contracts().stream()
                .filter(row -> row.instrumentId().equals(draftContract.instrumentId()))
                .findFirst().orElse(null);
            double tick = draftContract.tickSize() > 0 ? draftContract.tickSize() : EPS;
            if (moves(current == null ? null : current.theo(), draftContract.theo(), tick)
                || moves(current == null ? null : current.buyCap(), draftContract.buyCap(), tick)
                || moves(current == null ? null : current.sellFloor(),
                    draftContract.sellFloor(), tick)) {
                moved.add(draftContract.instrumentId());
            }
        }
        return new DraftPreview(draft.expiry(), draftHash, draft.pivotShiftVolPt(),
            draftView.effectiveAtmVol(), moved.size(), List.copyOf(moved),
            draftView.gridEffective());
    }

    private static Contract contract(Input in, ExpiryParams params, Fit fit, Option option,
                                     boolean blocked) {
        Quote quote = in.quotes().get(option.instrumentId());
        Double k = in.forward() > 0 && option.strike() > 0
            ? round6(Math.log(option.strike() / in.forward())) : null;
        boolean curveOk = CURVE_OK.equals(fit.status());
        Double modelVol = curveOk && k != null ? modelVol(fit, k) : null;
        Double baseTheta = modelVol == null ? null : round4((modelVol - fit.atmVol()) * 100d);

        Override override = params.override(option.instrumentId());
        double thetaOverride = clamp(override.thetaVolPt() == null ? 0 : override.thetaVolPt(),
            -MAX_THETA_VOL_PT, MAX_THETA_VOL_PT);
        double mult = clamp(override.bandWidthMult() == null ? 1 : override.bandWidthMult(),
            MIN_BAND_MULT, MAX_BAND_MULT);
        boolean bandOk = in.band() != null && BAND_OK.equals(in.band().status());

        Double effectiveVol = modelVol == null ? null
            : shifted(modelVol, params.pivotShiftVolPt() + thetaOverride);
        Double theo = effectiveVol == null ? null : price(in, option, effectiveVol);
        Double buyCap = null;
        Double sellFloor = null;
        if (theo != null && bandOk && k != null) {
            double half = halfWidth(in.band(), k, mult) / 100d;
            buyCap = price(in, option, effectiveVol - half);
            sellFloor = price(in, option, effectiveVol + half);
        }

        Double bid = quote == null ? null : positive(quote.bid());
        Double ask = quote == null ? null : positive(quote.ask());
        boolean twoSided = bid != null && ask != null && ask > bid;
        Double bidIv = twoSided ? impliedVol(in, option, bid) : null;
        Double askIv = twoSided ? impliedVol(in, option, ask) : null;

        List<String> checks = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        boolean fresh = quote != null && quote.ageMs() <= MAX_QUOTE_AGE_MS;
        boolean spreadOk = twoSided && (ask - bid)
            <= Math.max(1, in.maxSpreadTicks()) * Math.max(option.tickSize(), EPS) + EPS;
        boolean ivValid = bidIv != null && askIv != null;
        check(checks, failed, CHECK_QUOTE_FRESH, fresh);
        check(checks, failed, CHECK_TWO_SIDED, twoSided);
        check(checks, failed, CHECK_SPREAD_OK, spreadOk);
        check(checks, failed, CHECK_IV_VALID, ivValid);
        check(checks, failed, CHECK_CURVE_OK, curveOk);
        check(checks, failed, CHECK_BAND_OK, bandOk);

        String opportunity = null;
        if (!blocked && failed.isEmpty() && ask != null && bid != null && buyCap != null
            && sellFloor != null) {
            if (ask <= buyCap + EPS) opportunity = "BUY";
            else if (bid >= sellFloor - EPS) opportunity = "SELL";
        }

        OurQuote our = in.ourQuotes() == null ? null : in.ourQuotes().get(option.instrumentId());
        Integer netQty = in.positions() == null ? null
            : in.positions().getOrDefault(option.instrumentId(), 0);
        Double delta = effectiveVol == null ? null
            : round6(OptionPricing.greeks(in.forward(), option.strike(), in.years(), in.rate(),
                effectiveVol, option.call()).delta());
        return new Contract(option.instrumentId(), code(option.call(), option.strike()),
            option.call() ? "C" : "P", option.strike(), k,
            bid, quote == null || bid == null ? null : quote.bidQty(),
            ask, quote == null || ask == null ? null : quote.askQty(),
            quote == null ? null : Math.max(0, quote.ageMs()),
            bidIv, askIv, baseTheta, thetaOverride,
            baseTheta == null ? null : round4(baseTheta + thetaOverride), mult,
            modelVol == null ? null : round6(modelVol),
            effectiveVol == null ? null : round6(effectiveVol),
            theo, buyCap, sellFloor, option.tickSize(),
            our == null || our.bid() <= 0 ? null : round6(our.bid()),
            our == null || our.bid() <= 0 ? null : our.bidQty(),
            our == null || our.ask() <= 0 ? null : round6(our.ask()),
            our == null || our.ask() <= 0 ? null : our.askQty(),
            netQty, delta, opportunity, List.copyOf(checks), List.copyOf(failed));
    }

    static String marketStatus(Input in) {
        if (!(in.forward() > 0) || !(in.underlyingBid() > 0) || !(in.underlyingAsk() > 0)) {
            return MARKET_NO_QUOTE;
        }
        return in.underlyingAgeMs() > MAX_QUOTE_AGE_MS ? MARKET_STALE : MARKET_OK;
    }

    static Fit fit(Input in) {
        if (!(in.forward() > 0) || !(in.years() > 0)) {
            return new Fit(CURVE_INSUFFICIENT, 0, null, null, null);
        }
        // strike -> {sum(w*y), sum(w)}
        TreeMap<Double, double[]> points = new TreeMap<>();
        for (Option option : in.options()) {
            Quote quote = in.quotes().get(option.instrumentId());
            if (quote == null || quote.bid() <= 0 || quote.ask() <= 0 || quote.ask() <= quote.bid()
                || option.strike() <= 0) {
                continue;
            }
            double k = Math.log(option.strike() / in.forward());
            if (Math.abs(k) > FIT_WINDOW) continue;
            double mid = (quote.bid() + quote.ask()) / 2;
            double iv = OptionPricing.impliedVol(mid, in.forward(), option.strike(),
                in.years(), in.rate(), option.call());
            if (!usableVol(iv)) continue;
            double vega = OptionPricing.greeks(in.forward(), option.strike(), in.years(),
                in.rate(), iv, option.call()).vega();
            // Out-of-the-money quotes are the liquid side; tighter spreads and
            // higher vega carry more information.
            double weight = (option.call() == (option.strike() > in.forward()) ? 1.0 : 0.5)
                * vega / Math.max(quote.ask() - quote.bid(), Math.max(option.tickSize(), EPS));
            double[] point = points.computeIfAbsent(option.strike(), ignored -> new double[2]);
            point[0] += weight * iv;
            point[1] += weight;
        }
        int minQuotes = Math.max(1, in.minQuotes());
        if (points.size() < minQuotes) {
            return new Fit(CURVE_INSUFFICIENT, points.size(), null, null, null);
        }
        double[][] x = new double[points.size()][3];
        double[] y = new double[points.size()];
        double[] w = new double[points.size()];
        int row = 0;
        for (Map.Entry<Double, double[]> point : points.entrySet()) {
            double k = Math.log(point.getKey() / in.forward());
            x[row][0] = 1;
            x[row][1] = k;
            x[row][2] = k * k;
            y[row] = point.getValue()[0] / point.getValue()[1];
            w[row] = point.getValue()[1];
            row++;
        }
        double[] quadratic = solve(normal(x, y, w, 3));
        if (quadratic != null) {
            Fit fit = new Fit(CURVE_OK, points.size(), round6(quadratic[0]),
                round6(quadratic[1]), round6(quadratic[2]));
            if (acceptable(fit)) return fit;
        }
        double[] linear = solve(normal(x, y, w, 2));
        if (linear != null) {
            Fit fit = new Fit(CURVE_OK, points.size(), round6(linear[0]),
                round6(linear[1]), 0.0);
            if (acceptable(fit)) return fit;
        }
        double weighted = 0;
        double total = 0;
        for (int i = 0; i < w.length; i++) {
            weighted += w[i] * y[i];
            total += w[i];
        }
        double flat = weighted / total;
        return usableVol(flat)
            ? new Fit(CURVE_OK, points.size(), round6(flat), 0.0, 0.0)
            : new Fit(CURVE_INSUFFICIENT, points.size(), null, null, null);
    }

    /** A fit is usable when the whole displayed grid stays inside sane vol bounds. */
    private static boolean acceptable(Fit fit) {
        if (fit.atmVol() == null || !usableVol(fit.atmVol())) return false;
        if (fit.curvature() != null && fit.curvature() < -0.05) return false;
        for (int i = 0; i < gridSize(); i++) {
            if (!usableVol(modelVol(fit, Math.log(GRID_MIN + i * GRID_STEP)))) return false;
        }
        return true;
    }

    /** Weighted normal equations for a polynomial basis of the given degree. */
    static double[][] normal(double[][] x, double[] y, double[] w, int degree) {
        double[][] matrix = new double[degree][degree];
        double[] rhs = new double[degree];
        for (int row = 0; row < x.length; row++) {
            for (int i = 0; i < degree; i++) {
                rhs[i] += w[row] * x[row][i] * y[row];
                for (int j = 0; j < degree; j++) {
                    matrix[i][j] += w[row] * x[row][i] * x[row][j];
                }
            }
        }
        // The normal matrix is symmetric: matrix * coefficients = rhs.
        return concat(matrix, rhs);
    }

    private static double[][] concat(double[][] matrix, double[] rhs) {
        double[][] augmented = new double[matrix.length][matrix.length + 1];
        for (int i = 0; i < matrix.length; i++) {
            System.arraycopy(matrix[i], 0, augmented[i], 0, matrix.length);
            augmented[i][matrix.length] = rhs[i];
        }
        return augmented;
    }

    /** Gaussian elimination with partial pivoting; null when the system is singular. */
    static double[] solve(double[][] augmented) {
        int n = augmented.length;
        for (int column = 0; column < n; column++) {
            int pivot = column;
            for (int row = column + 1; row < n; row++) {
                if (Math.abs(augmented[row][column]) > Math.abs(augmented[pivot][column])) {
                    pivot = row;
                }
            }
            if (Math.abs(augmented[pivot][column]) < 1e-12) return null;
            double[] swap = augmented[column];
            augmented[column] = augmented[pivot];
            augmented[pivot] = swap;
            for (int row = column + 1; row < n; row++) {
                double factor = augmented[row][column] / augmented[column][column];
                for (int j = column; j <= n; j++) {
                    augmented[row][j] -= factor * augmented[column][j];
                }
            }
        }
        double[] out = new double[n];
        for (int row = n - 1; row >= 0; row--) {
            double sum = augmented[row][n];
            for (int j = row + 1; j < n; j++) {
                sum -= augmented[row][j] * out[j];
            }
            out[row] = sum / augmented[row][row];
        }
        return out;
    }

    static double modelVol(Fit fit, double k) {
        double curvature = fit.curvature() == null ? 0 : fit.curvature();
        double skew = fit.skew() == null ? 0 : fit.skew();
        return fit.atmVol() + skew * k + curvature * k * k;
    }

    static double shifted(double vol, double shiftVolPt) {
        return clamp(vol + clamp(shiftVolPt, -MAX_PIVOT_SHIFT_VOL_PT, MAX_PIVOT_SHIFT_VOL_PT) / 100d,
            MIN_VOL, MAX_VOL);
    }

    /** Band half-width in vol points at moneyness {@code k}, scaled by the contract multiplier. */
    static double halfWidth(Band band, double k, double multiplier) {
        double atm = Math.max(0, band.halfWidthVolPt());
        double wing = Math.max(atm, band.wingHalfWidthVolPt());
        double reach = Math.min(1, Math.abs(k) / WING_K);
        return (atm + (wing - atm) * reach) * multiplier;
    }

    private static Double price(Input in, Option option, double vol) {
        if (!(in.years() > 0) || !(in.forward() > 0) || option.strike() <= 0 || !usableVol(vol)) {
            return null;
        }
        return round6(OptionPricing.price(in.forward(), option.strike(), in.years(), in.rate(),
            vol, option.call()));
    }

    private static Double impliedVol(Input in, Option option, double priceValue) {
        if (!(in.years() > 0) || !(in.forward() > 0) || option.strike() <= 0) return null;
        double iv = OptionPricing.impliedVol(priceValue, in.forward(), option.strike(),
            in.years(), in.rate(), option.call());
        return usableVol(iv) ? round6(iv) : null;
    }

    private static boolean moves(Double before, Double after, double tick) {
        if (before == null || after == null) return before == null && after == null ? false : true;
        return Math.abs(after - before) >= tick - EPS;
    }

    private static void check(List<String> checks, List<String> failed, String name, boolean ok) {
        if (ok) {
            checks.add(name);
        } else {
            failed.add(name);
        }
    }

    private static String bandStatus(Band band) {
        if (band == null) return BAND_MISSING;
        return BAND_OK.equals(band.status()) || BAND_STALE.equals(band.status())
            ? band.status() : BAND_MISSING;
    }

    private static Double positive(double value) {
        return Double.isFinite(value) && value > 0 ? value : null;
    }

    private static boolean usableVol(double vol) {
        return Double.isFinite(vol) && vol >= MIN_VOL && vol <= MAX_VOL;
    }

    static int gridSize() {
        return (int) Math.round((GRID_MAX - GRID_MIN) / GRID_STEP) + 1;
    }

    private static double clamp(double value, double min, double max) {
        return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : 0;
    }

    private static double round6(double value) {
        return Math.round(value * 1e6) / 1e6;
    }

    private static double round4(double value) {
        return Math.round(value * 1e4) / 1e4;
    }
}
