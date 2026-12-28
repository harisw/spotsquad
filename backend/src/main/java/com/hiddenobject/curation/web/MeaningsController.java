package com.hiddenobject.curation.web;

import com.hiddenobject.catalog.importer.PublishedLevels;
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

@Controller
@RequestMapping("/admin/meanings")
class MeaningsController {
    private static final int MAX_LENGTH = 500; // the column's

    private final PublishedLevels published;

    MeaningsController(PublishedLevels published) {
        this.published = published;
    }

    @GetMapping
    String meanings(Model model) {
        model.addAttribute("objects", published.findMeanings());
        model.addAttribute("maxLength", MAX_LENGTH);
        return "admin/meanings";
    }

    @PostMapping("/{slug:[a-z0-9-]+}")
    String save(@PathVariable String slug, @RequestParam String meaning, RedirectAttributes flash) {
        String text = meaning.strip();
        if (text.isEmpty() || text.length() > MAX_LENGTH) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!published.saveMeaning(slug, text)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        flash.addFlashAttribute("saved", slug);
        return "redirect:/admin/meanings#" + slug; // back to the same row of a long list
    }
}
