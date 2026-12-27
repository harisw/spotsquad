package com.hiddenobject.curation.web;

import com.hiddenobject.catalog.importer.PublishedLevels;
import com.hiddenobject.curation.application.CurationService;
import com.hiddenobject.curation.application.ImportResult;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Set;

/** Every level with its answers: the drafts that wait for review, and what is in the game. */
@Controller
@RequestMapping("/admin/levels")
class LevelsController {
    private final CurationService curation;
    private final PublishedLevels published;

    LevelsController(CurationService curation, PublishedLevels published) {
        this.curation = curation;
        this.published = published;
    }

    @GetMapping
    String levels(Model model) {
        model.addAttribute("runs", curation.findRuns().stream().filter(review -> review.countWaiting() > 0).toList());
        model.addAttribute("notImported", curation.findNotImported());
        model.addAttribute("published", published.findAll());
        return "admin/levels";
    }

    @PostMapping("/import")
    String importApproved(@RequestParam(name = "level", defaultValue = "") List<String> levels, RedirectAttributes flash) {
        ImportResult result = curation.importApproved(levels);
        if (!result.imported().isEmpty()) {
            flash.addFlashAttribute("done", "Imported " + String.join(", ", result.imported()) + ".");
        }
        if (!result.problems().isEmpty()) {
            flash.addFlashAttribute("problem", "Not imported: " + String.join("; ", result.problems()));
        }
        return "redirect:/admin/levels";
    }

    @PostMapping("/delete")
    String delete(@RequestParam(name = "level", defaultValue = "") List<String> levels, RedirectAttributes flash) {
        Set<String> deleted = curation.deleteLevels(levels);
        if (deleted.isEmpty()) {
            flash.addFlashAttribute("problem", "Nothing deleted: select a level that is in the game.");
        } else {
            flash.addFlashAttribute("done", "Deleted " + String.join(", ", deleted) + ".");
        }
        return "redirect:/admin/levels";
    }

    @GetMapping("/{slug:[a-z0-9-]+}")
    String level(@PathVariable String slug, Model model) {
        model.addAttribute("solved", published.find(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("reports", published.findReports(slug));
        return "admin/published-level";
    }
}
