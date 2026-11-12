package com.quantlink.fin.control.indicator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Canonical spec, hash and opaque indicatorId for Indicator V2. */
public final class IndicatorCanonicalizer {
    private static final char[] CROCKFORD =
        "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();
    private static final ObjectMapper MAPPER = new ObjectMapper()
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    public record Canonical(String serialized, String specHash, String indicatorId) {
    }

    private IndicatorCanonicalizer() {
    }

    public static Canonical ema(String counterpartyId, String exchange, String instrumentId,
                                String timeframe, int period) {
        if (counterpartyId == null || counterpartyId.isBlank()) {
            throw new IllegalArgumentException("counterpartyId is required");
        }
        if (exchange == null || exchange.isBlank()) {
            throw new IllegalArgumentException("exchange is required");
        }
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new IllegalArgumentException("instrumentId is required");
        }
        if (!"1m".equals(timeframe) && !"1d".equals(timeframe)) {
            throw new IllegalArgumentException("timeframe must be 1m or 1d");
        }
        if (period < 1) throw new IllegalArgumentException("period must be > 0");

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("counterpartyId", counterpartyId);
        spec.put("exchange", exchange);
        spec.put("instrumentId", instrumentId);
        spec.put("operatorCode", "EMA");
        spec.put("operatorVersion", 1);
        spec.put("params", Map.of("period", period));
        spec.put("timeframe", timeframe);
        try {
            String serialized = MAPPER.writeValueAsString(spec);
            byte[] hash = sha256(serialized.getBytes(StandardCharsets.UTF_8));
            String hex = java.util.HexFormat.of().formatHex(hash);
            return new Canonical(serialized, hex, "ik1_" + base32(hash));
        } catch (Exception ex) {
            throw new IllegalStateException("canonical spec failed", ex);
        }
    }

    public static String sha256Hex(byte[] data) {
        return java.util.HexFormat.of().formatHex(sha256(data));
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String base32(byte[] bytes) {
        StringBuilder out = new StringBuilder(26);
        int buffer = 0;
        int bits = 0;
        for (byte b : bytes) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(CROCKFORD[(buffer >>> (bits - 5)) & 0x1f]);
                bits -= 5;
            }
        }
        if (bits > 0) out.append(CROCKFORD[(buffer << (5 - bits)) & 0x1f]);
        return out.substring(0, 26);
    }
}
