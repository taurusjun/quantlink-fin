package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.TradingMapper;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Resolves the venue for an order from the account binding and the venue
 * registry. Core code never branches on a venue id; aliases exist only for
 * legacy UI input and are mapped through venue_type.
 */
@Service
public class VenueResolver {
    public record ResolvedVenue(String id, String venueType, boolean enabled, boolean simulated) {
    }

    private final TradingMapper mapper;

    public VenueResolver(TradingMapper mapper) {
        this.mapper = mapper;
    }

    public ResolvedVenue resolve(String requestedVenue, String accountId) {
        String id = requestedVenue == null || requestedVenue.isBlank()
            ? mapper.findAccountVenue(accountId)
            : canonical(requestedVenue.trim().toUpperCase());
        if (id == null || id.isBlank()) return null;
        List<Map<String, Object>> rows = mapper.findVenue(id);
        if (rows.isEmpty()) return null;
        Map<String, Object> row = rows.get(0);
        String type = String.valueOf(row.get("venue_type"));
        boolean simulated = "SIM".equalsIgnoreCase(type) || "REPLAY".equalsIgnoreCase(type);
        return new ResolvedVenue(id, type, Boolean.TRUE.equals(row.get("enabled")), simulated);
    }

    public boolean isSimulated(String requestedVenue, String accountId) {
        ResolvedVenue venue = resolve(requestedVenue, accountId);
        return venue != null && venue.simulated();
    }

    private String canonical(String requested) {
        return switch (requested) {
            case "CTP" -> firstOfType("CTP", requested);
            case "SIM", "SIMLOCAL" -> firstOfType("SIM", requested);
            case "REPLAY" -> firstOfType("REPLAY", requested);
            case "GUOSHENG" -> "SIMGUOSHENG";
            default -> requested;
        };
    }

    private String firstOfType(String venueType, String fallback) {
        String id = mapper.findVenueByType(venueType);
        return id == null || id.isBlank() ? fallback : id;
    }
}
