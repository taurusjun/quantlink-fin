package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ExecutionMapper;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Simplified execution model: one ORS instance = one venue = one account.
 * A runtime agent hosts at most one active ORS instance.
 */
@RestController
@RequestMapping("/api/v1/execution")
public class ExecutionController {
    private static final String[] AGENT_COLUMNS = {
        "agent_id", "display_name", "hostname", "endpoint", "agent_version", "status",
        "boot_id", "last_heartbeat", "load_json", "capabilities"
    };
    private static final String[] ORS_INSTANCE_COLUMNS = {
        "ors_id", "agent_id", "venue_id", "venue_name", "account_id", "account_name",
        "adapter_kind", "process_key", "status", "pid", "started_at", "error",
        "fencing_token", "order_channel", "order_stream", "cancel_channel", "cancel_stream",
        "update_channel", "update_stream", "trade_channel", "trade_stream",
        "md_channel", "md_stream", "position_channel", "position_stream", "session_channel", "session_stream",
        "login_status", "login_at", "last_heartbeat", "updated_at"
    };
    private static final String[] STRATEGY_BINDING_COLUMNS = {
        "binding_id", "agent_id", "ors_id", "strategy_id", "strategy_name",
        "strategy_version", "status", "process_key"
    };
    private static final String[] RUNTIME_INSTANCE_COLUMNS = {
        "instance_id", "strategy_id", "actual_version", "status", "pid",
        "last_heartbeat", "updated_at"
    };
    private static final String[] DEPLOYMENT_COLUMNS = {
        "deployment_id", "strategy_id", "strategy_name", "strategy_version",
        "target_ors_id", "target_agent_id", "account_id", "generation",
        "desired_state", "actual_state", "status", "ack_at", "error",
        "created_at", "updated_at"
    };
    private static final String[] CONTEXT_COLUMNS = {
        "ors_id", "account_id", "account_name", "venue_id", "venue_name", "agent_id",
        "status", "fencing_token", "order_channel", "order_stream", "cancel_channel",
        "cancel_stream", "update_channel", "update_stream", "trade_channel", "trade_stream",
        "md_channel", "md_stream", "position_channel", "position_stream"
    };
    private static final String[] AGENT_SUMMARY_COLUMNS = {
        "agent_id", "display_name", "hostname", "status", "last_heartbeat", "agent_version"
    };

    private final ExecutionMapper mapper;

