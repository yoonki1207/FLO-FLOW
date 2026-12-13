package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.CreditRole;
import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.api.domain.Track;
import io.github.yoonki1207.floflow.api.domain.TrackCredit;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.dto.CoverResponse;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.Contributor;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ParentalWarningType;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.SoundRecording;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery.ValidityPeriod;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse.TrackResponse;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import io.github.yoonki1207.floflow.api.repository.ReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.TrackCreditRepository;
import io.github.yoonki1207.floflow.api.repository.TrackRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.service.CoverService.StoredCover;
import io.github.yoonki1207.floflow.api.service.UploadService.StoredOriginal;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Releases delivered by distributors: takes a delivery in, and shows a stored release with
 * whether each of its tracks can be played.
 */
@Service
public class ReleaseService {

    /** Two letters for the country, three letters or digits for the registrant, seven digits. */
    private static final Pattern ISRC = Pattern.compile("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}");

    /** A UPC has 12 digits, an EAN 13, and a GTIN 14. */
    private static final Pattern ICPN = Pattern.compile("[0-9]{12,14}");

    private final DistributorRepository distributorRepository;
    private final ReleaseRepository releaseRepository;
    private final TrackRepository trackRepository;
    private final TrackCreditRepository trackCreditRepository;
    private final UploadRepository uploadRepository;
    private final UploadService uploadService;
    private final TranscodeJobService transcodeJobService;
    private final CoverService coverService;
    private final TransactionTemplate transaction;

    public ReleaseService(DistributorRepository distributorRepository, ReleaseRepository releaseRepository,
            TrackRepository trackRepository, TrackCreditRepository trackCreditRepository,
            UploadRepository uploadRepository, UploadService uploadService, TranscodeJobService transcodeJobService,
            CoverService coverService, TransactionTemplate transaction) {
        this.distributorRepository = distributorRepository;
        this.releaseRepository = releaseRepository;
        this.trackRepository = trackRepository;
        this.trackCreditRepository = trackCreditRepository;
        this.uploadRepository = uploadRepository;
        this.uploadService = uploadService;
        this.transcodeJobService = transcodeJobService;
        this.coverService = coverService;
        this.transaction = transaction;
    }

