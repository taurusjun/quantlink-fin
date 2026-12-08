package com.quantlink.fin.control.market;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CarryBandTaskTest {
    @Test
    void bandTaskWritesNoBandUntilEnoughDaysExist() {
        assertNull(CarryBandTask.CarryBandStat.band(List.of(0.20, 0.30)));
        assertNull(CarryBandTask.CarryBandStat.band(List.of()));

        double[] band = CarryBandTask.CarryBandStat.band(List.of(0.26, 0.24, 0.25));
        assertEquals(0.6, band[0], 1e-9, "narrow history keeps the minimum width");
        assertEquals(0.96, band[1], 1e-9);
        assertEquals(0.244, band[2], 1e-9);
        assertEquals(0.256, band[3], 1e-9);

        double[] wide = CarryBandTask.CarryBandStat.band(List.of(0.22, 0.30, 0.24, 0.26));
        assertEquals(2.2, wide[0], 1e-9, "(P80 - P20) / 2 in vol points");
        assertEquals(3.52, wide[1], 1e-9);
        assertEquals(0.232, wide[2], 1e-9);
        assertEquals(0.276, wide[3], 1e-9);
    }
}
