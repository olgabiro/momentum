package com.olgabiro.momentum.web;

/**
 * Error body returned for failed API requests.
 */
public record ApiError(String message, String type, String detail) {
}
