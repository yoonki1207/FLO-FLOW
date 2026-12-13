package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.CreditRole;
import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.ReleaseType;
import io.github.yoonki1207.floflow.api.domain.Track;
import io.github.yoonki1207.floflow.api.domain.TrackCredit;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.Contributor;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ParentalWarningType;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.SoundRecording;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ValidityPeriod;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse.TrackResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import io.github.yoonki1207.floflow.api.repository.ReleaseCoverRepository;
import io.github.yoonki1207.floflow.api.repository.ReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.TrackCreditRepository;
import io.github.yoonki1207.floflow.api.repository.TrackRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.UploadQueues;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.repository.CrudRepository;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

class ReleaseServiceTests {

    // The first bytes of each kind of file. "____" stands in for bytes the check ignores.
    private static final String WAV_CONTENT = "RIFF____WAVEfmt ";
    private static final String FLAC_CONTENT = "fLaC____";
    private static final String MP3_CONTENT = "ID3_____________";

    private static final UUID DISTRIBUTOR_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final Instant AVAILABLE_FROM = Instant.parse("2026-03-01T09:00:00Z");
    private static final Instant AVAILABLE_UNTIL = Instant.parse("2026-09-01T09:00:00Z");

    // Stand-ins that record calls instead of talking to real storage or a database. The
    // transaction manager stand-in lets the test see where a transaction begins and commits.
    private final S3Client s3Client = mock(S3Client.class);
    private final DistributorRepository distributorRepository = mock(DistributorRepository.class);
    private final ReleaseRepository releaseRepository = mock(ReleaseRepository.class);
    private final TrackRepository trackRepository = mock(TrackRepository.class);
    private final TrackCreditRepository trackCreditRepository = mock(TrackCreditRepository.class);
    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final TranscodeJobService transcodeJobService = mock(TranscodeJobService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionTemplate transaction = new TransactionTemplate(transactionManager);
    // The real upload service on top of the stand-ins, so each file gets the real check.
    private final UploadService uploadService = new UploadService(
            s3Client, new S3Properties(null, null, null, null, "test-bucket"), uploadRepository,
            outbox, transcodeJobService, transaction);
    private final ReleaseCoverRepository covers = mock(ReleaseCoverRepository.class);
    private final CoverService coverService = new CoverService(
            s3Client, new S3Properties(null, null, null, null, "test-bucket"), covers, outbox, Duration.ofMinutes(30));
    private final ReleaseService service = new ReleaseService(
            distributorRepository, releaseRepository, trackRepository, trackCreditRepository,
            uploadRepository, uploadService, transcodeJobService, coverService, transaction);

    @BeforeEach
    void theDistributorExistsAndSaveReturnsWhatItWasGiven() {
        when(distributorRepository.findById(DISTRIBUTOR_ID)).thenReturn(Optional.of(distributor(null)));
        when(uploadRepository.save(any(Upload.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void storesEveryFileThenSavesEveryRowInOneTransaction() {
        service.deliver(DISTRIBUTOR_ID,
                delivery(
                        recording(1, "a.wav", new Contributor(CreditRole.COMPOSER, "Lee")),
                        recording(2, "b.flac", new Contributor(CreditRole.COMPOSER, "Lee"))),
                List.of(file("a.wav", WAV_CONTENT), file("b.flac", FLAC_CONTENT)));

        // Both files first, outside the transaction; then every row and request inside one.
        InOrder order = inOrder(s3Client, transactionManager, releaseRepository, uploadRepository, outbox,
                trackRepository, trackCreditRepository);
        order.verify(s3Client, times(2)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        order.verify(transactionManager).getTransaction(any());
        order.verify(releaseRepository).save(any(Release.class));
        for (int track = 0; track < 2; track++) {
            order.verify(uploadRepository).save(any(Upload.class));
            order.verify(outbox).enqueue(eq(UploadQueues.VALIDATION_REQUESTS), any());
            order.verify(trackRepository).save(any(Track.class));
            order.verify(trackCreditRepository).save(any(TrackCredit.class));
        }
        order.verify(transactionManager).commit(any());
        verify(transactionManager, times(1)).getTransaction(any());
    }

    @Test
    void checksAndCopiesFilesAlreadyInStorageWithoutWritingAnyRow() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), FLAC_CONTENT.getBytes(StandardCharsets.US_ASCII)));

        ReleaseService.StoredFiles originals = service.checkAndStore(DISTRIBUTOR_ID,
                delivery(recording(1, "a.flac"), recording(2, "b.flac")),
                List.of(new DeliveredFile.InBucket("drop-bucket", "d/batch/album/resources/b.flac",
                                "b.flac", 20, "etag-b"),
                        new DeliveredFile.InBucket("drop-bucket", "d/batch/album/resources/a.flac",
                                "a.flac", 10, "etag-a")));

        // One stored file per track, in the order of the tracks, not of the files.
        assertThat(originals.tracks()).extracting(UploadService.StoredOriginal::filename).containsExactly("a.flac", "b.flac");
        // The storage copies each file; none is sent from here.
        verify(s3Client, times(2)).copyObject(any(CopyObjectRequest.class));
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        // The rows are record()'s part, written in a transaction the caller opens.
        verifyNoInteractions(transactionManager, outbox, trackRepository, trackCreditRepository);
        verify(releaseRepository, never()).save(any());
        verify(uploadRepository, never()).save(any());
    }

    @Test
    void storesNothingWhenTheThirdFileFailsItsCheck() {
        // The first two files are fine. Checking all of them comes before storing any of them.
        assertRefused(HttpStatus.BAD_REQUEST, "File c.wav: The file content is not a valid WAV file.",
                delivery(recording(1, "a.wav"), recording(2, "b.flac"), recording(3, "c.wav")),
                file("a.wav", WAV_CONTENT), file("b.flac", FLAC_CONTENT), file("c.wav", MP3_CONTENT));
    }

    @Test
    void namesTheFileWithAnExtensionItDoesNotAccept() {
        assertRefused(HttpStatus.BAD_REQUEST, "File b.mp3: Only .wav and .flac files are accepted.",
                delivery(recording(1, "a.wav"), recording(2, "b.mp3")),
                file("a.wav", WAV_CONTENT), file("b.mp3", MP3_CONTENT));
    }

    @Test
    void refusesADeliveryThatLacksAFileATrackNames() {
        assertRefused(HttpStatus.BAD_REQUEST,
                "soundRecordings[1].fileName names b.wav, but no file with that name was sent.",
                delivery(recording(1, "a.wav"), recording(2, "b.wav")),
                file("a.wav", WAV_CONTENT));
    }

    @Test
    void refusesADeliveryWithAFileNoTrackNames() {
        assertRefused(HttpStatus.BAD_REQUEST, "No soundRecordings item names the file extra.wav.",
                delivery(recording(1, "a.wav")),
                file("a.wav", WAV_CONTENT), file("extra.wav", WAV_CONTENT));
    }

    @Test
    void checksTheCoverBeforeStoringAnything() {
        MultipartFile audio = file("a.wav", WAV_CONTENT);
        assertRefused(HttpStatus.BAD_REQUEST, "coverFileName names art.jpg, but no file with that name was sent.",
                withCover("art.jpg"), audio);
        assertRefused(HttpStatus.BAD_REQUEST, "coverFileName is required.", withCover(" "), audio);
        assertRefused(HttpStatus.BAD_REQUEST, "More than one file is named art.png.", withCover("art.png"), audio,
                file("art.png", "one"), file("art.png", "two"));
        assertRefused(HttpStatus.BAD_REQUEST, "soundRecordings[0].fileName and coverFileName name the same file.",
                withCover("a.wav"), audio);
        assertRefused(HttpStatus.BAD_REQUEST, "The cover must be a .jpg, .jpeg or .png file.",
                withCover("art.svg"), audio, file("art.svg", "<svg/>"));
        assertRefused(HttpStatus.BAD_REQUEST, "The cover is empty or larger than 10 MiB.",
                withCover("art.png"), audio, file("art.png", ""));
        MultipartFile tooLarge = mock(MultipartFile.class);
        when(tooLarge.getSize()).thenReturn(CoverRequest.MAX_BYTES + 1);
        when(tooLarge.getOriginalFilename()).thenReturn("art.png");
        assertRefused(HttpStatus.BAD_REQUEST, "The cover is empty or larger than 10 MiB.",
                withCover("art.png"), audio, tooLarge);
        assertRefused(HttpStatus.BAD_REQUEST, "No soundRecordings item names the file extra.png.",
                withCover("art.jpg"), audio, file("art.jpg", "one"), file("extra.png", "two"));
    }

    @Test
    void queuesTheCoverInTheSameTransactionAsTheAudioAndNormalizesItsKey() {
        String jamo = Normalizer.normalize("사계.JPEG", Normalizer.Form.NFD);
        ReleaseResponse response = service.deliver(DISTRIBUTOR_ID, withCover("사계.JPEG"),
                List.of(file(jamo, "image"), file("a.wav", WAV_CONTENT)));

        ArgumentCaptor<CoverRequest> request = ArgumentCaptor.forClass(CoverRequest.class);
        InOrder order = inOrder(s3Client, transactionManager, releaseRepository, covers, outbox);
        order.verify(s3Client, times(2)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        order.verify(transactionManager).getTransaction(any());
        order.verify(releaseRepository).save(any());
        order.verify(covers).save(any());
        order.verify(outbox).enqueue(eq(CoverQueues.REQUESTS), request.capture());
        order.verify(outbox).enqueue(eq(UploadQueues.VALIDATION_REQUESTS), any());
        order.verify(transactionManager).commit(any());
        assertThat(request.getValue().originalKey()).isEqualTo("covers/originals/" + request.getValue().coverId() + ".jpg");
        assertThat(response.tracks()).hasSize(1);
        assertThat(response.cover().thumbnailUrl()).isNull();
        assertThat(response.distributorName()).isEqualTo("Distributor A");
    }

    private static ReleaseDelivery withCover(String name) {
        return new ReleaseDelivery("A-1001", "8800000000017", ReleaseType.SINGLE, "Spring Day", "Artist A",
                "Spring Label", "Ballad", LocalDate.parse("2026-03-01"), null, null,
                new ValidityPeriod(AVAILABLE_FROM, null), name, List.of(recording(1, "a.wav")));
    }

    @Test
    void refusesTwoTracksThatNameTheSameFile() {
        assertRefused(HttpStatus.BAD_REQUEST,
                "soundRecordings[1].fileName names a.wav, which soundRecordings[0] already names.",
                delivery(recording(1, "a.wav"), recording(2, "a.wav")),
                file("a.wav", WAV_CONTENT));
    }

    @Test
    void refusesTwoFilesWithTheSameName() {
        assertRefused(HttpStatus.BAD_REQUEST, "More than one file is named a.wav.",
                delivery(recording(1, "a.wav")),
                file("a.wav", WAV_CONTENT), file("a.wav", WAV_CONTENT));
    }

    @Test
    void matchesAHangulFileNameWhicheverWayItIsWritten() {
        // The same name as whole syllables and as separate jamo.
        String syllables = Normalizer.normalize("봄날.wav", Normalizer.Form.NFC);
        String jamo = Normalizer.normalize("봄날.wav", Normalizer.Form.NFD);

        ReleaseResponse response = service.deliver(DISTRIBUTOR_ID, delivery(recording(1, syllables)),
                List.of(file(jamo, WAV_CONTENT)));

        assertThat(response.tracks()).hasSize(1);
    }

    @Test
    void answersConflictForAReleaseTheDistributorAlreadyDelivered() {
        when(releaseRepository.existsByDistributorIdAndDistributorReleaseId(DISTRIBUTOR_ID, "A-1001"))
                .thenReturn(true);

        assertRefused(HttpStatus.CONFLICT,
                "This distributor already delivered a release with the distributorReleaseId A-1001.",
                delivery(recording(1, "a.wav")),
                file("a.wav", WAV_CONTENT));
    }

    @Test
    void answersNotFoundForAnUnknownDistributor() {
        UUID unknown = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000009");
        when(distributorRepository.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deliver(unknown, delivery(recording(1, "a.wav")),
                List.of(file("a.wav", WAV_CONTENT))))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getReason()).isEqualTo("No distributor has the id " + unknown + ".");
                });
        assertNothingStored();
    }

