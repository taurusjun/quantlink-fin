package com.quantlink.fin.control.market;

import com.quantlink.fin.aeron.VenuePorts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Production view of venue descriptors backed by venue_configs + ORS rows. */
@Service
public class VenueRegistryService implements VenuePorts.VenueRegistryPort {
    private final JdbcTemplate jdbc;

    public VenueRegistryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<VenuePorts.VenueDescriptor> list() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT v.id, v.venue_type, v.enabled, o.ors_id, o.adapter_kind,
                   o.md_stream, o.order_stream, o.cancel_stream, o.update_stream,
                   o.trade_stream, o.position_stream, o.session_stream, o.account_stream,
                   o.order_snapshot_stream, o.trade_snapshot_stream
            FROM venue_configs v
            LEFT JOIN ors_instances o ON o.venue_id=v.id
            ORDER BY v.sort_order, v.id
            """);
        Map<String, Set<VenuePorts.Capability>> byVenue = new java.util.LinkedHashMap<>();
        Map<String, String> typeByVenue = new java.util.LinkedHashMap<>();
        Map<String, String> adapterByVenue = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String venue = String.valueOf(row.get("id"));
            Set<VenuePorts.Capability> caps =
                byVenue.computeIfAbsent(venue, ignored -> new LinkedHashSet<>());
            typeByVenue.putIfAbsent(venue, String.valueOf(row.get("venue_type")));
            if (row.get("adapter_kind") != null) {
                adapterByVenue.putIfAbsent(venue, String.valueOf(row.get("adapter_kind")));
            }
            if (!Boolean.TRUE.equals(row.get("enabled"))) continue;
            if (positive(row.get("md_stream"))) caps.add(VenuePorts.Capability.MD);
            if (positive(row.get("order_stream"))) caps.add(VenuePorts.Capability.ORDER);
            if (positive(row.get("cancel_stream"))) caps.add(VenuePorts.Capability.CANCEL);
            if (positive(row.get("update_stream"))) caps.add(VenuePorts.Capability.ORDER);
            if (positive(row.get("trade_stream"))) caps.add(VenuePorts.Capability.TRADE);
            if (positive(row.get("position_stream"))) caps.add(VenuePorts.Capability.POSITION);
            if (positive(row.get("session_stream"))) caps.add(VenuePorts.Capability.HEALTH);
            if (positive(row.get("account_stream"))) caps.add(VenuePorts.Capability.ACCOUNT);
            if (positive(row.get("order_snapshot_stream"))) caps.add(VenuePorts.Capability.ORDER_SNAPSHOT);
            if (positive(row.get("trade_snapshot_stream"))) caps.add(VenuePorts.Capability.TRADE_SNAPSHOT);
            String type = String.valueOf(row.get("venue_type"));
            if ("REPLAY".equalsIgnoreCase(type)) caps.add(VenuePorts.Capability.REPLAY);
        }
        List<VenuePorts.VenueDescriptor> out = new ArrayList<>();
        byVenue.forEach((venue, caps) -> out.add(new VenuePorts.VenueDescriptor(
            venue,
            "REPLAY".equalsIgnoreCase(typeByVenue.get(venue)) ? "REPLAY" : "SHADOW",
            adapterByVenue.getOrDefault(venue, "UNKNOWN"),
            caps)));
        return out;
    }

    @Override
    public List<VenuePorts.VenueDescriptor> list(VenuePorts.Capability capability) {
        return list().stream()
            .filter(descriptor -> descriptor.capabilities().contains(capability))
            .toList();
    }

    @Override
    public VenuePorts.VenueDescriptor require(String venueId) {
        return new VenuePorts.InMemoryRegistry(list()).require(venueId);
    }

    private static boolean positive(Object value) {
        return value instanceof Number n && n.intValue() > 0;
    }
}
