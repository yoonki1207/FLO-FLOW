package io.github.yoonki1207.floflow.api.dto;

import java.time.Instant;

/**
 * @param name the distributor's name; no two distributors share one
 * @param contractStartsAt when the supply contract starts
 * @param contractEndsAt optional: when the supply contract ends; null means no fixed end
 */
public record DistributorRequest(String name, Instant contractStartsAt, Instant contractEndsAt) {
}
