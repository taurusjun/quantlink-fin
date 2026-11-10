package com.quantlink.fin.control.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Account/position close-query schedule shared with the CTP adapter. The adapter
 * reads this small file every few seconds, so changes apply without restart.
 */
@RestController
@RequestMapping("/api/v1/query-schedule")
public class QueryScheduleController {
    public record Schedule(boolean enabled, String dayClose, String nightClose) {
    }

    private final Path path;

    public QueryScheduleController(
        @Value("${qf.query.schedule:/var/lib/quantlink-fin/ctp-query-schedule.conf}")
        String path) {
        this.path = Path.of(path);
    }

    @GetMapping
    public Map<String, Object> get() {
        boolean enabled = true;
        String day = "15:00";
        String night = "02:30";
        try {
            if (Files.exists(path)) {
                for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    String[] parts = line.split("=", 2);
                    if (parts.length != 2) continue;
                    String key = parts[0].trim();
                    String value = parts[1].trim();
                    if ("enabled".equals(key)) enabled = Boolean.parseBoolean(value);
                    if ("dayClose".equals(key) && valid(value)) day = value;
                    if ("nightClose".equals(key) && valid(value)) night = value;
                }
            }
        } catch (Exception ignored) {
            // Return defaults; the adapter keeps its last valid schedule.
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("dayClose", day);
        out.put("nightClose", night);
        out.put("file", path.toString());
        return out;
    }

    @PutMapping
    public Map<String, Object> update(@RequestBody Schedule schedule) {
        if (schedule.dayClose() != null && !valid(schedule.dayClose())) {
            throw new IllegalArgumentException("dayClose must be HH:mm");
        }
        if (schedule.nightClose() != null && !valid(schedule.nightClose())) {
            throw new IllegalArgumentException("nightClose must be HH:mm");
        }
        String day = schedule.dayClose() == null ? "15:00" : schedule.dayClose();
        String night = schedule.nightClose() == null ? "02:30" : schedule.nightClose();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path,
                "enabled=" + schedule.enabled() + "\n"
                    + "dayClose=" + day + "\n"
                    + "nightClose=" + night + "\n",
                StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot write query schedule: " + ex.getMessage(), ex);
        }
        return get();
    }

    private static boolean valid(String value) {
        return value != null && value.matches("\\d{2}:\\d{2}");
    }
}