    @Test
    void namesTheFieldThatIsWrong() {
        MockMultipartFile a = file("a.wav", WAV_CONTENT);
        MockMultipartFile b = file("b.wav", WAV_CONTENT);

        assertRefused(HttpStatus.BAD_REQUEST, "displayTitle is required.",
                delivery(" ", null, recording(1, "a.wav")), a);
        assertRefused(HttpStatus.BAD_REQUEST, "displayTitle must be at most 500 characters.",
                delivery("x".repeat(501), null, recording(1, "a.wav")), a);
        assertRefused(HttpStatus.BAD_REQUEST,
                "validityPeriod.endDateTime must be after validityPeriod.startDateTime.",
                delivery("Spring Day", AVAILABLE_FROM.minusSeconds(1), recording(1, "a.wav")), a);
        assertRefused(HttpStatus.BAD_REQUEST, "soundRecordings must have at least one item.",
                delivery());
        assertRefused(HttpStatus.BAD_REQUEST,
                "soundRecordings[1].isrc must be 2 capital letters, 3 capital letters or digits, then 7 digits.",
                delivery(recording(1, "a.wav"), recording(1, 2, "kra402600002", "b.wav")), a, b);
        assertRefused(HttpStatus.BAD_REQUEST,
                "soundRecordings[1] has the same discNumber and sequenceNumber as soundRecordings[0].",
                delivery(recording(1, "a.wav"), recording(1, "b.wav")), a, b);
        assertRefused(HttpStatus.BAD_REQUEST, "soundRecordings[0].sequenceNumber must be 1 or greater.",
                delivery(recording(0, "a.wav")), a);
        // What a number missing from the JSON turns into.
        assertRefused(HttpStatus.BAD_REQUEST, "soundRecordings[0].discNumber is required.",
                delivery(recording(null, 1, "KRA402600001", "a.wav")), a);
        assertRefused(HttpStatus.BAD_REQUEST, "soundRecordings[0].contributors[0].name is required.",
                delivery(recording(1, "a.wav", new Contributor(CreditRole.LYRICIST, null))), a);
    }

