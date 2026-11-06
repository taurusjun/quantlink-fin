package com.quantlink.fin.ors;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InstrumentRegistryTest {
    @Test
    void optionChainIsSortedAndSeparatedByUnderlying() {
        InstrumentRegistry registry = new InstrumentRegistry();
        registry.add(future("au2612", "SHFE", "au"));
        registry.add(option("au2612C920", "SHFE", "au", "au2612", 202612, 920, "C"));
        registry.add(option("au2612P900", "SHFE", "au", "au2612", 202612, 900, "P"));
        registry.add(option("au2612C900", "SHFE", "au", "au2612", 202612, 900, "C"));
        registry.add(option("ad2605C26200", "DCE", "ad", "ad2605", 202605, 26200, "C"));

        List<InstrumentRegistry.Instrument> chain = registry.optionChain("au2612");
        assertEquals(3, chain.size());
        assertEquals("au2612C900", chain.get(0).id());
        assertEquals("au2612P900", chain.get(1).id());
        assertEquals("au2612C920", chain.get(2).id());
        assertEquals(1, registry.exchangeInstruments("DCE").size());
    }

    @Test
    void rejectsDuplicateInstrument() {
        InstrumentRegistry registry = new InstrumentRegistry();
        registry.add(future("au2612", "SHFE", "au"));
        assertThrows(IllegalArgumentException.class, () -> registry.add(future("au2612", "SHFE", "au")));
    }

    static InstrumentRegistry.Instrument future(String id, String exchange, String product) {
        return new InstrumentRegistry.Instrument(id, exchange, product, InstrumentRegistry.Type.FUTURE,
            null, 0, 0, null, 1000, 0.02, 1);
    }

    static InstrumentRegistry.Instrument option(String id, String exchange, String product,
                                                String underlying, int expiry, double strike, String callPut) {
        return new InstrumentRegistry.Instrument(id, exchange, product, InstrumentRegistry.Type.OPTION,
            underlying, expiry, strike, callPut, 1000, 0.02, 1);
    }
}
