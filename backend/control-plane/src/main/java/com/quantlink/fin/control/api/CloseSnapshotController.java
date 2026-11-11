package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.CloseSnapshotMapper;
import com.quantlink.fin.control.market.CloseSnapshotService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/position-snapshots")
public class CloseSnapshotController {
    public record CaptureRequest(LocalDate tradingDay,
                                 String sessionType,
                                 String runKey,
                                 String source,
                                 Instant cutoffAt,
                                 Instant sourceObservedAt) {
    }

    private final CloseSnapshotService snapshots;
    private final CloseSnapshotMapper mapper;

    public CloseSnapshotController(CloseSnapshotService snapshots, CloseSnapshotMapper mapper) {
        this.snapshots = snapshots;
        this.mapper = mapper;
    }

    @PostMapping("/capture")
    public Map<String, Object> capture(@RequestBody(required = false) CaptureRequest request) {
        return snapshots.capture(request == null
            ? new CloseSnapshotService.Request(null, null, null, "MANUAL", null, null)
            : new CloseSnapshotService.Request(request.tradingDay(), request.sessionType(),
                request.runKey(), request.source(), request.cutoffAt(), request.sourceObservedAt()));
    }

    @GetMapping
    public List<Map<String, Object>> list(
        @RequestParam(defaultValue = "50") int limit) {
        return mapper.listRuns(Math.max(1, Math.min(limit, 200)));
    }

    @GetMapping("/{runId}")
    public Map<String, Object> detail(@PathVariable String runId) {
        Map<String, Object> run = mapper.findRun(runId);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "unknown snapshot run: " + runId);
        }
        List<Map<String, Object>> snapshots = mapper.listSnapshots(runId);
        Map<String, List<Map<String, Object>>> items = new LinkedHashMap<>();
        for (Map<String, Object> item : mapper.listItemsForRun(runId)) {
            String snapshotId = String.valueOf(item.get("snapshot_id"));
            items.computeIfAbsent(snapshotId, ignored -> new ArrayList<>()).add(item);
        }
        for (Map<String, Object> snapshot : snapshots) {
            snapshot.put("items", items.getOrDefault(
                String.valueOf(snapshot.get("snapshot_id")), List.of()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run);
        out.put("snapshots", snapshots);
        out.put("dailyInit", mapper.listDailyInit(runId));
        return out;
    }
}
