package com.quantlink.fin.venue;

import com.quantlink.fin.runtime.carry.CarryCurveModel;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Band;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Expiry;
import com.quantlink.fin.runtime.carry.CarryCurveModel.ExpiryParams;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Input;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Option;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Quote;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimOptionChainTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final long NOW = 1_800_000_000_000L;
    /** Same smile as the seed: 25.5% ATM, put skew, convex wings. */
    private static final SimOptionChain.Spec AG = SimOptionChain.Spec.parse(
        "ag2702:2702:0.255:-0.12:0.35:500:9:0.5");

    @Test
    void specParsesAndValidates() {
        assertEquals("ag2702", AG.underlyingId());
        assertEquals(2702, AG.expiry());
        assertEquals(0.255, AG.baseIv());
        assertEquals("SHFE", AG.exchange());
        assertEquals("cu2702", SimOptionChain.Spec.parse("cu2702:2702:0.19:0:0.2:2000:9:5:SHFE")
            .underlyingId());
        assertEquals(5, SimOptionChain.Spec.parse("cu2702:2702:0.19:0:0.2:2000:9:5").tickSize());
        assertThrows(IllegalArgumentException.class, () -> SimOptionChain.Spec.parse("ag2702:2702"));
        assertThrows(IllegalArgumentException.class,
            () -> SimOptionChain.Spec.parse("ag2702:2702:0:0:0:500:9:0.5"));
        assertThrows(IllegalArgumentException.class,
            () -> SimOptionChain.Spec.parse("ag2702:2713:0.25:0:0:500:9:0.5"));
    }

    @Test
    void strikeGridMatchesTheInstrumentIdConventionOfTheSeed() {
        SimOptionChain chain = AG.centered(14_000);

        assertEquals(18, chain.legs().length);
        assertEquals("ag2702C12000", chain.legs()[0].instrumentId());
        assertEquals("ag2702P12000", chain.legs()[1].instrumentId());
        assertEquals("ag2702C16000", chain.legs()[16].instrumentId());
        assertTrue(chain.legs()[0].call());
        assertEquals(14_000, chain.legs()[8].strike());
        assertEquals(java.time.temporal.ChronoUnit.DAYS.between(TODAY,
            java.time.LocalDate.of(2027, 1, 24)) / 365.0, chain.years(TODAY), 1e-9,
            "expiry is estimated as 2027-01-24");
        assertEquals(0.0, chain.years(LocalDate.of(2027, 3, 1)), "expired chain stops quoting");
        assertThrows(IllegalArgumentException.class, () -> AG.centered(0));
        assertThrows(IllegalArgumentException.class,
            () -> SimOptionChain.Spec.parse("ag2702:2702:0.25:0:0:500000:9:0.5").centered(14_000));
    }

    @Test
    void quotesRoundTripToTheVolatilityModel() {
        SimOptionChain chain = AG.centered(14_000);
        double forward = 14_040;
        double years = chain.years(TODAY);
        // A period in which the ATM call is neither the cheap nor the rich leg.
        int cheap = SimOptionChain.dislocated(chain.legs().length, NOW);
        int rich = (cheap + chain.legs().length / 2) % chain.legs().length;

        for (int leg = 0; leg < chain.legs().length; leg++) {
            SimOptionChain.Leg option = chain.legs()[leg];
            SimOptionChain.Quote quote = chain.quote(leg, forward, years, NOW);
            assertTrue(quote.ask() > quote.bid());
            assertEquals(quote.bid() * 2, Math.round(quote.bid() * 2), "aligned to the 0.5 tick");
            assertEquals(quote.ask() * 2, Math.round(quote.ask() * 2), "aligned to the 0.5 tick");
            assertTrue(quote.ask() - quote.bid() <= 2.5);
            if (leg == cheap || leg == rich) continue;
            double recovered = OptionPricing.impliedVol((quote.bid() + quote.ask()) / 2,
                forward, option.strike(), years, SimOptionChain.RATE, option.call());
            assertEquals(chain.vol(leg, forward, NOW), recovered, 1e-3,
                "mid implied vol is the model vol of " + option.instrumentId());
        }
        assertTrue(chain.vol(cheap, forward, NOW) < chain.vol(rich, forward, NOW),
            "one cheap and one rich contract create candidates");
    }

    @Test
    void theCarryRunnerFindsCandidatesInTheVenueQuotes() {
        SimOptionChain chain = AG.centered(14_000);
        double forward = 14_040;
        double years = chain.years(TODAY);
        List<Option> options = new ArrayList<>();
        Map<String, Quote> quotes = new LinkedHashMap<>();
        for (int leg = 0; leg < chain.legs().length; leg++) {
            SimOptionChain.Leg legOption = chain.legs()[leg];
            SimOptionChain.Quote quote = chain.quote(leg, forward, years, NOW);
            options.add(new Option(legOption.instrumentId(), legOption.call(),
                legOption.strike(), 0.5));
            quotes.put(legOption.instrumentId(), new Quote(quote.bid(), quote.ask(), 8, 5, 100));
        }

        Expiry expiry = CarryCurveModel.evaluate(new Input(
            new ExpiryParams(2702, 0, Map.of()), "ag2702", forward, forward - 1, forward + 1,
            100, years, SimOptionChain.RATE, new Band(CarryCurveModel.BAND_OK, 1.2, 1.9),
            5, 40, options, quotes, Map.of(), Map.of()));

        assertEquals(CarryCurveModel.CURVE_OK, expiry.curveStatus());
        assertEquals(CarryCurveModel.STATE_PENDING, expiry.openState());
        assertTrue(expiry.buyOpportunities() >= 1, "the cheap contract is a buy candidate");
        assertTrue(expiry.sellOpportunities() >= 1, "the rich contract is a sell candidate");
    }
}
