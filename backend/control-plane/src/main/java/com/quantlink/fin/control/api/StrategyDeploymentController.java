package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.AgentTokenVerifier;
import com.quantlink.fin.control.config.ApprovalGuard;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.PairConfigMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.StrategyDeploymentMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A strategy deployment is the placement of a strategy on one agent/ORS.
 * Creating it makes the strategy INACTIVE. Activating it makes it ACTIVE and
 * asks the agent to start the process; deactivating returns it to INACTIVE.
 * A strategy with no deployment is UNDEPLOYED (derived, not stored).
 */
@RestController
@RequestMapping("/api/v1/strategy-deployments")
public class StrategyDeploymentController {
    public record CreateRequest(String strategyId, String version, String mode, String orsId,
                                Boolean carry) {
    }

    public record AckRequest(Long generation, String actualState, String error) {
    }

    private static final String[] DEPLOYMENT_COLUMNS = {
        "deployment_id", "strategy_id", "strategy_name", "strategy_version",
        "target_ors_id", "target_agent_id", "account_id", "generation",
        "desired_state", "actual_state", "status", "ack_at", "error",
        "requested_by", "created_at", "updated_at"
    };
    private static final String[] AGENT_DEPLOYMENT_COLUMNS = {
        "deployment_id", "strategy_id", "strategy_version", "generation",
        "target_ors_id", "status", "actual_state", "desired_state"
    };

    private final StrategyDeploymentMapper mapper;
    private final AuditMapper auditMapper;
    private final PairConfigMapper pairConfigs;
    private final CommonConfigStore commonConfigs;
    private final AgentTokenVerifier agentToken;
    private final ApprovalGuard approvalGuard;
    private final StrategyCenterMapper strategyCenter;

