package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.IndicatorMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Daily data task; keeps IV Rank cold-start history without request-time math. */
@Service
public class IndicatorHistoryTask {
    private final IndicatorMapper mapper;

    public IndicatorHistoryTask(IndicatorMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(cron = "0 10 15 * * MON-FRI", zone = "Asia/Shanghai")
    public void captureClose() {
        mapper.captureDaily("iv_atm_au");
    }
}
