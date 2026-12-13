package io.github.yoonki1207.floflow.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.domain.CreditRole;
import io.github.yoonki1207.floflow.api.domain.ReleaseType;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.Contributor;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ParentalWarningType;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.SoundRecording;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ValidityPeriod;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse.TrackResponse;
import io.github.yoonki1207.floflow.api.dto.TranscodeJobResponse;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.service.ReleaseService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks only the web layer: how the multipart request is read, status codes, and JSON. The
 * service is a stand-in, so nothing here checks or stores a delivery. {@code ReleaseServiceTests}
 * covers that.
 */
@WebMvcTest(ReleaseController.class)
class ReleaseControllerTests {

    private static final UUID DISTRIBUTOR_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final String DELIVER = "/api/v1/distributors/" + DISTRIBUTOR_ID + "/releases";

    /** A delivery with every field, as a distributor would send it. */
    private static final String METADATA = """
            {
              "distributorReleaseId": "A-1001",
              "icpn": "8800000000017",
              "releaseType": "SINGLE",
              "displayTitle": "봄날",
              "displayArtistName": "가수A",
              "labelName": "봄레이블",
              "genre": "Ballad",
              "releaseDate": "2026-03-01",
              "originalReleaseDate": null,
              "pLine": "℗ 2026 봄레이블",
              "validityPeriod": { "startDateTime": "2026-03-01T18:00:00+09:00", "endDateTime": null },
              "soundRecordings": [
                {
                  "discNumber": 1,
                  "sequenceNumber": 1,
                  "isrc": "KRA402600001",
                  "displayTitle": "봄날",
                  "versionTitle": null,
                  "displayArtistName": "가수A",
                  "parentalWarningType": "NOT_EXPLICIT",
                  "titleTrack": true,
                  "contributors": [
                    { "role": "LYRICIST", "name": "김작사" },
                    { "role": "COMPOSER", "name": "이작곡" }
                  ],
                  "fileName": "01-bomnal.flac"
                },
                {
                  "discNumber": 1,
                  "sequenceNumber": 2,
                  "isrc": "KRA402600002",
                  "displayTitle": "봄날 (Inst.)",
                  "versionTitle": "Inst.",
                  "displayArtistName": "가수A",
                  "parentalWarningType": "EXPLICIT",
                  "titleTrack": false,
                  "contributors": [],
                  "fileName": "02-bomnal-inst.wav"
                }
              ]
            }
            """;

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    ReleaseService releaseService;

    @Test
    void readsTheMetadataPartAndTheFilesIntoOneDelivery() throws Exception {
        mockMvc.perform(multipart(DELIVER)
                        .file(metadata(METADATA))
                        .file(audio("01-bomnal.flac"))
                        .file(audio("02-bomnal-inst.wav")))
                .andExpect(status().isCreated());

        ArgumentCaptor<ReleaseDelivery> delivery = ArgumentCaptor.forClass(ReleaseDelivery.class);
        ArgumentCaptor<List<MultipartFile>> files = ArgumentCaptor.captor();
        verify(releaseService).deliver(eq(DISTRIBUTOR_ID), delivery.capture(), files.capture());

        // 18:00 at +09:00 is 09:00 in UTC. A date has no time zone and is kept as written.
        assertThat(delivery.getValue()).isEqualTo(new ReleaseDelivery(
                "A-1001", "8800000000017", ReleaseType.SINGLE, "봄날", "가수A", "봄레이블", "Ballad",
                LocalDate.of(2026, 3, 1), null, "℗ 2026 봄레이블",
                new ValidityPeriod(Instant.parse("2026-03-01T09:00:00Z"), null), null,
                List.of(
                        new SoundRecording(1, 1, "KRA402600001", "봄날", null, "가수A",
                                ParentalWarningType.NOT_EXPLICIT, true,
                                List.of(new Contributor(CreditRole.LYRICIST, "김작사"),
                                        new Contributor(CreditRole.COMPOSER, "이작곡")),
                                "01-bomnal.flac"),
                        new SoundRecording(1, 2, "KRA402600002", "봄날 (Inst.)", "Inst.", "가수A",
                                ParentalWarningType.EXPLICIT, false, List.of(), "02-bomnal-inst.wav"))));
        assertThat(files.getValue()).extracting(MultipartFile::getOriginalFilename)
                .containsExactly("01-bomnal.flac", "02-bomnal-inst.wav");
    }

