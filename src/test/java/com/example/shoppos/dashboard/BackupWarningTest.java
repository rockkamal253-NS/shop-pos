package com.example.shoppos.dashboard;

import com.example.shoppos.dashboard.BackupStatusService.State;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BackupWarningTest {

    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Africa/Cairo"));

    @TempDir
    static Path folder;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;

    @DynamicPropertySource
    static void statusFile(DynamicPropertyRegistry registry) {
        registry.add("app.backup.status-file", () -> file().toString());
    }

    private static Path file() {
        return folder.resolve("last-backup");
    }

    @BeforeEach
    void noFile() throws IOException {
        Files.deleteIfExists(file());
    }

    private static BackupStatusService.BackupStatus status(String path) {
        return new BackupStatusService(path, 26, CLOCK).status();
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-30T10:00:00Z, OK",
            "2026-12-29T08:00:00Z, OK",
            "2026-12-29T07:59:59Z, TOO_OLD",
            "2026-12-30T10:05:00Z, OK",
            "2026-12-30T10:05:01Z, UNREADABLE"
    })
    void ageLimitIs26Hours(String time, State expected) throws IOException {
        Files.writeString(file(), time + "\n");
        assertThat(status(file().toString()).state()).isEqualTo(expected);
    }

    @Test
    void timeIsShownInTheShopsTimeZone() throws IOException {
        Files.writeString(file(), "2026-12-30T00:30:00Z\n");
        assertThat(status(file().toString()).lastBackup()).isEqualTo(LocalDateTime.of(2026, 12, 30, 2, 30));
    }

    @Test
    void noSettingOrNoFileMeansNoBackup() {
        assertThat(status(" ").state()).isEqualTo(State.NONE);
        assertThat(status(file().toString()).state()).isEqualTo(State.NONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "yesterday", "2026-12-30", "2026-12-30T10:00:00Z and much more text than belongs here"})
    void wrongContentIsUnreadable(String content) throws IOException {
        Files.writeString(file(), content);
        assertThat(status(file().toString()).state()).isEqualTo(State.UNREADABLE);
    }

    @Test
    void folderOrImpossiblePathIsUnreadable() {
        assertThat(status(folder.toString()).state()).isEqualTo(State.UNREADABLE);
        assertThat(status("bad\0path").state()).isEqualTo(State.UNREADABLE);
    }

    private String dashboard() throws Exception {
        String page = mvc.perform(get("/admin/dashboard")
                .with(user(new UserPrincipal(users.findByUsername("admin").orElseThrow())))).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("Today&rsquo;s sales", "</html>");
        return page;
    }

    @Test
    void dashboardWarnsUntilThereIsAFreshBackup() throws Exception {
        assertThat(dashboard()).contains("No good backup is known.");

        Files.writeString(file(), "wrong");
        assertThat(dashboard()).contains("The time of the last backup cannot be read.");

        Files.writeString(file(), "2020-01-05T00:30:00Z");
        assertThat(dashboard()).contains("The last good backup is too old: 05 Jan 2020, 02:30.");

        Files.writeString(file(), Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        assertThat(dashboard()).doesNotContain("backup");
    }
}