    /**
     * Takes in one release: its description, tracks and optional cover. Delivery checks run
     * before anything is stored, so a delivery that is refused leaves nothing behind.
     *
     * <p>The checks are written here, not as annotations on {@link ReleaseDelivery}, so they
     * apply whatever format the delivery arrived in.
     *
     * @param files the audio files and optional cover, matched by name
     * @throws ResponseStatusException with 404 for an unknown distributor, 400 with the field or
     *                                 file that is wrong, or 409 if the distributor already
     *                                 delivered this release
     */
    public ReleaseResponse deliver(UUID distributorId, ReleaseDelivery delivery, List<MultipartFile> files) {
        Distributor distributor = distributorRepository.findById(distributorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No distributor has the id " + distributorId + "."));
        StoredFiles originals = checkAndStore(
                distributorId, delivery, files.stream().map(DeliveredFile.Sent::new).toList());

        // Every row and every request to check a file is saved together or not at all.
        Stored stored = transaction.execute(status -> record(distributorId, delivery, originals));

        // New uploads have not been checked yet, so none has a transcode job.
        return response(stored.release(), distributor, stored.tracks(), stored.credits(), stored.uploads(),
                Map.of(), stored.cover(), Instant.now());
    }

    private record MatchedFiles(List<DeliveredFile> tracks, DeliveredFile cover) {
    }

    public record StoredFiles(List<StoredOriginal> tracks, StoredCover cover) {
    }

    /**
     * Checks a delivery and stores its media files, in that order, without writing to the
     * database. {@link #record} writes the rows afterwards. The two are separate so a caller can
     * put changes of its own into the transaction that writes the rows.
     *
     * @param files the audio files and optional cover, however they arrived
     * @return the audio originals in track order, plus the cover if present
     * @throws ResponseStatusException with 400 and the field or file that is wrong, or 409 if the
     *                                 distributor already delivered this release
     */
    public StoredFiles checkAndStore(UUID distributorId, ReleaseDelivery delivery,
            List<? extends DeliveredFile> files) {
        checkValues(delivery);
        MatchedFiles matched = matchFiles(delivery, files);
        if (releaseRepository.existsByDistributorIdAndDistributorReleaseId(
                distributorId, delivery.distributorReleaseId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This distributor already delivered a release with the distributorReleaseId "
                            + delivery.distributorReleaseId() + ".");
        }
        List<DeliveredFile> trackFiles = matched.tracks();
        List<AudioFormat> formats = trackFiles.stream().map(this::checkFile).toList();

        // The files go in first, so a row never points at a file that is not there. They stay
        // outside the transaction, so a slow delivery does not hold a database connection. If a
        // later step fails, the files stored so far have no rows, and OrphanOriginalCleanup
        // deletes them.
        StoredCover cover = matched.cover() == null ? null : coverService.store(matched.cover());
        List<StoredOriginal> originals = new ArrayList<>();
        for (int i = 0; i < trackFiles.size(); i++) {
            originals.add(uploadService.store(trackFiles.get(i), formats.get(i)));
        }
        return new StoredFiles(originals, cover);
    }

    /**
     * One release with its tracks in playing order.
     *
     * @throws ResponseStatusException with 404 if no release has the id
     */
    public ReleaseResponse get(UUID id) {
        Release release = releaseRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No release has the id " + id + "."));
        Distributor distributor = distributorRepository.findById(release.getDistributorId()).orElseThrow();
        List<Track> tracks = trackRepository.findByReleaseId(id);
        List<UUID> trackIds = tracks.stream().map(Track::getId).toList();
        List<UUID> uploadIds = tracks.stream().map(Track::getUploadId).toList();
        // One query each for the credits, uploads, and jobs of all tracks, instead of one per track.
        return response(release, distributor, tracks,
                trackCreditRepository.findByTrackIdIn(trackIds),
                uploadRepository.findAllById(uploadIds),
                transcodeJobService.latestJobs(uploadIds),
                coverService.find(id),
                Instant.now());
    }

    /**
     * A standalone upload needs only a successful transcode. A release track needs all three:
     * <ol>
     *   <li>the moment is inside the release's availability period. The start is included and
     *       the end is not; no end means the period does not end.</li>
     *   <li>the moment is inside the distributor's contract. The start is included and the end is
     *       not; no end date means the contract does not end.</li>
     *   <li>the track's newest transcode job is SUCCEEDED, so there are files to stream.</li>
     * </ol>
     * Nothing stores the answer. It is worked out on each read, so it changes when a date passes
     * without anything having to update a row.
     *
     * @param latestJob the newest transcode job of the track's upload, or null if it has none
     */
    static boolean playable(Release release, Distributor distributor, TranscodeJob latestJob, Instant now) {
        if (latestJob == null || latestJob.getStatus() != TranscodeJobStatus.SUCCEEDED) {
            return false;
        }
        if (release == null) {
            return true;
        }
        boolean available = !now.isBefore(release.getAvailableFrom())
                && (release.getAvailableUntil() == null || now.isBefore(release.getAvailableUntil()));
        boolean underContract = !now.isBefore(distributor.getContractStartsAt())
                && (distributor.getContractEndsAt() == null || now.isBefore(distributor.getContractEndsAt()));
        return available && underContract;
    }

    /** What one delivery wrote, kept so the response needs no second read. */
    public record Stored(Release release, List<Track> tracks, List<TrackCredit> credits, List<Upload> uploads,
            ReleaseCover cover) {
    }

    /**
     * Writes the rows of a delivery that {@link #checkAndStore} accepted, and queues the request
     * to check each file. All of it is written in the caller's transaction, so it is saved if and
     * only if the caller's own changes are. MANDATORY makes a call outside a transaction fail at
     * once.
     *
     * @param originals what {@link #checkAndStore} returned for this delivery
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stored record(UUID distributorId, ReleaseDelivery delivery, StoredFiles originals) {
        ValidityPeriod period = delivery.validityPeriod();
        Release release = new Release(UUID.randomUUID(), distributorId, delivery.distributorReleaseId(),
                delivery.icpn(), delivery.displayTitle(), delivery.displayArtistName(), delivery.releaseType(),
                delivery.labelName(), delivery.genre(), delivery.releaseDate(), delivery.originalReleaseDate(),
                delivery.pLine(), period.startDateTime(), period.endDateTime(), Instant.now());
        releaseRepository.save(release);

        ReleaseCover cover = originals.cover() == null ? null : coverService.record(release.getId(), originals.cover());
        List<Track> tracks = new ArrayList<>();
        List<TrackCredit> credits = new ArrayList<>();
        List<Upload> uploads = new ArrayList<>();
        for (int i = 0; i < originals.tracks().size(); i++) {
            SoundRecording recording = delivery.soundRecordings().get(i);
            // The upload row and its request to check the file, exactly as a single upload writes them.
            Upload upload = uploadService.record(originals.tracks().get(i));
            uploads.add(upload);

            Track track = new Track(UUID.randomUUID(), release.getId(), upload.getId(), recording.discNumber(),
                    recording.sequenceNumber(), recording.isrc(), recording.displayTitle(), recording.versionTitle(),
                    recording.displayArtistName(), recording.parentalWarningType() == ParentalWarningType.EXPLICIT,
                    recording.titleTrack());
            trackRepository.save(track);
            tracks.add(track);

            // Each role counts its own places: the first lyricist and the first composer are both 1.
            Map<CreditRole, Integer> placesTaken = new EnumMap<>(CreditRole.class);
            for (Contributor contributor : recording.contributors()) {
                int sortOrder = placesTaken.merge(contributor.role(), 1, Integer::sum);
                TrackCredit credit = new TrackCredit(
                        UUID.randomUUID(), track.getId(), contributor.role(), contributor.name(), sortOrder);
                trackCreditRepository.save(credit);
                credits.add(credit);
            }
        }
        return new Stored(release, tracks, credits, uploads, cover);
    }

    /**
     * Puts a release and the rows that belong to it into the shape the client reads.
     *
     * @param latestJobs the newest transcode job of each upload, keyed by upload id
     * @param now the moment each track's {@code playable} is worked out for
     */
    private static ReleaseResponse response(Release release, Distributor distributor, List<Track> tracks,
            List<TrackCredit> credits, List<Upload> uploads, Map<UUID, TranscodeJob> latestJobs,
            ReleaseCover cover, Instant now) {
        Map<UUID, Upload> uploadsById = uploads.stream().collect(Collectors.toMap(Upload::getId, Function.identity()));
        Map<UUID, List<TrackCredit>> creditsByTrack = credits.stream()
                .collect(Collectors.groupingBy(TrackCredit::getTrackId));

        List<TrackResponse> trackResponses = tracks.stream()
                .sorted(Comparator.comparingInt(Track::getDiscNumber).thenComparingInt(Track::getTrackNumber))
                .map(track -> {
                    TranscodeJob latestJob = latestJobs.get(track.getUploadId());
                    boolean playable = playable(release, distributor, latestJob, now);
                    List<Contributor> contributors = creditsByTrack.getOrDefault(track.getId(), List.of()).stream()
                            // An enum sorts in the order its values are declared.
                            .sorted(Comparator.comparing(TrackCredit::getRole)
                                    .thenComparingInt(TrackCredit::getSortOrder))
                            .map(credit -> new Contributor(credit.getRole(), credit.getName()))
                            .toList();
                    return new TrackResponse(track.getId(), track.getDiscNumber(), track.getTrackNumber(),
                            track.getIsrc(), track.getTitle(), track.getVersionTitle(), track.getDisplayArtist(),
                            track.isExplicit() ? ParentalWarningType.EXPLICIT : ParentalWarningType.NOT_EXPLICIT,
                            track.isTitleTrack(), contributors,
                            UploadResponse.from(uploadsById.get(track.getUploadId()), latestJob, playable), playable);
                })
                .toList();

        return new ReleaseResponse(release.getId(), release.getDistributorId(), distributor.getName(),
                release.getDistributorReleaseId(),
                release.getUpc(), release.getReleaseType(), release.getTitle(), release.getDisplayArtist(),
                release.getLabelName(), release.getGenre(), release.getReleaseDate(),
                release.getOriginalReleaseDate(), release.getPLine(),
                new ValidityPeriod(release.getAvailableFrom(), release.getAvailableUntil()),
                release.getCreatedAt(), cover == null ? null : CoverResponse.from(cover), trackResponses);
    }

    /**
     * Checks every value of a delivery: required ones are there, texts fit their columns, codes
     * have their format, and no two tracks share a place. The lengths are the column sizes in
     * V8__create_ingest_tables.sql; a longer text would only fail in the database, after the
     * files were stored.
     */
    private static void checkValues(ReleaseDelivery delivery) {
        requireText(delivery.distributorReleaseId(), "distributorReleaseId", 100);
        requireMatch(delivery.icpn(), "icpn", ICPN, "must be 12 to 14 digits.");
        require(delivery.releaseType(), "releaseType");
        requireText(delivery.displayTitle(), "displayTitle", 500);
        requireText(delivery.displayArtistName(), "displayArtistName", 500);
        requireText(delivery.labelName(), "labelName", 255);
        checkLength(delivery.genre(), "genre", 100);
        require(delivery.releaseDate(), "releaseDate");
        checkLength(delivery.pLine(), "pLine", 255);
        if (delivery.coverFileName() != null) {
            requireText(delivery.coverFileName(), "coverFileName", 255);
        }

        ValidityPeriod period = require(delivery.validityPeriod(), "validityPeriod");
        require(period.startDateTime(), "validityPeriod.startDateTime");
        if (period.endDateTime() != null && !period.endDateTime().isAfter(period.startDateTime())) {
            throw badRequest("validityPeriod.endDateTime must be after validityPeriod.startDateTime.");
        }

        List<SoundRecording> recordings = require(delivery.soundRecordings(), "soundRecordings");
        if (recordings.isEmpty()) {
            throw badRequest("soundRecordings must have at least one item.");
        }
        // Which track already took each (disc, place on the disc).
        Map<List<Integer>, Integer> takenPlaces = new HashMap<>();
        for (int i = 0; i < recordings.size(); i++) {
            String at = "soundRecordings[" + i + "]";
            SoundRecording recording = require(recordings.get(i), at);
            if (require(recording.discNumber(), at + ".discNumber") < 1) {
                throw badRequest(at + ".discNumber must be 1 or greater.");
            }
            if (require(recording.sequenceNumber(), at + ".sequenceNumber") < 1) {
                throw badRequest(at + ".sequenceNumber must be 1 or greater.");
            }
            Integer earlier = takenPlaces.put(List.of(recording.discNumber(), recording.sequenceNumber()), i);
            if (earlier != null) {
                throw badRequest(at + " has the same discNumber and sequenceNumber as soundRecordings[" + earlier + "].");
            }
            requireMatch(recording.isrc(), at + ".isrc", ISRC,
                    "must be 2 capital letters, 3 capital letters or digits, then 7 digits.");
            requireText(recording.displayTitle(), at + ".displayTitle", 500);
            checkLength(recording.versionTitle(), at + ".versionTitle", 255);
            requireText(recording.displayArtistName(), at + ".displayArtistName", 500);
            require(recording.parentalWarningType(), at + ".parentalWarningType");
            require(recording.titleTrack(), at + ".titleTrack");
            // The size of uploads.original_filename, where the file name is stored.
            requireText(recording.fileName(), at + ".fileName", 255);

            List<Contributor> contributors = require(recording.contributors(), at + ".contributors");
            for (int j = 0; j < contributors.size(); j++) {
                String contributorAt = at + ".contributors[" + j + "]";
                Contributor contributor = require(contributors.get(j), contributorAt);
                require(contributor.role(), contributorAt + ".role");
                requireText(contributor.name(), contributorAt + ".name", 255);
            }
        }
    }

    /**
     * Reserve the declared cover, then match each remaining file to exactly one track.
     */
    private static MatchedFiles matchFiles(ReleaseDelivery delivery, List<? extends DeliveredFile> files) {
        Map<String, DeliveredFile> filesByName = new HashMap<>();
        for (DeliveredFile file : files) {
            requireText(file.name(), "File name", 255);
            if (filesByName.put(nfc(file.name()), file) != null) {
                throw badRequest("More than one file is named " + file.name() + ".");
            }
        }

        DeliveredFile cover = null;
        if (delivery.coverFileName() != null) {
            cover = filesByName.remove(nfc(delivery.coverFileName()));
            if (cover == null) {
                throw badRequest("coverFileName names " + delivery.coverFileName() + ", but no file with that name was sent.");
            }
        }

        List<SoundRecording> recordings = delivery.soundRecordings();
        // Which track already named each file.
        Map<String, Integer> namedBy = new HashMap<>();
        List<DeliveredFile> trackFiles = new ArrayList<>();
        for (int i = 0; i < recordings.size(); i++) {
            String at = "soundRecordings[" + i + "].fileName";
            String fileName = nfc(recordings.get(i).fileName());
            Integer earlier = namedBy.put(fileName, i);
            if (earlier != null) {
                throw badRequest(at + " names " + fileName + ", which soundRecordings[" + earlier + "] already names.");
            }
            if (cover != null && fileName.equals(nfc(cover.name()))) {
                throw badRequest(at + " and coverFileName name the same file.");
            }
            DeliveredFile file = filesByName.remove(fileName);
            if (file == null) {
                throw badRequest(at + " names " + fileName + ", but no file with that name was sent.");
            }
            trackFiles.add(file);
        }

        if (!filesByName.isEmpty()) {
            throw badRequest("No soundRecordings item names the file " + filesByName.values().iterator().next().name() + ".");
        }
        return new MatchedFiles(trackFiles, cover);
    }

    /**
     * The name in NFC form, so that names are compared by how they read. Hangul can be written
     * as whole syllables (NFC) or as separate jamo (NFD); the two look the same but are different
     * strings. File names made on macOS are often NFD, while a name typed into the JSON is
     * usually NFC.
     */
    private static String nfc(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC);
    }

    /** The check a single upload gets, with the file's name added to the reason. */
    private AudioFormat checkFile(DeliveredFile file) {
        try {
            return uploadService.check(file);
        } catch (ResponseStatusException e) {
            throw badRequest("File " + file.name() + ": " + e.getReason());
        }
    }

    private static <T> T require(T value, String field) {
        if (value == null) {
            throw badRequest(field + " is required.");
        }
        return value;
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw badRequest(field + " is required.");
        }
        checkLength(value, field, maxLength);
    }

    /** For optional texts: null is fine, too long is not. */
    private static void checkLength(String value, String field, int maxLength) {
        if (value != null && value.length() > maxLength) {
            throw badRequest(field + " must be at most " + maxLength + " characters.");
        }
    }

    private static void requireMatch(String value, String field, Pattern format, String rule) {
        if (value == null || value.isBlank()) {
            throw badRequest(field + " is required.");
        }
        if (!format.matcher(value).matches()) {
            throw badRequest(field + " " + rule);
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
