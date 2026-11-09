package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Account-scoped authorization. Roles alone are not enough: a TRADER still
 * needs an explicit account grant. ADMIN/RISK are read-everything operators.
 */
@Service
public class AccountAccessService {
    private final StrategyCenterMapper mapper;

    public AccountAccessService(StrategyCenterMapper mapper) {
        this.mapper = mapper;
    }

    public boolean canRead(String username, String accountId) {
        if (username == null || accountId == null) return false;
        if (mapper.userIsAdmin(username) > 0) return true;
        return mapper.allowedAccountIds(username).contains(accountId);
    }

    public boolean canTrade(String username, String accountId) {
        if (username == null || accountId == null) return false;
        if (mapper.userIsAdmin(username) > 0) return true;
        String role = mapper.permissionRole(username, accountId);
        return "TRADER".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role);
    }

    public void requireRead(String username, String accountId) {
        if (!canRead(username, accountId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "account permission denied");
        }
    }

    public void requireTrade(String username, String accountId) {
        if (!canTrade(username, accountId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "account trade permission denied");
        }
    }

    public List<String> allowedAccounts(String username) {
        return mapper.allowedAccountIds(username);
    }

    public static String username(Authentication authentication) {
        return authentication == null ? null : authentication.getName();
    }
}