    @Test
    void turnsADeliveryIntoRows() {
        ReleaseDelivery delivery = new ReleaseDelivery("A-1001", "8800000000017", ReleaseType.EP, "Spring Day",
                "Artist A", "Spring Label", "Ballad", LocalDate.parse("2026-03-01"), LocalDate.parse("2020-05-05"),
                "℗ 2026 Spring Label", new ValidityPeriod(AVAILABLE_FROM, AVAILABLE_UNTIL), null,
                List.of(new SoundRecording(2, 3, "KRA402600001", "Spring Day", "Inst.", "Artist B",
                        ParentalWarningType.EXPLICIT, true,
                        List.of(new Contributor(CreditRole.LYRICIST, "Kim"),
                                new Contributor(CreditRole.COMPOSER, "Lee"),
                                new Contributor(CreditRole.LYRICIST, "Park"),
                                new Contributor(CreditRole.ARRANGER, "Jung"),
                                new Contributor(CreditRole.COMPOSER, "Choi")),
                        "a.flac")));

        service.deliver(DISTRIBUTOR_ID, delivery, List.of(file("a.flac", FLAC_CONTENT)));

        Release release = saved(releaseRepository, Release.class);
        assertThat(release.getDistributorId()).isEqualTo(DISTRIBUTOR_ID);
        assertThat(release.getDistributorReleaseId()).isEqualTo("A-1001");
        assertThat(release.getUpc()).isEqualTo("8800000000017");
        assertThat(release.getReleaseType()).isEqualTo(ReleaseType.EP);
        assertThat(release.getTitle()).isEqualTo("Spring Day");
        assertThat(release.getDisplayArtist()).isEqualTo("Artist A");
        assertThat(release.getLabelName()).isEqualTo("Spring Label");
        assertThat(release.getGenre()).isEqualTo("Ballad");
        assertThat(release.getReleaseDate()).isEqualTo("2026-03-01");
        assertThat(release.getOriginalReleaseDate()).isEqualTo("2020-05-05");
        assertThat(release.getPLine()).isEqualTo("℗ 2026 Spring Label");
        assertThat(release.getAvailableFrom()).isEqualTo(AVAILABLE_FROM);
        assertThat(release.getAvailableUntil()).isEqualTo(AVAILABLE_UNTIL);
        assertThat(release.getCreatedAt()).isNotNull();

        Upload upload = saved(uploadRepository, Upload.class);
        assertThat(upload.getOriginalFilename()).isEqualTo("a.flac");
        assertThat(upload.getFormat()).isEqualTo(AudioFormat.FLAC);
        assertThat(upload.getStatus()).isEqualTo(UploadStatus.PENDING);

        Track track = saved(trackRepository, Track.class);
        assertThat(track.getReleaseId()).isEqualTo(release.getId());
        assertThat(track.getUploadId()).isEqualTo(upload.getId());
        assertThat(track.getDiscNumber()).isEqualTo(2);
        assertThat(track.getTrackNumber()).isEqualTo(3);
        assertThat(track.getIsrc()).isEqualTo("KRA402600001");
        assertThat(track.getTitle()).isEqualTo("Spring Day");
        assertThat(track.getVersionTitle()).isEqualTo("Inst.");
        assertThat(track.getDisplayArtist()).isEqualTo("Artist B");
        assertThat(track.isExplicit()).isTrue();
        assertThat(track.isTitleTrack()).isTrue();

        // Each role counts its own places, in the order the delivery listed the people.
        ArgumentCaptor<TrackCredit> credits = ArgumentCaptor.forClass(TrackCredit.class);
        verify(trackCreditRepository, times(5)).save(credits.capture());
        assertThat(credits.getAllValues()).allSatisfy(credit -> assertThat(credit.getTrackId()).isEqualTo(track.getId()));
        assertThat(credits.getAllValues())
                .extracting(TrackCredit::getRole, TrackCredit::getName, TrackCredit::getSortOrder)
                .containsExactly(
                        tuple(CreditRole.LYRICIST, "Kim", 1),
                        tuple(CreditRole.COMPOSER, "Lee", 1),
                        tuple(CreditRole.LYRICIST, "Park", 2),
                        tuple(CreditRole.ARRANGER, "Jung", 1),
                        tuple(CreditRole.COMPOSER, "Choi", 2));
    }

