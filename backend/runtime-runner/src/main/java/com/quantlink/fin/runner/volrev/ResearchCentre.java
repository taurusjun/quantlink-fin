package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The research's own centre frames (tools/market-data/export_research_centre.py), replayed in
 * place of {@link ChainCenter} so the engine can be compared with the research trade by trade.
 *
 * <p>It follows the research's lookup ({@code DCenter._idx}): the latest frame at or before the
 * time, and before a day's first frame that day's first frame. The second rule looks up to a
 * minute ahead; it exists only to reproduce the research, never in the live runner.</p>
 */
final class ResearchCentre {
    private final List<SurfaceCenter.View> views;
    private int next;
    private LocalDate day;

    private ResearchCentre(List<SurfaceCenter.View> views) {
        this.views = views;
    }

    static ResearchCentre read(Path csv) throws IOException {
        List<SurfaceCenter.View> views = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            String[] header = reader.readLine().split(",");
            int ncen = 0;
            int nbk = 0;
            for (String column : header) {
                if (column.startsWith("cen_")) ncen++;
                if (column.startsWith("slag_")) nbk++;
            }
            LocalDate seed = null;
            String line;
            while ((line = reader.readLine()) != null) {
                String[] cells = line.split(",");
                LocalDate tradingDay = LocalDate.parse(cells[0], DateTimeFormatter.BASIC_ISO_DATE);
                if (seed == null) seed = tradingDay;
                int at = 5;
                double[] center = values(cells, at, ncen);
                double[] sLag = values(cells, at + ncen, nbk);
                double[] sLoo = values(cells, at + ncen + nbk, nbk);
                views.add(new SurfaceCenter.View(Long.parseLong(cells[1]), tradingDay, Double.parseDouble(cells[3]),
                    Double.parseDouble(cells[2]), center, new BandProfile(Double.parseDouble(cells[4]), sLag, sLoo),
                    seed, true, Integer.MAX_VALUE, StrikeOffsets.NONE));
            }
        }
        return new ResearchCentre(views);
    }

    /** The frame to use at {@code nowMs} of {@code tradingDay}, or null when it has not changed. */
    SurfaceCenter.View at(LocalDate tradingDay, long nowMs) {
        SurfaceCenter.View found = null;
        if (!tradingDay.equals(day)) {
            day = tradingDay;
            while (next < views.size() && views.get(next).tradingDay().isBefore(tradingDay)) next++;
            if (next < views.size() && views.get(next).tradingDay().equals(tradingDay)) found = views.get(next);
        }
        while (next + 1 < views.size() && views.get(next + 1).tradingDay().equals(tradingDay)
            && views.get(next + 1).atMs() <= nowMs) {
            found = views.get(++next);
        }
        return found;
    }

    private static double[] values(String[] cells, int from, int count) {
        return Arrays.stream(cells, from, from + count).mapToDouble(Double::parseDouble).toArray();
    }
}
