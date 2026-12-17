package com.quantlink.fin.runner.panel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Expiry dates read from the venue's instrument master.
 *
 * <p>The rows below are shaped like the real {@code tbinstrument_info} export:
 * comma separated, one row per strike, and the product spelled differently by
 * each exchange — {@code ag_o} for SHFE, {@code MAA} for CZCE, plain letters for
 * futures. The point of the class is that these dates are stated by the venue
 * rather than derived, because deriving them goes wrong outside SHFE.</p>
 */
class InstrumentMasterTest {
    private static final String HEADER =
        "trading_day,instrument_id,exchange_id,product_id,product_class,expire_date,strike_price,options_type";

    private InstrumentMaster loadRows(String... rows) throws Exception {
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (String row : rows) text.append(row).append('\n');
        return loadText(text.toString());
    }

    private InstrumentMaster loadText(String text) throws Exception {
        Path file = Files.createTempFile("master", ".csv");
        Files.writeString(file, text, StandardCharsets.UTF_8);
        try {
            return InstrumentMaster.load(file);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void everyExchangeKeepsItsOwnExpiryForTheSameMonth() throws Exception {
        // the same 2701 month expires on three different days
        InstrumentMaster master = loadRows(
            "2026-12-02,ag2701C10000,SHFE,ag_o,2,2026-12-25,10000,1",
            "2026-12-02,MA701C2400,CZCE,MAC,2,2026-12-11,2400,1",
            "2026-12-02,i2511-C-620,DCE,i_o,2,2026-12-16,620,1",
            "2026-12-02,lc2702-C-100000,GFEX,lc_o,2,2027-01-08,100000,1");
        assertEquals(LocalDate.of(2026, 12, 25), master.expiry("ag", 2701));
        assertEquals(LocalDate.of(2026, 12, 11), master.expiry("ma", 2701));
        assertEquals(LocalDate.of(2026, 12, 16), master.expiry("i", 2511));
        assertEquals(LocalDate.of(2027, 1, 8), master.expiry("lc", 2702));
    }

    @Test
    void theOptionTickIsReadPerProductAndMonth() throws Exception {
        InstrumentMaster master = loadText(
            "trading_day,instrument_id,exchange_id,product_id,product_class,expire_date,strike_price,options_type,price_tick\n"
                + "2026-12-02,au2702C600,SHFE,au_o,2,2027-01-25,600,1,0.02\n"
                + "2026-12-02,au2702P600,SHFE,au_p,2,2027-01-25,600,2,0.02\n"
                // the futures row has its own, coarser tick: it is not the options'
                + "2026-12-02,au2702,SHFE,au,1,2027-02-15,0,,0.05\n"
                + "2026-12-02,i2511-C-620,DCE,i_o,2,2026-12-16,620,1,0.1\n");
        assertEquals(0.02, master.optionTick("au", 2702));
        assertEquals(0.1, master.optionTick("i", 2511));
        assertTrue(Double.isNaN(master.optionTick("ag", 2702)), "a month the master does not list");
    }

    @Test
    void anExportWithoutPriceTickHasNoOptionTick() throws Exception {
        InstrumentMaster master = loadRows("2026-12-02,ag2701C10000,SHFE,ag_o,2,2026-12-25,10000,1");
        assertTrue(Double.isNaN(master.optionTick("ag", 2701)));
    }

    @Test
    void theSameMonthIsOneDateNoMatterHowManyStrikes() throws Exception {
        InstrumentMaster master = loadRows(
            "2026-12-02,ag2701C10000,SHFE,ag_o,2,2026-12-25,10000,1",
            "2026-12-02,ag2701C10100,SHFE,ag_o,2,2026-12-25,10100,1",
            "2026-12-02,ag2701P10000,SHFE,ag_p,2,2026-12-25,10000,2");
        assertEquals(LocalDate.of(2026, 12, 25), master.expiry("ag", 2701));
    }

    @Test
    void anExpiredMonthIsNotListedAsStillLive() throws Exception {
        // lc2701 was already past when the snapshot was taken
        InstrumentMaster master = loadRows(
            "2026-12-02,lc2701-C-100000,GFEX,lc_o,2,2026-12-07,100000,1",
            "2026-12-02,lc2702-C-100000,GFEX,lc_o,2,2027-01-08,100000,1");
        assertEquals(LocalDate.of(2026, 12, 7), master.expiry("lc", 2701));
        assertEquals(LocalDate.of(2027, 1, 8), master.expiry("lc", 2702));
    }

    @Test
    void aMonthTheMasterDoesNotListIsMissedOnPurpose() throws Exception {
        InstrumentMaster master = loadRows(
            "2026-12-02,ag2701C10000,SHFE,ag_o,2,2026-12-25,10000,1");
        assertTrue(master.has("ag", 2701));
        assertFalse(master.has("ag", 2702));
        assertNull(master.expiry("ag", 2702));
        // and an unknown product misses too
        assertFalse(master.has("zz", 2701));
    }

    @Test
    void aFuturesRowWithoutExpiryIsSkipped() throws Exception {
        InstrumentMaster master = loadRows(
            "2026-12-02,ag2701,SHFE,ag,1,,0,0",
            "2026-12-02,ag2701C10000,SHFE,ag_o,2,2026-12-25,10000,1");
        assertTrue(master.has("ag", 2701));
        assertEquals(LocalDate.of(2026, 12, 25), master.expiry("ag", 2701));
    }

    @Test
    void thePipeSeparatedSchemaDumpIsReadToo() throws Exception {
        InstrumentMaster master = loadText(
            "trading_day|instrument_id|exchange_id|product_id|product_class|expire_date\n"
                + "2026-12-02|ag2701C10000|SHFE|ag_o|2|2026-12-25\n");
        assertEquals(LocalDate.of(2026, 12, 25), master.expiry("ag", 2701));
    }

    @Test
    void theProductCodeIsReducedToItsLetters() {
        // 'ag_o' -> ag, 'ag_p' -> ag, CZCE's 'MAC'/'MAP' -> ma, plain 'ag' -> ag
        assertEquals("ag", InstrumentMaster.productOf("ag_o", "ag2701C10000"));
        assertEquals("ag", InstrumentMaster.productOf("ag_p", "ag2701P10000"));
        assertEquals("ma", InstrumentMaster.productOf("MAC", "MA701C2400"));
        assertEquals("ma", InstrumentMaster.productOf("MAP", "MA701P2400"));
        assertEquals("lc", InstrumentMaster.productOf("lc_o", "lc2702-C-100000"));
        // the deep-in-the-money products keep their two letters
        assertEquals("jm", InstrumentMaster.productOf("jm_o", "jm2701-C-800"));
    }

    @Test
    void theThreeDigitMonthBecomesTheFourDigitForm() {
        assertEquals(2701, InstrumentMaster.monthOf("MA701C2400"));
        assertEquals(2701, InstrumentMaster.monthOf("ag2701C10000"));
        assertEquals(2511, InstrumentMaster.monthOf("i2511-C-620"));
        assertEquals(2701, InstrumentMaster.monthOf("MA701"));
        assertNull(InstrumentMaster.monthOf("SPD SR511&SR607"));
    }

    @Test
    void anEmptyFileIsAnEmptyMasterRatherThanAnError(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("empty.csv");
        Files.writeString(file, HEADER + "\n", StandardCharsets.UTF_8);
        InstrumentMaster master = InstrumentMaster.load(file);
        assertEquals(0, master.products());
        assertFalse(master.has("ag", 2701));
    }

    @Test
    void anEmptyMasterAnswersNothingSoTheCallerFallsBack() {
        InstrumentMaster empty = InstrumentMaster.empty();
        assertEquals(0, empty.products());
        assertNull(empty.expiry("ag", 2701));
    }
}