    @Test
    void datesEachUploadFromWhenItsRowIsWrittenNotFromWhenItsFileWasSent() {
        // A real delivery can spend minutes storing files. The deadline for the worker's verdict
        // counts from the upload's creation time, so that time must not start before the files are in.
        AtomicReference<Instant> lastFileStored = new AtomicReference<>();
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenAnswer(call -> {
            lastFileStored.set(Instant.now());
            return null;
        });

        service.deliver(DISTRIBUTOR_ID,
                delivery(recording(1, "a.wav"), recording(2, "b.flac")),
                List.of(file("a.wav", WAV_CONTENT), file("b.flac", FLAC_CONTENT)));

        ArgumentCaptor<Upload> uploads = ArgumentCaptor.forClass(Upload.class);
        verify(uploadRepository, times(2)).save(uploads.capture());
        assertThat(uploads.getAllValues()).allSatisfy(upload ->
                assertThat(upload.getCreatedAt()).isAfterOrEqualTo(lastFileStored.get()));
    }

    @Test
    void answersADeliveryWithItsTracksInPlayingOrder() {
        // Listed out of order: the second track first.
        ReleaseResponse response = service.deliver(DISTRIBUTOR_ID,
                delivery(recording(2, "b.flac"), recording(1, "a.wav")),
                List.of(file("a.wav", WAV_CONTENT), file("b.flac", FLAC_CONTENT)));

        assertThat(response.id()).isNotNull();
        assertThat(response.icpn()).isEqualTo("8800000000017");
        assertThat(response.validityPeriod()).isEqualTo(new ValidityPeriod(AVAILABLE_FROM, null));
        assertThat(response.tracks()).extracting(TrackResponse::sequenceNumber).containsExactly(1, 2);
        assertThat(response.tracks()).extracting(track -> track.upload().filename()).containsExactly("a.wav", "b.flac");
        // Nothing has been checked or transcoded yet.
        assertThat(response.tracks()).allSatisfy(track -> {
            assertThat(track.upload().status()).isEqualTo(UploadStatus.PENDING);
            assertThat(track.upload().transcode()).isNull();
            assertThat(track.playable()).isFalse();
        });
    }

