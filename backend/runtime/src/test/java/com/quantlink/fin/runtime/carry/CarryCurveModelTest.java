package com.quantlink.fin.runtime.carry;

import com.quantlink.fin.runtime.carry.CarryCurveModel.Band;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Expiry;
import com.quantlink.fin.runtime.carry.CarryCurveModel.ExpiryParams;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Input;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Option;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Override;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Quote;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarryCurveModelTest {
    private static final double FORWARD = 14_000;
    private static final double YEARS = 0.14;
    private static final double RATE = 0.02;
    private static final double TICK = 0.5;
    private static final double STRIKE_STEP = 500;
    private static final Band BAND = new Band(CarryCurveModel.BAND_OK, 1.2, 1.9);

    @Test
    void fitsTheModelCurveFromMarketImppliedVols() {
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, 1.0, Map.of(), 0));

        assertEquals(CarryCurveModel.CURVE_OK, expiry.curveStatus());
        assertEquals(0.25, expiry.model().atmVol(), 1e-3);
        assertEquals(-0.10, expiry.model().skew(), 5e-3);
        assertEquals(0.40, expiry.model().curvature(), 0.02);
        assertEquals(41, expiry.gridK().length);
        assertEquals(0.25, expiry.gridModel()[20], 1e-3);
        assertEquals(expiry.model().atmVol(), expiry.effectiveAtmVol());
        // The base band brackets the model curve symmetrically at the money.
        assertEquals(expiry.gridModel()[20] - 0.012, expiry.gridBandLower()[20], 1e-6);
        assertEquals(expiry.gridModel()[20] + 0.012, expiry.gridBandUpper()[20], 1e-6);
        assertTrue(expiry.gridBandUpper()[0] - expiry.gridModel()[0] > 0.012, "wing band is wider");
    }

    @Test
    void pivotShiftMovesTheWholeMonthAndThetaMovesOneContract() {
        String target = "ag2702C14000";
        String other = "ag2702P13500";
        ExpiryParams params = new ExpiryParams(2702, 0.5, Map.of(
            target, new Override(0.3, null)));
        Expiry plain = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, 1.0, Map.of(), 0));
        Expiry shifted = CarryCurveModel.evaluate(input(params, BAND, 1.0, Map.of(), 0));

        assertEquals(plain.model().atmVol() + 0.005, shifted.effectiveAtmVol(), 1e-6);
        CarryCurveModel.Contract plainTarget = contract(plain, target);
        CarryCurveModel.Contract shiftedTarget = contract(shifted, target);
        assertEquals(plainTarget.modelVol() + 0.008, shiftedTarget.effectiveVol(), 1e-6);
        assertEquals(0.0, plainTarget.thetaOverrideVolPt());
        assertEquals(0.3, shiftedTarget.thetaOverrideVolPt());
        assertEquals(plainTarget.baseThetaVolPt() + 0.3, shiftedTarget.thetaVolPt(), 1e-6);
        assertTrue(shiftedTarget.theo() > plainTarget.theo());
        // The other contract only receives the month-level shift.
        CarryCurveModel.Contract plainOther = contract(plain, other);
        assertEquals(contract(shifted, other).effectiveVol() - plainOther.modelVol(), 0.005, 1e-6);
        assertEquals(0.0, contract(shifted, other).thetaOverrideVolPt());
    }

    @Test
    void narrowBandMultiplierPullsTheLimitsTowardTheoretical() {
        String target = "ag2702C14000";
        Expiry normal = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, 1.0, Map.of(), 0));
        Expiry narrowed = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0,
            Map.of(target, new Override(null, 0.5))), BAND, 1.0, Map.of(), 0));

        CarryCurveModel.Contract base = contract(normal, target);
        CarryCurveModel.Contract attack = contract(narrowed, target);
        assertEquals(0.5, attack.bandWidthMult());
        assertTrue(attack.buyCap() > base.buyCap());
        assertTrue(attack.sellFloor() < base.sellFloor());
        assertEquals(base.theo(), attack.theo(), 1e-9);
        assertEquals(3.0, CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0,
            Map.of(target, new Override(null, 99.0))), BAND, 1.0, Map.of(), 0))
            .contracts().stream().filter(row -> row.instrumentId().equals(target))
            .findFirst().orElseThrow().bandWidthMult(), "multiplier is capped");
    }

    @Test
    void missingBandBlocksOpeningAndHidesOpportunities() {
        Map<String, Quote> cheap = chainQuotes(1.0, 0);
        cheap.put("ag2702C14000", priced("ag2702C14000", 1.0, -0.05));
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            Band.MISSING, cheap, Map.of()));

        assertEquals(CarryCurveModel.BAND_MISSING, expiry.bandStatus());
        assertEquals(CarryCurveModel.STATE_BLOCKED, expiry.openState());
        assertEquals(List.of("BAND_MISSING"), expiry.blockReasons());
        assertNull(expiry.buyOpportunities());
        assertNull(expiry.sellOpportunities());
        CarryCurveModel.Contract contract = contract(expiry, "ag2702C14000");
        assertNull(contract.opportunity());
        assertNull(contract.buyCap());
        assertNull(expiry.gridBandLower());
        assertEquals(List.of(CarryCurveModel.CHECK_BAND_OK), contract.failedChecks());
    }

    @Test
    void cheapAskIsABuyCandidateAndRichBidIsASellCandidate() {
        Map<String, Quote> quotes = chainQuotes(1.0, 0);
        quotes.put("ag2702C14000", priced("ag2702C14000", 1.0, -0.05));
        quotes.put("ag2702P13500", priced("ag2702P13500", 1.0, 0.05));
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, quotes, Map.of()));

        assertEquals(CarryCurveModel.STATE_PENDING, expiry.openState());
        assertEquals(1, expiry.buyOpportunities());
        assertEquals(1, expiry.sellOpportunities());
        CarryCurveModel.Contract buy = contract(expiry, "ag2702C14000");
        assertEquals("BUY", buy.opportunity());
        assertTrue(buy.ask() <= buy.buyCap());
        assertTrue(buy.buyCap() < buy.theo());
        assertEquals(6, buy.checks().size());
        assertTrue(buy.failedChecks().isEmpty());
        CarryCurveModel.Contract sell = contract(expiry, "ag2702P13500");
        assertEquals("SELL", sell.opportunity());
        assertTrue(sell.bid() >= sell.sellFloor());
        assertTrue(sell.sellFloor() > sell.theo());
        assertNull(contract(expiry, "ag2702C14500").opportunity());
        assertEquals("C14000", buy.code());
        assertEquals("P13500", sell.code());
    }

    @Test
    void staleQuotesFailTheMarketChecks() {
        Map<String, Quote> quotes = chainQuotes(1.0, 0);
        Quote cheap = priced("ag2702C14000", 1.0, -0.05);
        quotes.put("ag2702C14000", new Quote(cheap.bid(), cheap.ask(), 4, 6, 9_000));
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, quotes, Map.of()));

        assertEquals(CarryCurveModel.MARKET_OK, expiry.marketStatus());
        CarryCurveModel.Contract contract = contract(expiry, "ag2702C14000");
        assertEquals(List.of(CarryCurveModel.CHECK_QUOTE_FRESH), contract.failedChecks());
        assertNull(contract.opportunity());
        assertEquals(CarryCurveModel.STATE_WATCHING, expiry.openState());
        assertEquals(0, expiry.buyOpportunities());
    }

    @Test
    void staleUnderlyingBlocksTheExpiry() {
        Input input = new Input(new ExpiryParams(2702, 0, Map.of()), "ag2702", FORWARD,
            FORWARD - 1, FORWARD + 1, 10_000, YEARS, RATE, BAND, 5, 40,
            options(), chainQuotes(1.0, 0), Map.of(),
            Map.of("ag2702C14000", new CarryCurveModel.OurQuote(100, 2, 0, 0)));
        Expiry expiry = CarryCurveModel.evaluate(input);

        assertEquals(100.0, contract(expiry, "ag2702C14000").ourBid());
        assertEquals(2, contract(expiry, "ag2702C14000").ourBidQty());
        assertNull(contract(expiry, "ag2702C14000").ourAsk());
        assertNull(contract(expiry, "ag2702C14500").ourBid());
        assertEquals(CarryCurveModel.MARKET_STALE, expiry.marketStatus());
        assertEquals(List.of("UNDERLYING_STALE"), expiry.blockReasons());
        assertEquals(CarryCurveModel.STATE_BLOCKED, expiry.openState());
    }

    @Test
    void tooFewStrikesLeavesTheCurveUnfitted() {
        Map<String, Quote> quotes = new LinkedHashMap<>();
        int added = 0;
        for (Option option : options()) {
            if (added++ < 4) quotes.put(option.instrumentId(), priced(option.instrumentId(), 1.0, 0));
        }
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, quotes, Map.of()));

        assertEquals(CarryCurveModel.CURVE_INSUFFICIENT, expiry.curveStatus());
        assertNull(expiry.model().atmVol());
        assertNull(expiry.gridModel());
        assertNull(contract(expiry, options().get(0).instrumentId()).theo());
        assertTrue(expiry.blockReasons().contains("CURVE_INSUFFICIENT"));
    }

    @Test
    void netDeltaAddsOptionDeltasAndTheUnderlyingLot() {
        Expiry expiry = CarryCurveModel.evaluate(input(new ExpiryParams(2702, 0, Map.of()),
            BAND, 1.0, Map.of("ag2702C14000", 2, "ag2702P14000", -1, "ag2702", 1), 0));

        double expected = 2 * contract(expiry, "ag2702C14000").delta()
            - contract(expiry, "ag2702P14000").delta() + 1;
        assertEquals(expected, expiry.netDeltaLots(), 1e-4);
        assertEquals(2, contract(expiry, "ag2702C14000").netQty());
        assertNull(CarryCurveModel.evaluate(new Input(new ExpiryParams(2702, 0, Map.of()),
            "ag2702", FORWARD, FORWARD - 1, FORWARD + 1, 0, YEARS, RATE, BAND, 5, 40,
            options(), chainQuotes(1.0, 0), null, Map.of())).netDeltaLots(),
            "no position feed, no delta");
    }

    @Test
    void previewCountsContractsWhosePriceOrLimitsMoveAtLeastOneTick() {
        ExpiryParams effective = new ExpiryParams(2702, 0.5, Map.of());
        Input input = input(effective, BAND, 1.0, Map.of(), 0);
        Expiry baseline = CarryCurveModel.evaluate(input);

        CarryCurveModel.DraftPreview preview = CarryCurveModel.preview(input, baseline, "hash-1",
            new ExpiryParams(2702, 0.7, Map.of()));
        assertEquals(baseline.effectiveAtmVol() + 0.002, preview.effectiveAtmVol(), 1e-6);
        assertEquals(0.7, preview.pivotShiftVolPt());
        assertEquals(41, preview.gridEffective().length);
        assertFalse(preview.movedContracts().isEmpty());
        assertEquals(preview.movedCount(), preview.movedContracts().size());

        CarryCurveModel.DraftPreview unchanged = CarryCurveModel.preview(input, baseline, "hash-2",
            effective);
        assertEquals(0, unchanged.movedCount());
        assertArrayEquals(baseline.gridEffective(), unchanged.gridEffective());
    }

    @Test
    void expiryDateFollowsTheShfeMetalRule() {
        assertEquals("2027-01-24", CarryCurveModel.estimatedExpiryDate(2702));
        assertEquals("C14000", CarryCurveModel.code(true, 14_000));
        assertEquals("P14050", CarryCurveModel.code(false, 14_050));
    }

    private static CarryCurveModel.Contract contract(Expiry expiry, String instrumentId) {
        return expiry.contracts().stream().filter(row -> row.instrumentId().equals(instrumentId))
            .findFirst().orElseThrow();
    }

    private static Input input(ExpiryParams params, Band band, Map<String, Quote> quotes,
                               Map<String, Integer> positions) {
        return new Input(params, "ag2702", FORWARD, FORWARD - 1, FORWARD + 1, 0,
            YEARS, RATE, band, 5, 40, options(), quotes, positions, Map.of());
    }

    private static Input input(ExpiryParams params, Band band, double quoteScale,
                               Map<String, Integer> positions, long ageMs) {
        return new Input(params, "ag2702", FORWARD, FORWARD - 1, FORWARD + 1, ageMs,
            YEARS, RATE, band, 5, 40, options(), chainQuotes(quoteScale, ageMs), positions,
            Map.of());
    }

    private static List<Option> options() {
        List<Option> options = new ArrayList<>();
        for (int strike = 12_000; strike <= 16_000; strike += STRIKE_STEP) {
            options.add(new Option("ag2702C" + strike, true, strike, TICK));
            options.add(new Option("ag2702P" + strike, false, strike, TICK));
        }
        return options;
    }

    /** True smile: 25% ATM with a put skew and convex wings. */
    static double trueVol(double strike) {
        double k = Math.log(strike / FORWARD);
        return 0.25 - 0.10 * k + 0.40 * k * k;
    }

    static Quote priced(String instrumentId, double spreadScale, double volShift) {
        boolean call = instrumentId.contains("C");
        double strike = Double.parseDouble(instrumentId.substring(7));
        double vol = trueVol(strike) + volShift;
        double theo = OptionPricing.price(FORWARD, strike, YEARS, RATE, vol, call);
        double half = 2 * TICK * spreadScale;
        return new Quote(Math.max(TICK, theo - half), theo + half, 8, 5, 120);
    }

    private static Map<String, Quote> chainQuotes(double spreadScale, long ageMs) {
        Map<String, Quote> quotes = new LinkedHashMap<>();
        for (Option option : options()) {
            Quote quote = priced(option.instrumentId(), spreadScale, 0);
            quotes.put(option.instrumentId(), new Quote(quote.bid(), quote.ask(),
                quote.bidQty(), quote.askQty(), ageMs));
        }
        return quotes;
    }
}
