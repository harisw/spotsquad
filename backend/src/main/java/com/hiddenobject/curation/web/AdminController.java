package com.hiddenobject.curation.web;

import com.hiddenobject.curation.CurationProperties;
import com.hiddenobject.curation.application.ApproveResult;
import com.hiddenobject.curation.application.CurationService;
import com.hiddenobject.curation.application.DailyRuns;
import com.hiddenobject.curation.application.DraftManifest;
import com.hiddenobject.curation.application.Drafts;
import com.hiddenobject.curation.application.Pipeline;
import com.hiddenobject.curation.application.Run;
import com.hiddenobject.curation.application.RunReview;
import com.hiddenobject.curation.application.StartRunResult;
import com.hiddenobject.game.domain.Difficulty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.ThreadLocalRandom;

/** The three admin pages. Names in a path only allow what the pipeline makes: they become keys in a bucket. */
@Controller
@RequestMapping("/admin")
class AdminController {
    private static final String RUN = "/runs/{run:[a-z0-9-]+}";
    private static final String LEVEL = RUN + "/levels/{level:[a-z0-9-]+}";

    private final CurationService curation;
    private final Drafts drafts;
    private final Pipeline pipeline;
    private final DailyRuns dailies;
    private final RunEvents events;
    private final String traceUrl;

    AdminController(CurationService curation, Drafts drafts, Pipeline pipeline, DailyRuns dailies, RunEvents events,
                    CurationProperties properties) {
        this.curation = curation;
        this.drafts = drafts;
        this.pipeline = pipeline;
        this.dailies = dailies;
        this.events = events;
        this.traceUrl = properties.traceUrl();
    }

    @GetMapping
    String runs(Model model) {
        model.addAttribute("runs", curation.runs());
        List<String> themes = orNone(pipeline::themes);
        model.addAttribute("themes", themes);
        model.addAttribute("styles", themes.isEmpty() ? themes : orNone(pipeline::styles)); // don't wait for it twice
        dailies.todayWithoutPuzzle().ifPresent(today -> model.addAttribute("missingDaily", today));
        model.addAttribute("hardest", Difficulty.HARDEST);
        model.addAttribute("seed", ThreadLocalRandom.current().nextInt(1_000_000));
        return "admin/runs";
    }

    /** Empty when the pipeline doesn't answer. The page then says so, and still shows the runs. */
    private static List<String> orNone(Supplier<List<String>> answer) {
        try {
            return answer.get();
        } catch (Pipeline.PipelineUnavailableException e) {
            return List.of();
        }
    }

    @PostMapping("/runs")
    String start(@RequestParam String theme, @RequestParam String style, @RequestParam int levels, @RequestParam int difficulty, @RequestParam long seed, RedirectAttributes flash) {
        String runId = "manual-" + UUID.randomUUID();
        return switch (pipeline.start(new Pipeline.RunRequest(runId, theme, style, levels, seed, difficulty))) {
            case StartRunResult.Started(Run run) -> "redirect:/admin/runs/" + run.id();
            case StartRunResult.Busy() -> back(flash, "Another run is still going on. Try again when it's done.");
            case StartRunResult.Refused(String reason) -> back(flash, "The pipeline refused: " + reason);
            case StartRunResult.Unavailable() -> back(flash, "The pipeline doesn't answer.");
        };
    }

    private static String back(RedirectAttributes flash, String problem) {
        flash.addFlashAttribute("problem", problem);
        return "redirect:/admin";
    }

    @GetMapping(RUN)
    String run(@PathVariable String run, Model model) {
        RunReview review = curation.run(run).orElseThrow(AdminController::notFound);
        model.addAttribute("review", review);
        String traceId = review.run().traceId();
        if (!traceUrl.isBlank() && !traceId.isBlank()) {
            model.addAttribute("traceLink", traceUrl.replace("{traceId}", traceId));
        }
        return "admin/run";
    }

    @GetMapping(path = RUN + "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@PathVariable String run) {
        return events.follow(run);
    }

    @GetMapping(LEVEL)
    String level(@PathVariable String run, @PathVariable String level, Model model) {
        DraftManifest manifest = drafts.manifest(run, level).orElseThrow(AdminController::notFound);
        RunReview review = curation.run(run).orElseThrow(AdminController::notFound);
        model.addAttribute("run", review.run());
        model.addAttribute("level", level);
        model.addAttribute("style", review.run().levels().stream()
                .filter(made -> made.name().equals(level)).map(Run.Level::style).findFirst().orElse(""));
        model.addAttribute("manifest", manifest);
        review.run().dailyDate().ifPresent(date -> {
            model.addAttribute("date", date);
            model.addAttribute("dateTaken", curation.hasDaily(date));
        });
        return "admin/level";
    }

    @GetMapping(path = LEVEL + "/preview.png", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> preview(@PathVariable String run, @PathVariable String level) {
        return ResponseEntity.of(drafts.preview(run, level));
    }

    @PostMapping(LEVEL + "/approve")
    String approve(@PathVariable String run, @PathVariable String level, RedirectAttributes flash) {
        switch (curation.approve(run, level)) {
            case ApproveResult.Approved(var date, boolean cleanedUp) -> {
                String when = date.map(day -> " It's the puzzle of " + day + ".").orElse(" It's in the random pool.");
                String rest = cleanedUp ? "" : " Its draft couldn't be deleted yet: approve again to finish.";
                flash.addFlashAttribute("done", "Approved " + level + "." + when + rest);
            }
            case ApproveResult.Invalid(String reason) ->
                    flash.addFlashAttribute("problem", "Not imported, the draft is still here: " + reason);
            case ApproveResult.NotFound() -> throw notFound();
        }
        return "redirect:/admin/runs/" + run;
    }

    @PostMapping(LEVEL + "/reject")
    String reject(@PathVariable String run, @PathVariable String level, RedirectAttributes flash) {
        curation.reject(run, level);
        flash.addFlashAttribute("done", "Rejected " + level + ".");
        return "redirect:/admin/runs/" + run;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
