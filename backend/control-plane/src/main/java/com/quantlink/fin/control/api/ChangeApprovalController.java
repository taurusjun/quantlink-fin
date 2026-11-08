package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ChangeApprovalMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Four-eyes approval records for live deployment/emergency changes. */
@RestController
@RequestMapping("/api/v1/approvals")
public class ChangeApprovalController {
    public record CreateRequest(String action, String target, String payloadJson) {
    }

    private final ChangeApprovalMapper mapper;

    public ChangeApprovalController(ChangeApprovalMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "PENDING") String status) {
        return mapper.list(status.toUpperCase());
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest request, Principal principal) {
        if (request.action() == null || request.target() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "action and target are required");
        }
        Long id = mapper.insert(request.action().toUpperCase(), request.target(),
            request.payloadJson() == null ? "{}" : request.payloadJson(),
            principal == null ? "system" : principal.getName());
        return Map.of("approvalId", id, "status", "PENDING");
    }

    @PostMapping("/{id}/reject")
    public Map<String, Object> reject(@PathVariable long id, Principal principal) {
        int updated = mapper.reject(id, principal == null ? "system" : principal.getName());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "not pending");
        return Map.of("approvalId", id, "status", "REJECTED");
    }

    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(@PathVariable long id, Principal principal) {
        Map<String, Object> row = mapper.find(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String requestedBy = String.valueOf(row.get("requested_by"));
        String approver = principal == null ? "" : principal.getName();
        if (approver.isBlank() || approver.equals(requestedBy)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "approval must be by a different operator");
        }
        int updated = mapper.approve(id, approver);
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "not pending");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("approvalId", id);
        out.put("status", "APPROVED");
        return out;
    }
}