    @Test
    void getsAReleaseWithItsTracksInPlayingOrderAndItsCreditsByRole() {
        Release release = release(AVAILABLE_FROM, null);
        Upload firstUpload = upload("a.wav");
        Upload secondUpload = upload("b.wav");
        Track first = track(release, firstUpload, 1, 1);
        Track second = track(release, secondUpload, 1, 2);
        TranscodeJob succeeded = succeededJob(firstUpload.getId());
        when(releaseRepository.findById(release.getId())).thenReturn(Optional.of(release));
        // The database gives rows back in no particular order.
        when(trackRepository.findByReleaseId(release.getId())).thenReturn(List.of(second, first));
        when(trackCreditRepository.findByTrackIdIn(List.of(second.getId(), first.getId()))).thenReturn(List.of(
                new TrackCredit(UUID.randomUUID(), first.getId(), CreditRole.ARRANGER, "Jung", 1),
                new TrackCredit(UUID.randomUUID(), first.getId(), CreditRole.LYRICIST, "Park", 2),
                new TrackCredit(UUID.randomUUID(), first.getId(), CreditRole.COMPOSER, "Lee", 1),
                new TrackCredit(UUID.randomUUID(), first.getId(), CreditRole.LYRICIST, "Kim", 1)));
        when(uploadRepository.findAllById(List.of(secondUpload.getId(), firstUpload.getId())))
                .thenReturn(List.of(firstUpload, secondUpload));
        when(transcodeJobService.latestJobs(List.of(secondUpload.getId(), firstUpload.getId())))
                .thenReturn(Map.of(firstUpload.getId(), succeeded));

        ReleaseResponse response = service.get(release.getId());

        assertThat(response.id()).isEqualTo(release.getId());
        assertThat(response.displayTitle()).isEqualTo("Spring Day");
        assertThat(response.tracks()).extracting(TrackResponse::id).containsExactly(first.getId(), second.getId());
        assertThat(response.tracks().get(0).contributors()).containsExactly(
                new Contributor(CreditRole.LYRICIST, "Kim"),
                new Contributor(CreditRole.LYRICIST, "Park"),
                new Contributor(CreditRole.COMPOSER, "Lee"),
                new Contributor(CreditRole.ARRANGER, "Jung"));
        assertThat(response.tracks().get(1).contributors()).isEmpty();
        // Only the first track has been transcoded.
        assertThat(response.tracks().get(0).upload().transcode().id()).isEqualTo(succeeded.getId());
        assertThat(response.tracks().get(0).playable()).isTrue();
        assertThat(response.tracks().get(1).upload().transcode()).isNull();
        assertThat(response.tracks().get(1).playable()).isFalse();
    }