    public ExecutionController(ExecutionMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping("/topology")
    public Map<String, Object> topology() {
        List<Map<String, Object>> agents = withResponseColumns(
            mapper.listAgents(), AGENT_COLUMNS);
        List<Map<String, Object>> orsInstances = withResponseColumns(
            mapper.listOrsInstances(), ORS_INSTANCE_COLUMNS);
        List<Map<String, Object>> strategyBindings = withResponseColumns(
            mapper.listStrategyBindings(), STRATEGY_BINDING_COLUMNS);
        List<Map<String, Object>> runtimeInstances = withResponseColumns(
            mapper.listRuntimeInstances(), RUNTIME_INSTANCE_COLUMNS);
        List<Map<String, Object>> deployments = withResponseColumns(
            mapper.listDeployments(), DEPLOYMENT_COLUMNS);

        Map<String, Object> invariants = new LinkedHashMap<>();
        invariants.put("duplicateActiveAccounts",
            count(mapper.countDuplicateActiveAccounts()));
        invariants.put("duplicateActiveAgents",
            count(mapper.countDuplicateActiveAgents()));
        invariants.put("duplicateActiveOrderStreams",
            count(mapper.countDuplicateActiveOrderStreams()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", Instant.now().toString());
        out.put("phase", "ORS_SIMPLIFIED_MODEL");
        out.put("agents", agents);
        out.put("orsInstances", orsInstances);
        out.put("strategyBindings", strategyBindings);
        out.put("runtimeInstances", runtimeInstances);
        out.put("deployments", deployments);
        out.put("invariants", invariants);
        return out;
    }

    private static int count(Integer value) {
        return value == null ? 0 : value;
    }

    private Map<String, Object> requireOrs(String orsId) {
        Map<String, Object> row = mapper.findOrs(orsId);
        if (row == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown ORS: " + orsId);
        }
        return row;
    }

    public record OrsRequest(String orsId, String agentId, String venueId, String accountId,
                             String adapterKind, String processKey, String status,
                             Long fencingToken,
                             String orderChannel, Integer orderStream,
                             String cancelChannel, Integer cancelStream,
                             String updateChannel, Integer updateStream,
                             String tradeChannel, Integer tradeStream,
                             String mdChannel, Integer mdStream,
                             String positionChannel, Integer positionStream) {
    }

    public record PositionRow(String instrumentId, int longQty, int shortQty,
                              int todayLong, int todayShort,
                              int yesterdayLong, int yesterdayShort, double avgPrice) {
    }

    public record PositionSnapshotRequest(List<PositionRow> positions) {
    }

    @PostMapping("/ors/{orsId}/positions")
    @Transactional
    public Map<String, Object> replacePositions(@PathVariable String orsId,
                                                @RequestBody PositionSnapshotRequest request) {
        Map<String, Object> row = requireOrs(orsId);
        String accountId = String.valueOf(row.get("account_id"));
        mapper.insertPositionHistory(accountId, orsId);
        mapper.deletePositions(accountId);
        int count = 0;
        for (PositionRow position : request.positions() == null ? List.<PositionRow>of() : request.positions()) {
            mapper.upsertPosition(accountId, position.instrumentId(), position.longQty(),
                position.shortQty(), position.todayLong(), position.todayShort(),
                position.yesterdayLong(), position.yesterdayShort(), position.avgPrice());
            count++;
        }
        return Map.of("orsId", orsId, "accountId", accountId, "positions", count);
    }

    @PostMapping("/ors")
    @Transactional
    public Map<String, Object> upsertOrs(@RequestBody OrsRequest request) {
        if (request.orsId() == null || request.orsId().isBlank()
            || request.agentId() == null || request.agentId().isBlank()
            || request.venueId() == null || request.venueId().isBlank()
            || request.accountId() == null || request.accountId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "orsId, agentId, venueId and accountId are required");
        }
        String accountVenue = mapper.findAccountVenue(request.accountId());
        if (accountVenue == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "unknown account: " + request.accountId());
        }
        if (!request.venueId().equals(accountVenue)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "account.venue_id does not match request.venueId");
        }
        String adapterKind = normalizeAdapterKind(request.adapterKind());
        String channel = "aeron:ipc";
        String orderChannel = channel(request.orderChannel(), channel);
        String cancelChannel = channel(request.cancelChannel(), channel);
        String updateChannel = channel(request.updateChannel(), channel);
        String tradeChannel = channel(request.tradeChannel(), channel);
        String mdChannel = channel(request.mdChannel(), channel);
        String positionChannel = channel(request.positionChannel(), channel);
        int orderStream = stream(request.orderStream());
        int cancelStream = stream(request.cancelStream());
        int updateStream = stream(request.updateStream());
        int tradeStream = stream(request.tradeStream());
        int positionStream = stream(request.positionStream());
        int conflicts = mapper.countActiveStreamConflicts(
            request.orsId(), orderChannel, orderStream, cancelChannel, cancelStream,
            updateChannel, updateStream, tradeChannel, tradeStream,
            positionChannel, positionStream);
        if (conflicts > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "stream writer conflict for venue/account route");
        }
        try {
            mapper.upsertOrs(request.orsId(), request.agentId(), request.venueId(),
                request.accountId(), adapterKind,
                request.processKey() == null ? "" : request.processKey(),
                request.status() == null ? "STOPPED" : request.status(),
                request.fencingToken() == null ? 0 : request.fencingToken(),
                orderChannel, orderStream,
                cancelChannel, cancelStream,
                updateChannel, updateStream,
                tradeChannel, tradeStream,
                mdChannel, stream(request.mdStream()),
                positionChannel, positionStream);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS conflicts with account/agent/venue: " + ex.getMostSpecificCause().getMessage());
        }
        return Map.of("orsId", request.orsId(), "registered", true);
    }

    private static String channel(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int stream(Integer value) {
        return value == null ? 0 : value;
    }

    private static String normalizeAdapterKind(String value) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "adapterKind is required");
        }
        return switch (value) {
            case "CTP", "CTP_CPP" -> "CTP";
            case "SIM", "SIM_JAVA" -> "SIM";
            case "REPLAY", "REPLAY_JAVA" -> "REPLAY";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "unsupported adapterKind: " + value);
        };
    }

    @GetMapping("/contexts")
    public List<Map<String, Object>> contexts() {
        return withResponseColumns(mapper.listContexts(), CONTEXT_COLUMNS);
    }

    @GetMapping("/agents")
    public List<Map<String, Object>> agents() {
        return withResponseColumns(mapper.listAgentSummaries(), AGENT_SUMMARY_COLUMNS);
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> {
            Map<String, Object> ordered = new LinkedHashMap<>();
            for (String column : columns) {
                ordered.put(column, row.get(column));
            }
            return ordered;
        }).toList();
    }
}
