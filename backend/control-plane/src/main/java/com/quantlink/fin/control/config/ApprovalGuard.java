package com.quantlink.fin.control.config;

import com.quantlink.fin.control.mapper.ChangeApprovalMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** In LIVE, activation requires a different operator's approved change record. */
@Component
public class ApprovalGuard {
    public static final String HEADER = "X-Approval-Id";
    private final ChangeApprovalMapper approvals;
    private final boolean required;

    public ApprovalGuard(ChangeApprovalMapper approvals,
                         @Value("${qf.environment:SHADOW}") String environment,
                         @Value("${qf.approval.required:true}") boolean required) {
        this.approvals = approvals;
        this.required = required && "LIVE".equalsIgnoreCase(environment);
    }

    public void require(String action, String target, HttpServletRequest request,
                        String operator) {
        if (!required) return;
        String header = request.getHeader(HEADER);
        if (header == null || header.isBlank()) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED,
                "LIVE change requires X-Approval-Id");
        }
        long id;
        try { id = Long.parseLong(header.trim()); } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "invalid approval id");
        }
        if (approvals.findApproved(action, target, id, operator) == null) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED,
                "approval is not approved by a different operator");
        }
    }
}