    @Test
    void answersNotFoundForAnUnknownRelease() {
        UUID unknown = UUID.randomUUID();
        when(releaseRepository.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(unknown))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getReason()).isEqualTo("No release has the id " + unknown + ".");
                });
    }

    @Test
    void aTrackIsPlayableFromTheStartOfItsPeriodUpToButNotAtItsEnd() {
        Release release = release(AVAILABLE_FROM, AVAILABLE_UNTIL);
        Distributor distributor = distributor(null);
        TranscodeJob job = succeededJob(UUID.randomUUID());

        assertThat(ReleaseService.playable(release, distributor, job, AVAILABLE_FROM.minusNanos(1))).isFalse();
        assertThat(ReleaseService.playable(release, distributor, job, AVAILABLE_FROM)).isTrue();
        assertThat(ReleaseService.playable(release, distributor, job, AVAILABLE_UNTIL.minusNanos(1))).isTrue();
        assertThat(ReleaseService.playable(release, distributor, job, AVAILABLE_UNTIL)).isFalse();
    }

    @Test
    void aPeriodWithNoEndDoesNotEnd() {
        Release release = release(AVAILABLE_FROM, null);

        assertThat(ReleaseService.playable(release, distributor(null), succeededJob(UUID.randomUUID()),
                Instant.parse("2099-01-01T00:00:00Z"))).isTrue();
    }

    @Test
    void aTrackIsPlayableOnlyWhileItsDistributorsContractHasNotEnded() {
        Release release = release(AVAILABLE_FROM, null);
        TranscodeJob job = succeededJob(UUID.randomUUID());
        Instant now = Instant.parse("2026-06-01T00:00:00Z");

        // No end date: the contract does not end.
        assertThat(ReleaseService.playable(release, distributor(null), job, now)).isTrue();
        assertThat(ReleaseService.playable(release, distributor(now.plusNanos(1)), job, now)).isTrue();
        assertThat(ReleaseService.playable(release, distributor(now), job, now)).isFalse();
        assertThat(ReleaseService.playable(release, distributor(now.minusSeconds(1)), job, now)).isFalse();
    }

    @Test
    void aTrackIsPlayableOnlyOnceItsDistributorsContractHasStarted() {
        Release release = release(AVAILABLE_FROM, null);
        TranscodeJob job = succeededJob(UUID.randomUUID());
        Instant now = Instant.parse("2026-06-01T00:00:00Z");

        assertThat(ReleaseService.playable(release, distributor(now.plusNanos(1), null), job, now)).isFalse();
        assertThat(ReleaseService.playable(release, distributor(now, null), job, now)).isTrue();
    }

    @Test
    void aTrackIsPlayableOnlyOnceItsNewestTranscodeJobSucceeded() {
        Release release = release(AVAILABLE_FROM, null);
        Distributor distributor = distributor(null);
        Instant now = Instant.parse("2026-06-01T00:00:00Z");
        TranscodeJob queued = new TranscodeJob(UUID.randomUUID(), UUID.randomUUID(), now);

        assertThat(ReleaseService.playable(release, distributor, null, now)).isFalse();
        assertThat(ReleaseService.playable(release, distributor, queued, now)).isFalse();
        assertThat(ReleaseService.playable(release, distributor, succeededJob(UUID.randomUUID()), now)).isTrue();
    }

    /** A refused delivery must fail with the given status and reason, and must store nothing. */
    private void assertRefused(HttpStatus status, String reason, ReleaseDelivery delivery, MultipartFile... files) {
        assertThatThrownBy(() -> service.deliver(DISTRIBUTOR_ID, delivery, List.of(files)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(status);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
        assertNothingStored();
    }

    /** No file in storage, no row, no request, and no transaction even begun. */
    private void assertNothingStored() {
        verifyNoInteractions(s3Client, outbox, transactionManager, trackRepository, trackCreditRepository, covers);
        verify(releaseRepository, never()).save(any());
        verify(uploadRepository, never()).save(any());
    }

    /** The one row of this type the service saved. */
    private static <T> T saved(CrudRepository<T, UUID> repository, Class<T> type) {
        ArgumentCaptor<T> row = ArgumentCaptor.forClass(type);
        verify(repository).save(row.capture());
        return row.getValue();
    }

    private static ReleaseDelivery delivery(SoundRecording... recordings) {
        return delivery("Spring Day", null, recordings);
    }

    private static ReleaseDelivery delivery(String displayTitle, Instant endDateTime, SoundRecording... recordings) {
        return new ReleaseDelivery("A-1001", "8800000000017", ReleaseType.ALBUM, displayTitle, "Artist A",
                "Spring Label", "Ballad", LocalDate.parse("2026-03-01"), null, "℗ 2026 Spring Label",
                new ValidityPeriod(AVAILABLE_FROM, endDateTime), null, List.of(recordings));
    }

    /** A track on disc 1 with a valid ISRC of its own. */
    private static SoundRecording recording(int sequenceNumber, String fileName, Contributor... contributors) {
        return recording(1, sequenceNumber, "KRA40260000" + sequenceNumber, fileName, contributors);
    }

    private static SoundRecording recording(Integer discNumber, int sequenceNumber, String isrc, String fileName,
            Contributor... contributors) {
        return new SoundRecording(discNumber, sequenceNumber, isrc, "Track " + sequenceNumber, null, "Artist A",
                ParentalWarningType.NOT_EXPLICIT, sequenceNumber == 1, List.of(contributors), fileName);
    }

    private static Distributor distributor(Instant contractEndsAt) {
        return distributor(Instant.parse("2026-01-01T00:00:00Z"), contractEndsAt);
    }

    private static Distributor distributor(Instant contractStartsAt, Instant contractEndsAt) {
        return new Distributor(DISTRIBUTOR_ID, "Distributor A", contractStartsAt, contractEndsAt,
                Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static Release release(Instant availableFrom, Instant availableUntil) {
        return new Release(UUID.randomUUID(), DISTRIBUTOR_ID, "A-1001", "8800000000017", "Spring Day", "Artist A",
                ReleaseType.ALBUM, "Spring Label", null, LocalDate.parse("2026-03-01"), null, null,
                availableFrom, availableUntil, Instant.parse("2026-02-01T00:00:00Z"));
    }

    private static Track track(Release release, Upload upload, int discNumber, int trackNumber) {
        return new Track(UUID.randomUUID(), release.getId(), upload.getId(), discNumber, trackNumber,
                "KRA40260000" + trackNumber, "Track " + trackNumber, null, "Artist A", false, trackNumber == 1);
    }

    private static Upload upload(String filename) {
        return new Upload(UUID.randomUUID(), filename, AudioFormat.WAV, 10, Instant.parse("2026-02-01T00:00:00Z"));
    }

    private static TranscodeJob succeededJob(UUID uploadId) {
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), uploadId, Instant.parse("2026-02-01T00:00:00Z"));
        job.succeed("hls/u/j/master.m3u8");
        return job;
    }

    private static MockMultipartFile file(String filename, String content) {
        return new MockMultipartFile("files", filename, null, content.getBytes(StandardCharsets.US_ASCII));
    }

}
