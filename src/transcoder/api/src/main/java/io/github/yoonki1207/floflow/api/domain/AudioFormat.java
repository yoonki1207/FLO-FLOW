package io.github.yoonki1207.floflow.api.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Audio formats accepted as upload originals.
 */
public enum AudioFormat {

    WAV("wav"),
    FLAC("flac");

    /** How many leading bytes {@link #matches} looks at. */
    public static final int HEADER_LENGTH = 12;

    private final String extension;

    AudioFormat(String extension) {
        this.extension = extension;
    }

    /** The lower-case file extension, without the dot. */
    public String extension() {
        return extension;
    }

    /** Finds the format named by the file extension, ignoring case. */
    public static Optional<AudioFormat> fromFilename(String filename) {
        if (filename == null) {
            return Optional.empty();
        }
        String lowerCased = filename.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(format -> lowerCased.endsWith("." + format.extension))
                .findFirst();
    }

    /** Checks whether the file's leading bytes carry this format's signature. */
    public boolean matches(byte[] header) {
        return switch (this) {
            // "RIFF", four bytes of size, then "WAVE".
            case WAV -> hasText(header, 0, "RIFF") && hasText(header, 8, "WAVE");
            case FLAC -> hasText(header, 0, "fLaC");
        };
    }

    private static boolean hasText(byte[] bytes, int offset, String text) {
        byte[] expected = text.getBytes(StandardCharsets.US_ASCII);
        int end = offset + expected.length;
        return bytes.length >= end && Arrays.equals(bytes, offset, end, expected, 0, expected.length);
    }

}
