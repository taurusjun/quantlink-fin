package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.EmergencyMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.control.market.ScopedQuoteService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent MANUAL book surface. It only reads/acts on books whose
 * book_type is MANUAL; strategy and unassigned books are deliberately absent.
 */
@RestController
@RequestMapping("/api/v1/manual-book")
public class ManualBookController {
    private final StrategyCenterMapper mapper;
    private final AccountAccessService access;
    private final EmergencyMapper emergency;
    private final ManualOrderPublisher publisher;
    private final AuditMapper audit;
    private final ScopedQuoteService quotes;
    private final AeronOrderMapper orders;

    public ManualBookController(StrategyCenterMapper mapper, AccountAccessService access,
                                EmergencyMapper emergency, ManualOrderPublisher publisher,
                                AuditMapper audit, ScopedQuoteService quotes,
                                AeronOrderMapper orders) {
        this.mapper = mapper;
        this.access = access;
        this.emergency = emergency;
        this.publisher = publisher;
        this.audit = audit;
        this.quotes = quotes;
        this.orders = orders;
    }

    @GetMapping("/quote")
    public Map<String, Object> quote(@RequestParam String accountId,
                                     @RequestParam String instrumentId,
                                     Authentication authentication) {
        String user = authentication == null ? null : authentication.getName();
        access.requireRead(user, accountId);
        MarketDataService.Tick tick = quotes.forAccount(accountId, instrumentId);
        if (tick == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "scoped quote not found for " + accountId + "/" + instrumentId);
        }
        Map<String, Object> quote = new LinkedHashMap<>();
        quote.put("counterpartyId", orders.findCounterpartyForAccount(accountId));
        quote.put("exchange", orders.findExchange(instrumentId));
        quote.put("instrumentId", tick.instrumentId());
        quote.put("lastPrice", tick.lastPrice());
        quote.put("bidPrice", tick.bidPrice());
        quote.put("askPrice", tick.askPrice());
        quote.put("bidQty", tick.bidQty());
        quote.put("askQty", tick.askQty());
        quote.put("changePct", tick.changePct());
        quote.put("timestampMs", tick.timestampMs());
        quote.put("source", tick.source());
        return quote;
    }

    @GetMapping
    public Map<String, Object> overview(Authentication authentication) {
        String user = authentication == null ? null : authentication.getName();
        List<String> allowed = allowedAccounts(user);
        List<Map<String, Object>> books = rows(mapper.listBooks(allowed)).stream()
            .filter(row -> "MANUAL".equalsIgnoreCase(String.valueOf(row.get("book_type"))))
            .toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", Instant.now().toString());
        out.put("books", books);
        out.put("positions", rows(mapper.manualBookPositions(allowed)));
        out.put("orders", rows(mapper.manualBookOrders(allowed)));
        out.put("trades", rows(mapper.manualBookTrades(allowed)));
        return out;
    }

    @PostMapping("/orders/{clientOrderId}/cancel")
    public Map<String, Object> cancel(@PathVariable long clientOrderId,
                                      Authentication authentication, Principal principal) {
        Map<String, Object> order = mapper.findOrderWithBook(clientOrderId);
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown order");
        }
        if (!"MANUAL".equalsIgnoreCase(String.valueOf(order.get("book_type")))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "order is not in the MANUAL book");
        }
        String user = authentication == null ? null : authentication.getName();
        String accountId = String.valueOf(order.get("account_id"));
        access.requireTrade(user, accountId);
        String status = String.valueOf(order.get("status")).toUpperCase();
        if (!List.of("NEW", "OPEN", "PARTIAL", "SENT", "CANCEL_REQUESTED",
            "ACK_TIMEOUT", "CANCEL_FAILED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "order is not cancelable: " + status);
        }
        ManualOrderPublisher.Result result = publisher.publishCancel(
            clientOrderId, accountId, String.valueOf(order.get("instrument_id")));
        String next = result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
        emergency.updateOrderStatus(next, clientOrderId);
        audit.insert(principal == null ? "system" : principal.getName(),
            "MANUAL_BOOK_CANCEL", String.valueOf(clientOrderId),
            "{\"published\":" + result.published() + "}");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clientOrderId", clientOrderId);
        out.put("status", next);
        out.put("published", result.published());
        out.put("aeronPosition", result.position());
        return out;
    }

    private List<String> allowedAccounts(String username) {
        if (username == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        if (mapper.userIsAdmin(username) > 0) return null;
        List<String> allowed = mapper.allowedAccountIds(username);
        if (allowed == null || allowed.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "no account permission");
        }
        return allowed;
    }

    private static List<Map<String, Object>> rows(List<Map<String, Object>> input) {
        return input == null ? List.of() : input;
    }
}
