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

/** Runs, and reviewing what they made. Names in a path only allow what the pipeline makes: they become keys in a bucket. */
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
        List<RunReview> runs = curation.findRuns();
        model.addAttribute("runs", runs);
        model.addAttribute("queued", runs.stream().filter(review -> !review.run().isOver()).count());
        List<String> themes = emptyIfUnavailable(pipeline::getThemes);
        model.addAttribute("themes", themes);
        model.addAttribute("styles", themes.isEmpty() ? themes : emptyIfUnavailable(pipeline::getStyles)); // don't wait for it twice
        dailies.findTodayWithoutPuzzle().ifPresent(today -> model.addAttribute("missingDaily", today));
        model.addAttribute("hardest", Difficulty.HARDEST);
        model.addAttribute("seed", ThreadLocalRandom.current().nextInt(1_000_000));
        return "admin/runs";
    }

    private static List<String> emptyIfUnavailable(Supplier<List<String>> answer) {
        try {
            return answer.get();
        } catch (Pipeline.PipelineUnavailableException e) {
            return List.of();
        }
    }

    @PostMapping("/runs")
    String start(@RequestParam String theme, @RequestParam String style, @RequestParam int levels, @RequestParam int difficulty, @RequestParam long seed, RedirectAttributes flash) {
        String runId = "manual-" + UUID.randomUUID();
        queue(new Pipeline.RunRequest(runId, theme, style, levels, seed, difficulty), flash);
        return "redirect:/admin"; // not to the run: the next one can be added right away
    }

    /** For a run that stopped early, for example when the credits were used up. */
    @PostMapping(RUN + "/continue")
    String continueRun(@PathVariable String run, RedirectAttributes flash) {
        Run stopped = drafts.findRun(run).orElseThrow(AdminController::notFound).run();
        queue(new Pipeline.RunRequest(stopped.id(), stopped.theme(), stopped.style(), stopped.levels().size(),
                stopped.seed(), stopped.difficulty()), flash);
        return "redirect:/admin/runs/" + run;
    }

    private void queue(Pipeline.RunRequest request, RedirectAttributes flash) {
        switch (pipeline.start(request)) {
            case StartRunResult.Started(Run run) -> flash.addFlashAttribute("done", "Added " + run.id() + " to the queue.");
            case StartRunResult.QueueFull(String reason) ->
                    flash.addFlashAttribute("problem", "The queue is full: " + reason + ". Try again when one is done.");
            case StartRunResult.Refused(String reason) ->
                    flash.addFlashAttribute("problem", "The pipeline refused: " + reason);
            case StartRunResult.Unavailable() -> flash.addFlashAttribute("problem", "The pipeline doesn't answer.");
        }
    }

    @GetMapping(RUN)
    String run(@PathVariable String run, Model model) {
        RunReview review = curation.findRun(run).orElseThrow(AdminController::notFound);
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
        DraftManifest manifest = drafts.findManifest(run, level).orElseThrow(AdminController::notFound);
        RunReview review = curation.findRun(run).orElseThrow(AdminController::notFound);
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
        return ResponseEntity.of(drafts.findPreview(run, level));
    }

    @GetMapping(path = LEVEL + "/rejected-{number:[0-9]}.png", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> rejectedPicture(@PathVariable String run, @PathVariable String level, @PathVariable int number) {
        return ResponseEntity.of(drafts.findRejectedPicture(run, level, number));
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
