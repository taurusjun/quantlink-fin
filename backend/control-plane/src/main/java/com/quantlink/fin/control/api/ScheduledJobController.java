package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.ScheduledJobService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/scheduled-jobs")
public class ScheduledJobController {
    private final ScheduledJobService jobs;

    public ScheduledJobController(ScheduledJobService jobs) {
        this.jobs = jobs;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return jobs.list();
    }

    @GetMapping("/{jobKey}")
    public Map<String, Object> get(@PathVariable String jobKey) {
        Map<String, Object> job = jobs.get(jobKey);
        if (job == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown job: " + jobKey);
        return job;
    }

    @PutMapping("/{jobKey}")
    public Map<String, Object> update(@PathVariable String jobKey,
                                      @RequestBody Map<String, Object> body,
                                      Principal principal) {
        Map<String, Object> job = jobs.update(jobKey, body, principal == null ? "" : principal.getName());
        if (job == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown job: " + jobKey);
        return job;
    }

    @PostMapping("/{jobKey}/run")
    public Map<String, Object> run(@PathVariable String jobKey, Principal principal) {
        Map<String, Object> result = jobs.run(jobKey, principal == null ? "" : principal.getName());
        if (result == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown job: " + jobKey);
        if ("UNSUPPORTED".equals(result.get("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                String.valueOf(result.get("message")));
        }
        return result;
    }

    @GetMapping("/{jobKey}/runs")
    public List<Map<String, Object>> runs(@PathVariable String jobKey,
                                          @RequestParam(defaultValue = "50") int limit) {
        return jobs.runs(jobKey, limit);
    }
}
