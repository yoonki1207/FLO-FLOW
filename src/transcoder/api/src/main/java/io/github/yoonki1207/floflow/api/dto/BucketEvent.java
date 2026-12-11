package io.github.yoonki1207.floflow.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What MinIO sends when a file is created in a bucket. The message has many more fields; this is
 * the only one the api reads.
 *
 * @param path the bucket's name, a slash, and the file's key, exactly as it was uploaded. MinIO
 *             calls this field {@code Key}, with a capital letter.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BucketEvent(@JsonProperty("Key") String path) {
}
