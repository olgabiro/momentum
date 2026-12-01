package com.olgabiro.momentum.web;

import java.util.List;

/**
 * Assistant answer plus the knowledge-base sources that grounded it.
 */
public record ChatResponse(String answer, List<Source> sources) {

    public record Source(String title, String path, String snippet, Double score) {
    }
}
