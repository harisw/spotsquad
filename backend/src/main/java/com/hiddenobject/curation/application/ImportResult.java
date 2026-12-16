package com.hiddenobject.curation.application;

import java.util.List;

/** @param problems the levels that weren't imported, each with the reason */
public record ImportResult(List<String> imported, List<String> problems) {}