    public StrategyDeploymentController(StrategyDeploymentMapper mapper,
                                        AuditMapper auditMapper,
                                        PairConfigMapper pairConfigs,
                                        CommonConfigStore commonConfigs,
                                        AgentTokenVerifier agentToken,
                                        ApprovalGuard approvalGuard,
                                        StrategyCenterMapper strategyCenter) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.pairConfigs = pairConfigs;
        this.commonConfigs = commonConfigs;
        this.agentToken = agentToken;
        this.approvalGuard = approvalGuard;
        this.strategyCenter = strategyCenter;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return withResponseColumns(mapper.list(), DEPLOYMENT_COLUMNS);
    }

    @GetMapping("/agent")
    public List<Map<String, Object>> forAgent(@RequestParam String agentId,
                                               HttpServletRequest http) {
        agentToken.verify(http, agentId);
        return withResponseColumns(mapper.forAgent(agentId), AGENT_DEPLOYMENT_COLUMNS);
    }

    @GetMapping("/state")
    public Map<String, Object> state(@RequestParam String strategyId,
                                     @RequestParam String orsId) {
        List<Map<String, Object>> rows = mapper.findState(strategyId, orsId);
        if (rows.isEmpty()) {
            return Map.of("strategyId", strategyId, "orsId", orsId,
                "status", "UNDEPLOYED", "deploymentId", 0, "generation", 0);
        }
        Map<String, Object> row = rows.get(0);
        return Map.of(
            "strategyId", strategyId,
            "orsId", orsId,
            "status", row.get("status"),
            "actualState", row.get("actual_state"),
            "deploymentId", row.get("deployment_id"),
            "generation", row.get("generation")
        );
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request, Principal principal) {
        if (request.strategyId() == null || request.orsId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "strategyId and orsId are required");
        }
        Map<String, Object> ors = mapper.findRunningOrs(request.orsId());
        if (ors == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ORS is not RUNNING: " + request.orsId());
        }
        String agentId = String.valueOf(ors.get("agent_id"));
        String accountId = String.valueOf(ors.get("account_id"));
        String counterpartyId = String.valueOf(ors.get("venue_id"));
        String version = request.version() == null ? "v0.1.0" : request.version();

        Map<String, Object> strategy = strategyCenter.findStrategy(request.strategyId());
        if (strategy == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "unknown strategy: " + request.strategyId());
        }
        boolean versionChange = strategy.get("current_version") != null
            && !version.equals(String.valueOf(strategy.get("current_version")));
        if (versionChange && strategyCenter.openPositionQty(request.strategyId()) > 0
            && !Boolean.TRUE.equals(request.carry())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "POSITION_CARRY_CONFIRMATION_REQUIRED: flatten the strategy before changing version, "
                    + "or explicitly set carry=true");
        }
        if (strategy.get("bound_agent_id") != null) {
            boolean same = agentId.equals(String.valueOf(strategy.get("bound_agent_id")))
                && accountId.equals(String.valueOf(strategy.get("bound_account_id")))
                && counterpartyId.equals(String.valueOf(strategy.get("bound_counterparty_id")))
                && request.orsId().equals(String.valueOf(strategy.get("bound_ors_id")));
            if (!same) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "STRATEGY_BOUND_TO_CONTEXT: deploy only to "
                        + strategy.get("bound_agent_id") + "/" + strategy.get("bound_account_id")
                        + "/" + strategy.get("bound_counterparty_id") + "/"
                        + strategy.get("bound_ors_id") + "; use Fork for a new context");
            }
        }

        Integer bound = mapper.countBindings(agentId, request.orsId(), request.strategyId());
        if (bound == null || bound == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not bound to agent/ORS: " + request.strategyId());
        }

        String requestedBy = principal == null ? "system" : principal.getName();
        String configHash = configHash(request.strategyId(), version, request.orsId());
        List<Map<String, Object>> existing = mapper.findExisting(request.strategyId(), accountId);
        if (existing.isEmpty()) {
            Long id = mapper.insert(request.strategyId(), version, configHash, agentId, accountId,
                requestedBy, request.orsId());
            mapper.insertHistory(id, version, configHash, 1, requestedBy);
            mapper.bindStrategy(request.strategyId(), agentId, counterpartyId, accountId,
                request.orsId(), version);
            strategyCenter.bindStrategyBook(request.strategyId(), accountId, counterpartyId);
            mapper.updateDeploymentStatus(request.strategyId(), "BOUND");
            auditMapper.insert(requestedBy, "DEPLOY_CREATE", request.strategyId(),
                "{\"deploymentId\":" + id + ",\"generation\":1,\"orsId\":\""
                    + request.orsId() + "\"}");
            return Map.of("deploymentId", id, "generation", 1,
                "status", "INACTIVE", "orsId", request.orsId(), "configHash", configHash);
        }
        Map<String, Object> current = existing.get(0);
        long id = ((Number) current.get("deployment_id")).longValue();
        long generation = ((Number) current.get("generation")).longValue() + 1;
        mapper.insertHistory(id, String.valueOf(current.get("strategy_version")),
            String.valueOf(current.get("config_hash")), generation - 1, requestedBy);
        mapper.updateExisting(version, configHash, agentId, request.orsId(), accountId, generation,
            requestedBy, id);
        mapper.bindStrategy(request.strategyId(), agentId, counterpartyId, accountId,
            request.orsId(), version);
        strategyCenter.bindStrategyBook(request.strategyId(), accountId, counterpartyId);
        mapper.updateDeploymentStatus(request.strategyId(), "BOUND");
        auditMapper.insert(requestedBy, "DEPLOY_UPDATE", request.strategyId(),
            "{\"deploymentId\":" + id + ",\"generation\":" + generation + "}");
        return Map.of("deploymentId", id, "generation", generation,
            "status", "INACTIVE", "orsId", request.orsId(), "configHash", configHash);
    }

    @PostMapping("/{id}/activate")
    public Map<String, Object> activate(@PathVariable long id, Principal principal,
                                        jakarta.servlet.http.HttpServletRequest http) {
        String operator = principal == null ? "system" : principal.getName();
        approvalGuard.require("DEPLOY_ACTIVATE", String.valueOf(id), http, operator);
        int updated = mapper.activate(id, operator);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        mapper.markStrategyActive(id);
        mapper.updateDeploymentStatusByDeployment(id, "ACTIVE");
        auditMapper.insert(operator, "DEPLOY_ACTIVATE", String.valueOf(id), "{}");
        return Map.of("deploymentId", id, "status", "ACTIVE");
    }

    @GetMapping(value = "/by-strategy/{strategyId}/runtime-config",
        produces = org.springframework.http.MediaType.TEXT_PLAIN_VALUE)
    public String runtimeConfig(@PathVariable String strategyId) {
        Map<String, Object> row = mapper.runtimeConfig(strategyId);
        if (row == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "no deployment for strategy: " + strategyId);
        }
        Map<String, Object> config = new LinkedHashMap<>();
        try {
            Object parsed = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(String.valueOf(row.get("config_json")), Map.class);
            if (parsed instanceof Map<?, ?> map) {
                map.forEach((key, value) -> config.put(String.valueOf(key), value));
            }
        } catch (Exception ignored) {
            // Keep connection keys; malformed config is rejected by runner startup.
        }
        StringBuilder out = new StringBuilder();
        property(out, "strategyId", row.get("strategy_id"));
        property(out, "strategyType", row.get("strategy_type"));
        property(out, "version", row.get("strategy_version"));
        property(out, "orsId", row.get("target_ors_id"));
        property(out, "accountId", row.get("account_id"));
        property(out, "agentId", row.get("target_agent_id"));
        property(out, "orderMode", "aeron");
        property(out, "orderChannel", row.get("order_channel"));
        property(out, "cancelChannel", row.get("cancel_channel"));
        property(out, "updateChannel", row.get("update_channel"));
        property(out, "tradeChannel", row.get("trade_channel"));
        property(out, "mdChannel", row.get("md_channel"));
        property(out, "orderStream", row.get("order_stream"));
        property(out, "cancelStream", row.get("cancel_stream"));
        property(out, "updateStream", row.get("update_stream"));
        property(out, "tradeStream", row.get("trade_stream"));
        property(out, "mdStream", row.get("md_stream"));
        property(out, "fencingToken", row.get("fencing_token"));
        property(out, "pollMillis", 500);
        property(out, "positionRefreshMillis", 5000);
        property(out, "orderThrottleMillis", 3000);
        property(out, "maxPriceDeviationPct", 1.0);
        property(out, "trading247", config.getOrDefault("trading247", false));
        // Strategy-specific private keys. Pair business parameters are fetched
        // separately from /pair-config; only runner connection keys are needed.
        for (String key : List.of("underlying", "expiry", "leg1", "leg2",
            "optionId", "underlyingId", "strike", "years", "rate", "iv", "call",
            "tickSize", "quoteWidthTicks", "maxPosition", "positionSkewTicks",
            "hedgeInstrumentId", "deltaThreshold", "maxOrderQty")) {
            Object value = config.get(key);
            if (value != null && !(value instanceof Map) && !(value instanceof List)) {
                property(out, key, value);
            }
        }
        Object quoting = config.get("quoting");
        if (quoting instanceof Map<?, ?> quotingMap) {
            property(out, "maxPosition", quotingMap.get("maxPosition"));
            property(out, "maxLoss", quotingMap.get("maxLoss"));
        }
        return out.toString();
    }

    private static void property(StringBuilder out, String key, Object value) {
        if (value == null) return;
        String text = String.valueOf(value).replace("\n", " ").replace("\r", " ").trim();
        if (text.isEmpty()) return;
        out.append(key).append('=').append(text).append('\n');
    }

    @GetMapping("/{id}/history")
    public List<Map<String, Object>> history(@PathVariable long id) {
        return mapper.listHistory(id);
    }

    @PostMapping("/{id}/rollback")
    public Map<String, Object> rollback(@PathVariable long id, Principal principal,
                                        HttpServletRequest http) {
        approvalGuard.require("DEPLOY_ROLLBACK", String.valueOf(id), http,
            principal == null ? "system" : principal.getName());
        Map<String, Object> previous = mapper.latestHistory(id);
        if (previous == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "no previous deployment version");
        }
        long generation = System.currentTimeMillis();
        String requestedBy = principal == null ? "system" : principal.getName();
        int updated = mapper.rollback(id, String.valueOf(previous.get("strategy_version")),
            String.valueOf(previous.get("config_hash")), generation, requestedBy);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        mapper.setCurrentVersion(String.valueOf(previous.get("strategy_id")),
            String.valueOf(previous.get("strategy_version")));
        auditMapper.insert(requestedBy, "DEPLOY_ROLLBACK", String.valueOf(id),
            "{\"generation\":" + generation + ",\"version\":\""
                + previous.get("strategy_version") + "\"}");
        return Map.of("deploymentId", id, "generation", generation, "status", "INACTIVE",
            "rolledBackTo", previous.get("strategy_version"),
            "configHash", previous.get("config_hash"));
    }

    @PostMapping("/{id}/deactivate")
    public Map<String, Object> deactivate(@PathVariable long id, Principal principal) {
        int updated = mapper.deactivate(id, principal == null ? "system" : principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        mapper.pauseStrategyIfNoActiveDeployments(id);
        mapper.updateDeploymentStatusByDeployment(id, "BOUND");
        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "DEPLOY_DEACTIVATE", String.valueOf(id), "{}");
        return Map.of("deploymentId", id, "status", "INACTIVE");
    }

    @PostMapping("/{id}/stop")
    public Map<String, Object> stop(@PathVariable long id, Principal principal) {
        int updated = mapper.stop(id, principal == null ? "system" : principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown deployment: " + id);
        }
        return Map.of("deploymentId", id, "status", "STOPPED");
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, @RequestBody AckRequest request,
                                   HttpServletRequest http) {
        agentToken.verify(http);
        String actual = request.actualState() == null ? "UNKNOWN" : request.actualState();
        String forcedStatus = "FAILED".equalsIgnoreCase(actual) ? "FAILED"
            : "STOPPED".equalsIgnoreCase(actual) ? "INACTIVE" : null;
        int updated = mapper.ack(actual, forcedStatus,
            request.error() == null ? "" : request.error(), id, request.generation());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "stale generation or unknown deployment");
        }
        return Map.of("deploymentId", id, "acknowledged", true);
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private String configHash(String strategyId, String version, String orsId) {
        try {
            String config = mapper.strategyConfig(strategyId);
            Map<String, Object> pair = pairConfigs.findPairConfig(strategyId);
            Map<String, Object> common = commonConfigs.effective(strategyId);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((strategyId + "|" + version + "|" + orsId + "|"
                + (config == null ? "" : config) + "|"
                + new java.util.TreeMap<>(pair == null ? Map.of() : pair) + "|"
                + new java.util.TreeMap<>(common)).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "cannot hash deployment config: " + ex.getMessage());
        }
    }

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