    @Test
    void returnsTheStoredRelease() throws Exception {
        ReleaseResponse stored = release();
        when(releaseService.deliver(eq(DISTRIBUTOR_ID), any(), any())).thenReturn(stored);

        mockMvc.perform(multipart(DELIVER).file(metadata(METADATA)).file(audio("01-bomnal.flac")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(stored.id().toString()))
                .andExpect(jsonPath("$.tracks.length()").value(2));
    }

    @Test
    void refusesAMetadataPartThatDoesNotSayItIsJson() throws Exception {
        MockMultipartFile untyped = new MockMultipartFile("metadata", "", null, METADATA.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart(DELIVER).file(untyped).file(audio("01-bomnal.flac")))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(releaseService);
    }

    @Test
    void refusesAFieldItDoesNotKnow() throws Exception {
        // "endDatetime" for "endDateTime". Dropping it would store a release that never ends.
        String misspelled = METADATA.replace("\"endDateTime\": null", "\"endDatetime\": \"2026-09-01T00:00:00+09:00\"");

        mockMvc.perform(multipart(DELIVER).file(metadata(misspelled)).file(audio("01-bomnal.flac")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(releaseService);
    }

    @Test
    void refusesValuesItCannotRead() throws Exception {
        // These fail while the JSON is read, before the service's own checks, so the answer does
        // not say which field is wrong.
        String unknownEnumValue = METADATA.replace("\"SINGLE\"", "\"MIXTAPE\"");
        String dateTimeWithoutOffset = METADATA.replace("2026-03-01T18:00:00+09:00", "2026-03-01T18:00:00");
        String brokenJson = METADATA.substring(0, METADATA.length() / 2);

        for (String unreadable : List.of(unknownEnumValue, dateTimeWithoutOffset, brokenJson)) {
            mockMvc.perform(multipart(DELIVER).file(metadata(unreadable)).file(audio("01-bomnal.flac")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Failed to read request"));
        }
        verifyNoInteractions(releaseService);
    }

    @Test
    void leavesAValueMissingFromTheJsonForTheServiceToRefuse() throws Exception {
        // The service's check names the missing field. Reading it into a primitive would fail
        // here instead, with "Failed to read request" and no field name.
        String withoutDiscNumbers = METADATA.replace("\"discNumber\": 1,", "");

        mockMvc.perform(multipart(DELIVER).file(metadata(withoutDiscNumbers)).file(audio("01-bomnal.flac")))
                .andExpect(status().isCreated());

        ArgumentCaptor<ReleaseDelivery> delivery = ArgumentCaptor.forClass(ReleaseDelivery.class);
        verify(releaseService).deliver(eq(DISTRIBUTOR_ID), delivery.capture(), any());
        assertThat(delivery.getValue().soundRecordings()).extracting(SoundRecording::discNumber)
                .containsExactly(null, null);
    }

    @Test
    void explainsWhyADeliveryIsRefused() throws Exception {
        when(releaseService.deliver(eq(DISTRIBUTOR_ID), any(), any())).thenThrow(new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "soundRecordings[1].fileName names b.wav, but no file with that name was sent."));

        mockMvc.perform(multipart(DELIVER).file(metadata(METADATA)).file(audio("01-bomnal.flac")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail")
                        .value("soundRecordings[1].fileName names b.wav, but no file with that name was sent."));
    }

    @Test
    void returnsAReleaseWithItsTracksInOrder() throws Exception {
        ReleaseResponse release = release();
        when(releaseService.get(release.id())).thenReturn(release);

        mockMvc.perform(get("/api/v1/releases/" + release.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(release.id().toString()))
                .andExpect(jsonPath("$.distributorId").value(DISTRIBUTOR_ID.toString()))
                .andExpect(jsonPath("$.distributorName").value("Distributor A"))
                .andExpect(jsonPath("$.cover").isEmpty())
                .andExpect(jsonPath("$.distributorReleaseId").value("A-1001"))
                .andExpect(jsonPath("$.icpn").value("8800000000017"))
                .andExpect(jsonPath("$.releaseType").value("SINGLE"))
                .andExpect(jsonPath("$.displayTitle").value("봄날"))
                .andExpect(jsonPath("$.releaseDate").value("2026-03-01"))
                .andExpect(jsonPath("$.originalReleaseDate").isEmpty())
                .andExpect(jsonPath("$.pLine").value("℗ 2026 봄레이블"))
                .andExpect(jsonPath("$.validityPeriod.startDateTime").value("2026-03-01T09:00:00Z"))
                .andExpect(jsonPath("$.validityPeriod.endDateTime").isEmpty())
                .andExpect(jsonPath("$.tracks.length()").value(2))
                .andExpect(jsonPath("$.tracks[0].sequenceNumber").value(1))
                .andExpect(jsonPath("$.tracks[0].isrc").value("KRA402600001"))
                .andExpect(jsonPath("$.tracks[0].parentalWarningType").value("NOT_EXPLICIT"))
                .andExpect(jsonPath("$.tracks[0].titleTrack").value(true))
                .andExpect(jsonPath("$.tracks[0].contributors[0].role").value("LYRICIST"))
                .andExpect(jsonPath("$.tracks[0].contributors[0].name").value("김작사"))
                .andExpect(jsonPath("$.tracks[0].upload.status").value("READY"))
                .andExpect(jsonPath("$.tracks[0].upload.transcode.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.tracks[0].playable").value(true))
                .andExpect(jsonPath("$.tracks[1].sequenceNumber").value(2))
                .andExpect(jsonPath("$.tracks[1].upload.status").value("REJECTED"))
                .andExpect(jsonPath("$.tracks[1].upload.failureReason").value("Not PCM."))
                .andExpect(jsonPath("$.tracks[1].playable").value(false));
    }

    @Test
    void answersNotFoundForAnUnknownRelease() throws Exception {
        UUID id = UUID.randomUUID();
        when(releaseService.get(id)).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No release has the id " + id + "."));

        mockMvc.perform(get("/api/v1/releases/" + id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No release has the id " + id + "."));
    }

    /** A stored single with two tracks: the first transcoded and playable, the second rejected. */
    private static ReleaseResponse release() {
        Instant createdAt = Instant.parse("2026-02-01T00:00:00Z");
        UUID firstUpload = UUID.randomUUID();
        UUID secondUpload = UUID.randomUUID();
        TrackResponse first = new TrackResponse(UUID.randomUUID(), 1, 1, "KRA402600001", "봄날", null, "가수A",
                ParentalWarningType.NOT_EXPLICIT, true, List.of(new Contributor(CreditRole.LYRICIST, "김작사")),
                new UploadResponse(firstUpload, "01-bomnal.flac", 10, UploadStatus.READY, null, createdAt,
                        new TranscodeJobResponse(UUID.randomUUID(), TranscodeJobStatus.SUCCEEDED, "hls/u/j/master.m3u8"),
                        true),
                true);
        TrackResponse second = new TrackResponse(UUID.randomUUID(), 1, 2, "KRA402600002", "봄날 (Inst.)", "Inst.",
                "가수A", ParentalWarningType.NOT_EXPLICIT, false, List.of(),
                new UploadResponse(secondUpload, "02-bomnal-inst.wav", 10, UploadStatus.REJECTED, "Not PCM.",
                        createdAt, null, false),
                false);
        return new ReleaseResponse(UUID.randomUUID(), DISTRIBUTOR_ID, "Distributor A", "A-1001", "8800000000017", ReleaseType.SINGLE,
                "봄날", "가수A", "봄레이블", "Ballad", LocalDate.of(2026, 3, 1), null, "℗ 2026 봄레이블",
                new ValidityPeriod(Instant.parse("2026-03-01T09:00:00Z"), null), createdAt, null, List.of(first, second));
    }

    /** The metadata part as a client must send it: JSON, and labelled as JSON. */
    private static MockMultipartFile metadata(String json) {
        return new MockMultipartFile("metadata", "", "application/json", json.getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile audio(String filename) {
        return new MockMultipartFile("files", filename, null, "content".getBytes(StandardCharsets.US_ASCII));
    }

}
