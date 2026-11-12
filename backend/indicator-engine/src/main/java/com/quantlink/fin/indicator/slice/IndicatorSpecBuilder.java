package com.quantlink.fin.indicator.slice;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Builds the canonical indicator identity for the vertical slice.
 *
 * <p>The canonical bytes are authoritative. indicatorId is an opaque
 * {@code ik1_} + 26-character Crockford Base32 value derived from those
 * bytes; callers must not rebuild it from display fields.</p>
 */
public final class IndicatorSpecBuilder {
    private static final char[] CROCKFORD =
        "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();

    private IndicatorSpecBuilder() {
    }

    public static IndicatorSpec ema(String counterpartyId, String exchange,
                                    String instrumentId, String timeframe, int period) {
        Objects.requireNonNull(counterpartyId, "counterpartyId");
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(instrumentId, "instrumentId");
        Objects.requireNonNull(timeframe, "timeframe");
        if (period < 1) throw new IllegalArgumentException("period must be > 0");
        String canonical = canonicalEma(counterpartyId, exchange, instrumentId, timeframe, period);
        String id = "ik1_" + base32(sha256(canonical));
        return new IndicatorSpec(id, counterpartyId, exchange, instrumentId, timeframe, period);
    }

    public static String canonicalEma(String counterpartyId, String exchange,
                                      String instrumentId, String timeframe, int period) {
        return "{\"counterpartyId\":\"" + escape(counterpartyId)
            + "\",\"exchange\":\"" + escape(exchange)
            + "\",\"instrumentId\":\"" + escape(instrumentId)
            + "\",\"operatorCode\":\"EMA\",\"operatorVersion\":1"
            + ",\"params\":{\"period\":" + period + "}"
            + ",\"timeframe\":\"" + escape(timeframe) + "\"}";
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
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
        if (bits > 0) {
            out.append(CROCKFORD[(buffer << (5 - bits)) & 0x1f]);
        }
        return out.substring(0, 26);
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
