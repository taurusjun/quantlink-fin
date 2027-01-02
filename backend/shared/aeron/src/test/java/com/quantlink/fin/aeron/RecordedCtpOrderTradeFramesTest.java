package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.TradeV2Decoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordedCtpOrderTradeFramesTest {
    @Test
    void decodesRecordedCtpOrderAndTradeFrames() throws Exception {
        Set<String> orderVenues = new HashSet<>();
        Set<String> tradeVenues = new HashSet<>();
        Map<String, String> accounts = new HashMap<>();
        int orderFrames = 0;
        int tradeFrames = 0;

        try (InputStream raw = getClass().getResourceAsStream("/ctp-order-trade.bin")) {
            assertTrue(raw != null, "missing recorded CTP order/trade fixture");
            DataInputStream in = new DataInputStream(raw);
            while (in.available() >= 8) {
                int stream;
                int length;
                byte[] bytes;
                try {
                    stream = in.readInt();
                    length = in.readInt();
                    if (length <= 0 || length > 1_000_000) break;
                    bytes = new byte[length];
                    in.readFully(bytes);
                } catch (EOFException truncated) {
                    break;
                }
                UnsafeBuffer buffer = new UnsafeBuffer(bytes);
                int template = new MessageHeaderDecoder().wrap(buffer, 0).templateId();
                if (template == OrderUpdateV2Decoder.TEMPLATE_ID) {
                    OrderUpdateV2Decoder d = new OrderUpdateV2Decoder()
                        .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
                    if (d.clientOrderId() == 0) continue;
                    orderFrames++;
                    OrderUpdateEnvelope envelope =
                        VenueExecutionCodec.toOrderUpdateEnvelope(d);
                    String venue = envelope.venueId().trim();
                    if (!venue.isEmpty()) orderVenues.add(venue);
                    String account = envelope.accountId().trim();
                    if (!account.isEmpty()) accounts.put(account, venue);
                    assertEquals(venue, d.counterpartyId().trim());
                    assertEquals(account, d.accountId().trim());
                    assertEquals(d.clientOrderId(), envelope.clientOrderId());
                    assertEquals(d.status().name(), envelope.status());
                } else if (template == TradeV2Decoder.TEMPLATE_ID) {
                    TradeV2Decoder d = new TradeV2Decoder()
                        .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
                    if (d.tradeId().trim().isEmpty()) continue;
                    tradeFrames++;
                    TradeEnvelope envelope = VenueExecutionCodec.toTradeEnvelope(d);
                    String venue = envelope.venueId().trim();
                    if (!venue.isEmpty()) tradeVenues.add(venue);
                    assertFalse(d.tradeId().trim().isEmpty());
                    assertEquals(d.tradeId(), envelope.tradeId());
                    assertEquals(d.counterpartyId(), envelope.venueId());
                    assertEquals(d.accountId(), envelope.accountId());
                    assertEquals(d.side().name(), envelope.side());
                }
            }
        }

        assertTrue(orderFrames >= 2, "expected CTP order updates from both venues");
        assertTrue(tradeFrames >= 1, "expected at least one CTP trade");
        assertTrue(orderVenues.contains("SIMNOW"), "missing SimNow order frame");
        assertTrue(orderVenues.contains("SIMGUOSHENG"), "missing SimGuosheng order frame");
        assertEquals("SIMNOW", accounts.get("TEST-001"));
        assertEquals("SIMGUOSHENG", accounts.get("TEST-GUOSHENG"));
        assertTrue(tradeVenues.contains("SIMNOW") || tradeVenues.contains("SIMGUOSHENG"));
    }
}
