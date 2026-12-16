package com.hiddenobject.curation.web;

import com.hiddenobject.curation.application.CurationService;
import com.hiddenobject.curation.application.Pipeline;
import com.hiddenobject.curation.application.Run;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Forwards a run's progress to the browser as Server-Sent Events: each event is the status table, rendered again.
 * The page swaps it in, so the table has one template and no second version in JavaScript.
 */
@Component
class RunEvents {
    private static final Logger log = LoggerFactory.getLogger(RunEvents.class);
    private static final Duration TIMEOUT = Duration.ofMinutes(30); // then the browser connects again by itself

    private final Pipeline pipeline;
    private final CurationService curation;
    private final SpringTemplateEngine templates;

    RunEvents(Pipeline pipeline, CurationService curation, SpringTemplateEngine templates) {
        this.pipeline = pipeline;
        this.curation = curation;
        this.templates = templates;
    }

    SseEmitter follow(String runId) {
        var emitter = new SseEmitter(TIMEOUT.toMillis());
        var subscription = pipeline.watch(runId, new Forwarder(emitter));
        // Also called when the browser goes away: an open stream would hold a thread in the pipeline.
        emitter.onCompletion(subscription::cancel);
        return emitter;
    }

    private final class Forwarder implements Pipeline.RunListener {
        private final SseEmitter emitter;

        Forwarder(SseEmitter emitter) {
            this.emitter = emitter;
        }

        @Override
        public void changed(Run run) {
            try {
                String table = templates.process("admin/run-status",
                        new Context(Locale.ENGLISH, Map.of("review", curation.review(run))));
                send("status", table.replaceAll("\\R", " ")); // a line break would end the event's data
            } catch (RuntimeException e) {
                log.warn("Can't show the progress of run {}", run.id(), e);
                unavailable();
            }
        }

        @Override
        public void ended() {
            send("end", "");
            emitter.complete();
        }

        @Override
        public void unavailable() {
            send("unavailable", "");
            emitter.complete();
        }

        private void send(String event, String data) {
            try {
                emitter.send(SseEmitter.event().name(event).data(data));
            } catch (IOException | IllegalStateException gone) {
                emitter.complete(); // the browser left: onCompletion cancels the rest
            }
        }
    }
}
