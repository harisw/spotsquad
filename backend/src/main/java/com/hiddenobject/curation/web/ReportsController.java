package com.hiddenobject.curation.web;

import com.hiddenobject.catalog.importer.PublishedLevels;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class ReportsController {
    private final PublishedLevels published;

    ReportsController(PublishedLevels published) {
        this.published = published;
    }

    @GetMapping("/admin/reports")
    String reports(Model model) {
        model.addAttribute("reports", published.findAllReports());
        return "admin/reports";
    }
}
