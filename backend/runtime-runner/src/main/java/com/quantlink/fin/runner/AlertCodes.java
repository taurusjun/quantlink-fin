package com.quantlink.fin.runner;

/**
 * Stable dedupe key for strategy alerts.
 *
 * <p>The alert text carries live values ({@code ageMs=...}, quantities, prices).
 * Keying dedupe on the full text made every alert unique, so one stuck risk
 * snapshot produced thousands of NEW rows. The code keeps the message prefix and
 * replaces numbers with {@code #}.</p>
 */
public final class AlertCodes {
    private static final int MAX_LENGTH = 160;

    private AlertCodes() {
    }

    public static String of(String reason) {
        if (reason == null) return "";
        String head = reason.split(";", 2)[0].trim();
        head = head.replaceAll("\\d+(?:\\.\\d+)?", "#");
        return head.length() > MAX_LENGTH ? head.substring(0, MAX_LENGTH) : head;
    }
}
