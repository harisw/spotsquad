package com.hiddenobject.curation.schedule;

import com.hiddenobject.curation.application.DailyRuns;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Once an hour. A missed or repeated tick changes nothing (DailyRuns). The import job has no web server, and no ticks. */
@Component
@ConditionalOnWebApplication
@ConditionalOnProperty("curation.daily.enabled")
class DailyJob {
    private final DailyRuns dailies;

    DailyJob(DailyRuns dailies) {
        this.dailies = dailies;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 60, timeUnit = TimeUnit.MINUTES)
    void tick() {
        dailies.startMissing();
    }
}
