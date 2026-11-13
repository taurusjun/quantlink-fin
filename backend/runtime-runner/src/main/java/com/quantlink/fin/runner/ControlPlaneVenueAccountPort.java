package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.VenuePorts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Snapshot-only VenueAccountPort backed by the control plane. It is intended
 * for bootstrap/reconciliation, never for the strategy hot path.
 */
public final class ControlPlaneVenueAccountPort implements VenuePorts.VenueAccountPort {
    private final ControlPlaneClient client;
    private final String venueId;
    private final String accountId;

    public ControlPlaneVenueAccountPort(ControlPlaneClient client, String venueId, String accountId) {
        this.client = java.util.Objects.requireNonNull(client, "client");
        this.venueId = requireText(venueId, "venueId");
        this.accountId = requireText(accountId, "accountId");
    }

    @Override
    public VenuePorts.Snapshot<VenuePorts.AccountSnapshot> account(String requestVenue,
                                                                   String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            Map<String, Object> snapshot = client.riskSnapshot();
            Object available = snapshot.get("available");
            double value = available instanceof Number number ? number.doubleValue() : 0;
            Instant asOf = Instant.now();
            return new VenuePorts.Snapshot<>(
                new VenuePorts.AccountSnapshot(accountId, 0, value, asOf),
                asOf, available == null);
        } catch (Exception ex) {
            Instant asOf = Instant.now();
            return new VenuePorts.Snapshot<>(
                new VenuePorts.AccountSnapshot(accountId, 0, 0, asOf), asOf, true);
        }
    }

    @Override
    public VenuePorts.Snapshot<List<VenuePorts.PositionSnapshot>> positions(
        String requestVenue, String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            List<VenuePorts.PositionSnapshot> out = new ArrayList<>();
            for (ControlPlaneClient.Position position : client.positions()) {
                int net = position.netQty();
                out.add(new VenuePorts.PositionSnapshot(accountId, position.instrumentId(),
                    Math.max(0, net), Math.max(0, -net), position.avgPrice()));
            }
            Instant asOf = Instant.now();
            return new VenuePorts.Snapshot<>(List.copyOf(out), asOf, false);
        } catch (Exception ex) {
            Instant asOf = Instant.now();
            return new VenuePorts.Snapshot<>(List.of(), asOf, true);
        }
    }

    private void requireIdentity(String requestVenue, String requestAccount) {
        if (!venueId.equals(requestVenue) || !accountId.equals(requestAccount)) {
            throw new IllegalArgumentException("venue/account mismatch");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }
}
