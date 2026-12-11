package io.github.yoonki1207.floflow.api.dto;

import java.util.List;

/**
 * A batch's signal file, {@code BatchComplete.json}. A distributor uploads it last, to say that
 * every other file of the batch is there.
 *
 * @param releases the names of the batch's release folders
 */
public record BatchComplete(List<String> releases) {
}
