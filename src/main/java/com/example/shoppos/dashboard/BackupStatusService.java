package com.example.shoppos.dashboard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

/** Reads when the last good backup was made. The file is written by scripts/backup.sh and holds only that time. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class BackupStatusService {

    private static final Logger log = LoggerFactory.getLogger(BackupStatusService.class);
    /** The file holds 20 characters. A bigger file is a wrong one and is not read to its end. */
    private static final int MAX_BYTES = 40;
    private static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(5);

    private final String statusFile;
    private final int maxAgeHours;
    private final Clock clock;

    public BackupStatusService(@Value("${app.backup.status-file:}") String statusFile,
                               @Value("${app.backup.max-age-hours:26}") int maxAgeHours,
                               Clock clock) {
        this.statusFile = statusFile.trim();
        this.maxAgeHours = maxAgeHours;
        this.clock = clock;
    }

    public BackupStatus status() {
        if (statusFile.isEmpty()) {
            return new BackupStatus(State.NONE, null);
        }
        try (InputStream in = Files.newInputStream(Path.of(statusFile))) {
            Instant lastBackup = Instant.parse(new String(in.readNBytes(MAX_BYTES), StandardCharsets.US_ASCII).trim());
            Instant now = clock.instant();
            if (lastBackup.isAfter(now.plus(CLOCK_TOLERANCE))) {
                log.warn("The backup status file holds a time in the future: {}", lastBackup);
                return new BackupStatus(State.UNREADABLE, null);
            }
            boolean tooOld = lastBackup.isBefore(now.minus(Duration.ofHours(maxAgeHours)));
            return new BackupStatus(tooOld ? State.TOO_OLD : State.OK, LocalDateTime.ofInstant(lastBackup, clock.getZone()));
        } catch (NoSuchFileException e) {
            return new BackupStatus(State.NONE, null);
        } catch (IOException | InvalidPathException | DateTimeException e) {
            log.warn("The backup status file cannot be read: {}", e.toString());
            return new BackupStatus(State.UNREADABLE, null);
        }
    }

    public enum State { OK, NONE, TOO_OLD, UNREADABLE }

    /** The time is in the shop's time zone, and null when it is not known. */
    public record BackupStatus(State state, LocalDateTime lastBackup) {
    }
}
