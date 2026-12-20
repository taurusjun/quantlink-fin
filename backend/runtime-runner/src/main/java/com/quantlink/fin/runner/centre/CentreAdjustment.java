package com.quantlink.fin.runner.centre;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * One confirmed version of a chain's manual centre adjustment (docs/architecture/33 §5.1):
 * an IV offset per strike, the same for call and put, strikes not listed at 0.
 *
 * <p>An overlay only: the centre service publishes it beside the fitted centre and never
 * feeds it back into the EWMA, so once it expires or is reset the next frame
 * is the fitted centre again, with nothing left behind.</p>
 *
 * @param expiryDay the last trading day it is in force for {@link Kind#DAY_CLOSE}; null for {@link Kind#PERIOD}
 */
public record CentreAdjustment(String chainId, long revision, NavigableMap<Double, Double> offsets, Kind kind,
                               LocalDate expiryDay) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum Kind {
        /** through the close of {@code expiryDay}: the night session after it is the next trading day */
        DAY_CLOSE,
        /** as long as the chain: the next month is another chain and starts unadjusted */
        PERIOD
    }

    public CentreAdjustment {
        if (revision <= 0) throw new IllegalArgumentException("revision must be positive");
        offsets = new TreeMap<>(offsets);
        if ((kind == Kind.DAY_CLOSE) != (expiryDay != null)) {
            throw new IllegalArgumentException("a DAY_CLOSE adjustment needs its day, a PERIOD one has none");
        }
    }

    /** In force for frames of {@code tradingDay}. */
    public boolean inForce(LocalDate tradingDay) {
        return kind == Kind.PERIOD || (tradingDay != null && !tradingDay.isAfter(expiryDay));
    }

    /**
     * The knots the frame carries: every non-zero offset and the chain's strikes on either side
     * of it at 0, so an offset fades to nothing by the next strike (33 §5.1). Only these travel,
     * so the frame stays small however many strikes the chain lists.
     *
     * @param strikes every strike of the chain; an offset's strike not among them counts too
     */
    public StrikeOffsets knots(Collection<Double> strikes) {
        TreeSet<Double> all = new TreeSet<>(strikes);
        all.addAll(offsets.keySet());
        List<Double> list = new ArrayList<>(all);
        List<Double> keptStrikes = new ArrayList<>();
        List<Double> keptOffsets = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            double offset = offsets.getOrDefault(list.get(i), 0.0);
            boolean near = offset != 0
                || (i > 0 && offsets.getOrDefault(list.get(i - 1), 0.0) != 0)
                || (i + 1 < list.size() && offsets.getOrDefault(list.get(i + 1), 0.0) != 0);
            if (near) {
                keptStrikes.add(list.get(i));
                keptOffsets.add(offset);
            }
        }
        double[] k = new double[keptStrikes.size()];
        double[] o = new double[k.length];
        for (int i = 0; i < k.length; i++) {
            k[i] = keptStrikes.get(i);
            o[i] = keptOffsets.get(i);
        }
        return new StrikeOffsets(k, o);
    }

    /** {@code view} carrying this adjustment; its fitted centre and band are untouched. */
    public SurfaceCenter.View apply(SurfaceCenter.View view, Collection<Double> strikes) {
        return view.withAdjust(knots(strikes));
    }

    /** The control plane's version view ({@code /api/v1/option-panel/centre-adjustments}) or a local file. */
    public static CentreAdjustment parse(JsonNode node) {
        NavigableMap<Double, Double> offsets = new TreeMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = node.path("offsets").fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            offsets.put(Double.parseDouble(entry.getKey()), entry.getValue().asDouble());
        }
        String day = node.path("expiryDay").asText("");
        return new CentreAdjustment(node.path("chainId").asText(), node.path("revision").asLong(), offsets,
            Kind.valueOf(node.path("expiryKind").asText()), day.isBlank() || "null".equals(day) ? null
                : LocalDate.parse(day.length() > 10 ? day.substring(0, 10) : day));
    }

    public ObjectNode toJson() {
        ObjectNode out = JSON.createObjectNode();
        out.put("chainId", chainId);
        out.put("revision", revision);
        ObjectNode map = out.putObject("offsets");
        offsets.forEach((strike, offset) -> map.put(strike == Math.rint(strike)
            ? String.valueOf(strike.longValue()) : String.valueOf(strike), offset));
        out.put("expiryKind", kind.name());
        if (expiryDay == null) out.putNull("expiryDay");
        else out.put("expiryDay", expiryDay.toString());
        return out;
    }
}
