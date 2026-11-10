package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.AuditMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** P1 unified scheduler for internal jobs and read-only operational tasks. */
@Service
public class ScheduledJobService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate jdbc;
    private final AuditMapper audit;
    private final TradingCalendarService calendar;
    private final Map<String, Runnable> handlers = new LinkedHashMap<>();

    public ScheduledJobService(JdbcTemplate jdbc, AuditMapper audit,
                               TradingCalendarService calendar,
                               PortfolioSnapshotTask portfolio,
                               IndicatorHistoryTask indicators,
                               RetentionTask retention,
                               SettlementTask settlement) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.calendar = calendar;
        handlers.put("portfolio_snapshot", portfolio::collect);
        handlers.put("indicator_history", indicators::captureClose);
        handlers.put("retention_cleanup", retention::prune);
        handlers.put("settlement", settlement::run);
    }

    @PostConstruct
    void initializeNextRuns() {
        try {
            for (Map<String, Object> job : jdbc.queryForList("SELECT * FROM scheduled_jobs")) {
                if (job.get("next_run_at") == null) {
                    jdbc.update("UPDATE scheduled_jobs SET next_run_at=? WHERE job_key=?",
                        timestamp(nextRun(text(job.get("schedule")), text(job.get("timezone")))),
                        job.get("job_key"));
                }
            }
        } catch (RuntimeException ignored) {
            // migration may not be applied yet; API will report the error
        }
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM scheduled_jobs ORDER BY job_type, job_key");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) out.add(toJob(row));
        return out;
    }

    public Map<String, Object> get(String key) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM scheduled_jobs WHERE job_key=?", key);
        return rows.isEmpty() ? null : toJob(rows.get(0));
    }

    public List<Map<String, Object>> runs(String key, int limit) {
        return jdbc.queryForList(
            "SELECT run_id, job_key, trigger_type, started_at, finished_at, status, message, requested_by "
                + "FROM scheduled_job_runs WHERE job_key=? ORDER BY started_at DESC LIMIT ?",
            key, Math.max(1, Math.min(limit, 200)));
    }

    public Map<String, Object> update(String key, Map<String, Object> body, String actor) {
        Map<String, Object> current = get(key);
        if (current == null) return null;
        String schedule = body.get("schedule") == null ? String.valueOf(current.get("schedule"))
            : String.valueOf(body.get("schedule"));
        validateSchedule(schedule);
        Boolean enabled = body.get("enabled") == null ? Boolean.valueOf(String.valueOf(current.get("enabled")))
            : Boolean.valueOf(String.valueOf(body.get("enabled")));
        int timeout = intValue(body.get("timeoutSeconds"), intValue(current.get("timeoutSeconds"), 60));
        int retry = intValue(body.get("retryLimit"), intValue(current.get("retryLimit"), 0));
        jdbc.update("""
            UPDATE scheduled_jobs
            SET schedule=?, enabled=?, timeout_seconds=?, retry_limit=?,
                next_run_at=?, updated_by=?, updated_at=now()
            WHERE job_key=?
            """, schedule, enabled, Math.max(1, timeout), Math.max(0, retry),
            timestamp(nextRun(schedule, ZONE.getId())), actor == null ? "" : actor, key);
        return get(key);
    }

    public Map<String, Object> run(String key, String actor) {
        Map<String, Object> job = get(key);
        if (job == null) return null;
        String type = String.valueOf(job.get("jobType"));
        if (!"INTERNAL".equals(type)) {
            return Map.of("jobKey", key, "status", "UNSUPPORTED",
                "message", type + " jobs are executed at their owning boundary");
        }
        long runId = startRun(key, "MANUAL", actor == null ? "" : actor);
        try {
            handlers.get(key).run();
            finishRun(runId, "SUCCESS", "");
            jdbc.update("UPDATE scheduled_jobs SET last_run_at=now(), last_status='SUCCESS', last_error='', updated_at=now() WHERE job_key=?", key);
            return Map.of("jobKey", key, "runId", runId, "status", "SUCCESS");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            finishRun(runId, "FAILED", message);
            jdbc.update("UPDATE scheduled_jobs SET last_run_at=now(), last_status='FAILED', last_error=?, updated_at=now() WHERE job_key=?",
                message, key);
            return Map.of("jobKey", key, "runId", runId, "status", "FAILED", "message", message);
        }
    }

    @Scheduled(fixedDelay = 10_000)
    public synchronized void tick() {
        List<Map<String, Object>> due;
        try {
            due = jdbc.queryForList("""
                SELECT * FROM scheduled_jobs
                WHERE enabled=TRUE AND job_type='INTERNAL'
                  AND (next_run_at IS NULL OR next_run_at <= now())
                ORDER BY next_run_at NULLS FIRST
                LIMIT 10
                """);
        } catch (RuntimeException ignored) {
            return;
        }
        for (Map<String, Object> row : due) {
            String key = text(row.get("job_key"));
            if (Boolean.TRUE.equals(row.get("trading_day_only"))
                && !calendar.tradingDayAllowedNow()) {
                jdbc.update("UPDATE scheduled_jobs SET next_run_at=?, updated_at=now() WHERE job_key=?",
                    timestamp(nextRun(text(row.get("schedule")), text(row.get("timezone")))), key);
                continue;
            }
            long runId = startRun(key, "SCHEDULE", "scheduler");
            try {
                Runnable handler = handlers.get(key);
                if (handler == null) throw new IllegalStateException("no handler for " + key);
                handler.run();
                finishRun(runId, "SUCCESS", "");
                jdbc.update("""
                    UPDATE scheduled_jobs SET last_run_at=now(), last_status='SUCCESS',
                        last_error='', next_run_at=?, updated_at=now() WHERE job_key=?
                    """, timestamp(nextRun(text(row.get("schedule")), text(row.get("timezone")))), key);
            } catch (RuntimeException ex) {
                String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                finishRun(runId, "FAILED", message);
                jdbc.update("""
                    UPDATE scheduled_jobs SET last_run_at=now(), last_status='FAILED',
                        last_error=?, next_run_at=?, updated_at=now() WHERE job_key=?
                    """, message, timestamp(nextRun(text(row.get("schedule")), text(row.get("timezone")))), key);
            }
        }
    }

    private long startRun(String key, String trigger, String requestedBy) {
        Long id = jdbc.queryForObject("""
            INSERT INTO scheduled_job_runs (job_key, trigger_type, requested_by)
            VALUES (?, ?, ?) RETURNING run_id
            """, Long.class, key, trigger, requestedBy);
        if (id == null) throw new IllegalStateException("cannot create scheduled job run");
        return id;
    }

    private void finishRun(long runId, String status, String message) {
        jdbc.update("UPDATE scheduled_job_runs SET finished_at=now(), status=?, message=? WHERE run_id=?",
            status, message, runId);
    }

    private static void validateSchedule(String schedule) {
        if (schedule == null || schedule.isBlank()) throw new IllegalArgumentException("schedule is required");
        if (schedule.contains(" ")) {
            try {
                CronExpression.parse(schedule);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("invalid cron schedule: " + schedule, ex);
            }
            return;
        }
        for (String value : schedule.split(",")) {
            try {
                LocalTime.parse(value.trim());
            } catch (DateTimeParseException ex) {
                throw new IllegalArgumentException("schedule must be cron or HH:mm[,HH:mm]: " + schedule, ex);
            }
        }
    }

    private static ZonedDateTime nextRun(String schedule, String zoneId) {
        ZoneId zone;
        try {
            zone = ZoneId.of(zoneId == null ? "Asia/Shanghai" : zoneId);
        } catch (RuntimeException ex) {
            zone = ZONE;
        }
        ZonedDateTime now = ZonedDateTime.now(zone);
        if (schedule == null || schedule.isBlank()) return now.plusMinutes(1);
        if (schedule.contains(" ")) {
            try {
                ZonedDateTime next = CronExpression.parse(schedule).next(now);
                return next == null ? now.plusMinutes(1) : next;
            } catch (RuntimeException ex) {
                return now.plusMinutes(1);
            }
        }
        LocalTime best = null;
        for (String value : schedule.split(",")) {
            try {
                LocalTime time = LocalTime.parse(value.trim());
                if (time.isAfter(now.toLocalTime())) {
                    if (best == null || time.isBefore(best)) best = time;
                }
            } catch (DateTimeParseException ignored) {
                // validated by update; keep the next run conservative
            }
        }
        LocalDateTime date = now.toLocalDate().atTime(best == null
            ? LocalTime.parse(schedule.split(",")[0].trim()) : best);
        if (best == null) date = date.plusDays(1);
        return date.atZone(zone);
    }

    private static java.sql.Timestamp timestamp(ZonedDateTime value) {
        return java.sql.Timestamp.from(value.toInstant());
    }

    private static Map<String, Object> toJob(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobKey", row.get("job_key"));
        out.put("name", row.get("name"));
        out.put("jobType", row.get("job_type"));
        out.put("schedule", row.get("schedule"));
        out.put("timezone", row.get("timezone"));
        out.put("enabled", row.get("enabled"));
        out.put("tradingDayOnly", row.get("trading_day_only"));
        out.put("timeoutSeconds", row.get("timeout_seconds"));
        out.put("retryLimit", row.get("retry_limit"));
        out.put("nextRunAt", row.get("next_run_at"));
        out.put("lastRunAt", row.get("last_run_at"));
        out.put("lastStatus", row.get("last_status"));
        out.put("lastError", row.get("last_error"));
        return out;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }
}
