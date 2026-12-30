package com.example.shoppos;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class BackupScriptsTest {

    private static final String BACKUP_SCRIPT = "/opt/scripts/backup.sh";
    private static final String RESTORE_CHECK_SCRIPT = "/opt/scripts/restore-check.sh";
    private static final String ARABIC_ADMIN_NAME = "أحمد المدير";
    /** The server has only the public key; the private key is in the keyring of the computer that restores. */
    private static final String PUBLIC_KEY = "/opt/keys/public.asc";
    private static final String PRIVATE_KEY = "/opt/keys/private.asc";
    private static final String RESTORE_KEYRING = "/opt/keys/restore";
    private static final String OTHER_KEYRING = "/opt/keys/other";
    private static final String EMPTY_KEYRING = "/opt/keys/server";
    private static final BigDecimal SALE_TOTAL = new BigDecimal("25.50");

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static String schemaVersion;

    private String secondPlace;

    @BeforeAll
    static void setUpDatabaseAndScripts() throws Exception {
        Path backupPath = Path.of("scripts/backup.sh");
        Path restorePath = Path.of("scripts/restore-check.sh");
        assertThat(backupPath).exists();
        assertThat(restorePath).exists();

        postgres.copyFileToContainer(MountableFile.forHostPath(backupPath), BACKUP_SCRIPT);
        postgres.copyFileToContainer(MountableFile.forHostPath(restorePath), RESTORE_CHECK_SCRIPT);

        ExecResult keys = postgres.execInContainer("bash", "-c", "set -e; umask 077; mkdir -p "
                + RESTORE_KEYRING + " " + OTHER_KEYRING + " " + EMPTY_KEYRING
                + "; for ring in " + RESTORE_KEYRING + " " + OTHER_KEYRING + "; do "
                + "gpg --homedir $ring --batch --quiet --passphrase '' --quick-generate-key 'Test backup' default default never; done"
                + "; gpg --homedir " + RESTORE_KEYRING + " --armor --export > " + PUBLIC_KEY
                + "; gpg --homedir " + RESTORE_KEYRING + " --batch --armor --export-secret-keys > " + PRIVATE_KEY);
        assertThat(keys.getExitCode()).as(keys.getStderr()).isZero();

        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration", "classpath:db/postgresql")
                .load();
        flyway.migrate();
        schemaVersion = flyway.info().current().getVersion().getVersion();

        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            long adminId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO users (username, password_hash, display_name, role, enabled) " +
                            "VALUES ('admin', 'hash', ?, 'ADMIN', true) RETURNING id")) {
                ps.setString(1, ARABIC_ADMIN_NAME);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    adminId = rs.getLong(1);
                }
            }

            try (Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO audit_log (occurred_at, actor_username, action, details) "
                        + "VALUES (now(), 'admin', 'USER_CREATED', 'before the backup')");
            }

            long categoryId;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "INSERT INTO categories (name) VALUES ('Drinks') RETURNING id")) {
                rs.next();
                categoryId = rs.getLong(1);
            }

            long productId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO products (name, sku, barcode, category_id, cost_price, sell_price, stock_quantity, low_stock_threshold, active) " +
                            "VALUES ('Tea', 'SKU-TEA', 'BAR-TEA', ?, 10.00, 12.75, 20, 5, true) RETURNING id")) {
                ps.setLong(1, categoryId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    productId = rs.getLong(1);
                }
            }

            long saleId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO sales (cashier_id, subtotal, discount_type, discount_value, discount_amount, total, payment_method, cash_tendered, change_due, status) " +
                            "VALUES (?, ?, 'NONE', 0, 0, ?, 'CASH', 30.00, 4.50, 'COMPLETED') RETURNING id")) {
                ps.setLong(1, adminId);
                ps.setBigDecimal(2, SALE_TOTAL);
                ps.setBigDecimal(3, SALE_TOTAL);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    saleId = rs.getLong(1);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO sale_items (sale_id, product_id, product_name, product_sku, unit_price, unit_cost, quantity, line_total) " +
                            "VALUES (?, ?, 'Tea', 'SKU-TEA', 12.75, 10.00, 2, ?)")) {
                ps.setLong(1, saleId);
                ps.setLong(2, productId);
                ps.setBigDecimal(3, SALE_TOTAL);
                ps.executeUpdate();
            }
        }
    }

    @AfterEach
    void verifyNoLeftoverRestoreDatabasesAndDataIntact() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_database WHERE datname LIKE 'shoppos_restore_check_%'")) {
                rs.next();
                assertThat(rs.getInt(1)).as("no leftover restore-check databases").isZero();
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM users")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM sales")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    private String uniqueDir(String suffix) throws Exception {
        String dir = "/tmp/bk-" + UUID.randomUUID() + suffix;
        ExecResult mk = exec("mkdir -p " + quote(dir));
        assertThat(mk.getExitCode()).isZero();
        return dir;
    }

    private ExecResult exec(String cmd) throws Exception {
        return postgres.execInContainer("bash", "-c", cmd);
    }

    private String pgEnv(String dbName) {
        return "PGHOST=127.0.0.1 PGPORT=5432"
                + " PGUSER=" + quote(postgres.getUsername())
                + " PGPASSWORD=" + quote(postgres.getPassword())
                + " PGDATABASE=" + quote(dbName);
    }

    private ExecResult runBackup(String backupDir, String dbName, String extraEnv) throws Exception {
        String env = pgEnv(dbName) + " GNUPGHOME=" + EMPTY_KEYRING + " BACKUP_DIR=" + quote(backupDir)
                + " BACKUP_PUBLIC_KEY=" + PUBLIC_KEY
                + " BACKUP_COPY_TO=" + quote(newSecondPlace())
                + " BACKUP_STATUS_FILE=" + quote(statusFile(backupDir))
                + (extraEnv == null || extraEnv.isBlank() ? "" : " " + extraEnv);
        return exec(env + " bash " + BACKUP_SCRIPT);
    }

    /** /dev/shm is another disk than /tmp, like a real second place. */
    private String newSecondPlace() throws Exception {
        secondPlace = "/dev/shm/second-" + UUID.randomUUID();
        assertThat(exec("mkdir " + secondPlace).getExitCode()).isZero();
        return secondPlace;
    }

    private static String statusFile(String backupDir) {
        return "/tmp/status-" + UUID.nameUUIDFromBytes(backupDir.getBytes(StandardCharsets.UTF_8));
    }

    private ExecResult runRestoreCheck(String filePath) throws Exception {
        return runRestoreCheck(filePath, RESTORE_KEYRING);
    }

    private ExecResult runRestoreCheck(String filePath, String keyring) throws Exception {
        return exec(pgEnv(postgres.getDatabaseName()) + " GNUPGHOME=" + keyring + " bash " + RESTORE_CHECK_SCRIPT + " " + quote(filePath));
    }

    private String findOnlyDump(String dir) throws Exception {
        ExecResult res = exec("find " + quote(dir) + " -maxdepth 1 -type f -name 'shoppos-*.dump.gpg'");
        assertThat(res.getExitCode()).isZero();
        String trimmed = res.getStdout().trim();
        assertThat(trimmed).isNotEmpty();
        assertThat(trimmed.lines().count()).isEqualTo(1);
        return trimmed;
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private String jdbcUrlFor(String dbName) {
        return postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + dbName);
    }

    @Test
    void scriptsContainNoCarriageReturn() throws IOException {
        assertThat(Files.readAllBytes(Path.of("scripts/backup.sh"))).doesNotContain((byte) '\r');
        assertThat(Files.readAllBytes(Path.of("scripts/restore-check.sh"))).doesNotContain((byte) '\r');
    }

    @Test
    void goodBackupInFolderWithSpaceAndRestoreCheckAndManualLoad() throws Exception {
        String dir = uniqueDir("/my backups");

        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), null);
        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        assertThat(backup.getStdout()).contains("Backup OK");

        String dumpFile = findOnlyDump(dir);
        String shaFile = dumpFile + ".sha256";

        ExecResult filesCheck = exec("ls -1 " + quote(dir) + " | wc -l");
        assertThat(filesCheck.getStdout().trim()).isEqualTo("2");
        ExecResult partialCheck = exec("find " + quote(dir) + " -name '*.partial' | wc -l");
        assertThat(partialCheck.getStdout().trim()).isEqualTo("0");
        ExecResult dumpPerm = exec("stat -c '%a' " + quote(dumpFile));
        assertThat(dumpPerm.getStdout().trim()).isEqualTo("600");
        ExecResult shaPerm = exec("stat -c '%a' " + quote(shaFile));
        assertThat(shaPerm.getStdout().trim()).isEqualTo("600");

        String checksum = exec("sha256sum < " + quote(dumpFile)).getStdout();
        String copy = findOnlyDump(secondPlace);
        assertThat(exec("sha256sum < " + quote(copy)).getStdout()).isEqualTo(checksum);
        assertThat(exec("ls -1 " + secondPlace + " | wc -l").getStdout().trim()).isEqualTo("2");
        assertThat(exec("head -c 5 " + quote(dumpFile)).getStdout()).isNotEqualTo("PGDMP");

        ExecResult check = runRestoreCheck(copy);
        assertThat(check.getExitCode()).as(check.getStderr()).isZero();
        assertThat(check.getStdout())
                .contains("Schema version: V" + schemaVersion)
                .contains("users: 1 rows")
                .contains("sales: 1 rows")
                .contains("Restore check OK");

        String manualDb = "manual_restore_" + UUID.randomUUID().toString().replace("-", "");
        try {
            ExecResult create = exec(pgEnv(postgres.getDatabaseName()) + " createdb --no-password " + quote(manualDb));
            assertThat(create.getExitCode()).as(create.getStderr()).isZero();

            ExecResult restore = exec("set -o pipefail; GNUPGHOME=" + RESTORE_KEYRING + " gpg --quiet --decrypt "
                    + quote(dumpFile) + " | " + pgEnv(postgres.getDatabaseName())
                    + " pg_restore --no-password --exit-on-error --single-transaction --no-owner --no-privileges -d "
                    + quote(manualDb));
            assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlFor(manualDb), postgres.getUsername(), postgres.getPassword());
                 Statement st = conn.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT display_name FROM users")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo(ARABIC_ADMIN_NAME);
                }
                try (ResultSet rs = st.executeQuery("SELECT details FROM audit_log")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("before the backup");
                }
                // The lock is part of the backup, so the restored database has it too.
                assertThatThrownBy(() -> st.executeUpdate("UPDATE audit_log SET details = 'changed'"))
                        .hasMessageContaining("history cannot be changed");
                try (ResultSet rs = st.executeQuery("SELECT total FROM sales")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBigDecimal(1)).isEqualByComparingTo(SALE_TOTAL);
                }
            }
        } finally {
            exec(pgEnv(postgres.getDatabaseName()) + " dropdb --no-password --if-exists " + quote(manualDb));
        }
    }

    @Test
    void deletesOnlyOwnFilesOlderThanKeepDays() throws Exception {
        String dir = uniqueDir("");
        String old13Dump = dir + "/shoppos-20200101-000013.dump";
        String old13Sha = old13Dump + ".sha256";
        String old15Dump = dir + "/shoppos-20200101-000015.dump";
        String old15Sha = old15Dump + ".sha256";
        String old15Encrypted = old15Dump + ".gpg";
        String holiday = dir + "/holiday.dump";

        ExecResult prep = exec(
                "touch -d '13 days ago' " + quote(old13Dump) + " " + quote(old13Sha)
                        + " && touch -d '15 days ago' " + quote(old15Dump) + " " + quote(old15Sha)
                        + " " + quote(old15Encrypted) + " " + quote(old15Encrypted + ".sha256")
                        + " && touch -d '99 days ago' " + quote(holiday));
        assertThat(prep.getExitCode()).as(prep.getStderr()).isZero();

        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), null);
        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        assertThat(backup.getStdout()).contains("Backup OK");

        assertThat(exec("test -e " + quote(old13Dump)).getExitCode()).isZero();
        assertThat(exec("test -e " + quote(old13Sha)).getExitCode()).isZero();
        assertThat(exec("test -e " + quote(old15Dump)).getExitCode()).isNotZero();
        assertThat(exec("test -e " + quote(old15Sha)).getExitCode()).isNotZero();
        assertThat(exec("test -e " + quote(old15Encrypted)).getExitCode()).isNotZero();
        assertThat(exec("test -e " + quote(old15Encrypted + ".sha256")).getExitCode()).isNotZero();
        assertThat(exec("test -e " + quote(holiday)).getExitCode()).isZero();
    }

    @Test
    void wrongDatabaseKeepsOldBackupAndLeavesNoPartial() throws Exception {
        String dir = uniqueDir("");
        String old15Dump = dir + "/shoppos-20200101-000015.dump";
        String old15Sha = old15Dump + ".sha256";
        exec("touch -d '15 days ago' " + quote(old15Dump) + " " + quote(old15Sha));

        ExecResult backup = runBackup(dir, "does_not_exist_db", null);
        assertThat(backup.getExitCode()).isEqualTo(1);
        assertThat(backup.getStderr()).contains("Backup FAILED");

        assertThat(exec("test -e " + quote(old15Dump)).getExitCode()).isZero();
        assertThat(exec("test -e " + quote(old15Sha)).getExitCode()).isZero();
        ExecResult partialCheck = exec("find " + quote(dir) + " -name '*.partial' | wc -l");
        assertThat(partialCheck.getStdout().trim()).isEqualTo("0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "1.5"})
    void invalidKeepDaysFails(String keepDays) throws Exception {
        String dir = uniqueDir("");
        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), "BACKUP_KEEP_DAYS=" + quote(keepDays));
        assertThat(backup.getExitCode()).isEqualTo(1);
        assertThat(backup.getStderr()).contains("BACKUP_KEEP_DAYS must be a whole number from 1 to 9999.");
    }

    @Test
    void missingOrEmptyBackupDirOrDatabaseFails() throws Exception {
        String dir = uniqueDir("");

        ExecResult emptyDir = runBackup("", postgres.getDatabaseName(), null);
        assertThat(emptyDir.getExitCode()).isEqualTo(1);
        assertThat(emptyDir.getStderr()).contains("BACKUP_DIR is not set.");

        ExecResult missingDir = runBackup("/tmp/no-such-dir-" + UUID.randomUUID(), postgres.getDatabaseName(), null);
        assertThat(missingDir.getExitCode()).isEqualTo(1);
        assertThat(missingDir.getStderr()).contains("does not exist.");

        ExecResult emptyDb = runBackup(dir, "", null);
        assertThat(emptyDb.getExitCode()).isEqualTo(1);
        assertThat(emptyDb.getStderr()).contains("PGDATABASE is not set.");
    }

    @Test
    void damagedBackupFileFailsChecksumCheck() throws Exception {
        String dir = uniqueDir("");
        assertThat(runBackup(dir, postgres.getDatabaseName(), null).getExitCode()).isZero();
        String dumpFile = findOnlyDump(dir);

        ExecResult flip = exec(
                "byte=$(od -An -tx1 -j 10 -N 1 " + quote(dumpFile) + " | tr -d ' \\n'); "
                        + "if [ \"$byte\" = \"00\" ]; then new='\\x01'; else new='\\x00'; fi; "
                        + "printf '%b' \"$new\" | dd of=" + quote(dumpFile) + " bs=1 seek=10 count=1 conv=notrunc status=none");
        assertThat(flip.getExitCode()).as(flip.getStderr()).isZero();

        ExecResult check = runRestoreCheck(dumpFile);
        assertThat(check.getExitCode()).isEqualTo(1);
        assertThat(check.getStderr()).contains("the file is damaged");
    }

    @Test
    void truncatedBackupWithNewChecksumIsNotDecrypted() throws Exception {
        String dir = uniqueDir("");
        assertThat(runBackup(dir, postgres.getDatabaseName(), null).getExitCode()).isZero();
        String dumpFile = findOnlyDump(dir);

        ExecResult cut = exec(
                "size=$(wc -c < " + quote(dumpFile) + "); "
                        + "truncate -s $((size / 2)) " + quote(dumpFile) + "; "
                        + "checksum=$(sha256sum < " + quote(dumpFile) + "); "
                        + "echo \"${checksum%% *}  $(basename -- " + quote(dumpFile) + ")\" > " + quote(dumpFile + ".sha256"));
        assertThat(cut.getExitCode()).as(cut.getStderr()).isZero();

        ExecResult check = runRestoreCheck(dumpFile);
        assertThat(check.getExitCode()).isEqualTo(1);
        assertThat(check.getStderr()).contains("could not be decrypted");
    }

    @Test
    void missingChecksumFileFails() throws Exception {
        String dir = uniqueDir("");
        assertThat(runBackup(dir, postgres.getDatabaseName(), null).getExitCode()).isZero();
        String dumpFile = findOnlyDump(dir);
        assertThat(exec("rm -f " + quote(dumpFile + ".sha256")).getExitCode()).isZero();

        ExecResult check = runRestoreCheck(dumpFile);
        assertThat(check.getExitCode()).isEqualTo(1);
        assertThat(check.getStderr()).contains("is missing. Copy both files.");
    }

    @Test
    void backupOfEmptyDatabaseFailsRestoreCheck() throws Exception {
        String emptyDb = "empty_db_" + UUID.randomUUID().toString().replace("-", "");
        String dir = uniqueDir("");
        try {
            assertThat(exec(pgEnv(postgres.getDatabaseName()) + " createdb --no-password " + quote(emptyDb)).getExitCode()).isZero();
            ExecResult backup = runBackup(dir, emptyDb, null);
            assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();

            ExecResult check = runRestoreCheck(findOnlyDump(dir));
            assertThat(check.getExitCode()).isEqualTo(1);
            assertThat(check.getStderr()).contains("this is not a ShopPOS backup");
        } finally {
            exec(pgEnv(postgres.getDatabaseName()) + " dropdb --no-password --if-exists " + quote(emptyDb));
        }
    }

    @Test
    void backupWithNoEnabledAdminFailsRestoreCheck() throws Exception {
        String noAdminDb = "no_admin_db_" + UUID.randomUUID().toString().replace("-", "");
        String dir = uniqueDir("");
        try {
            assertThat(exec(pgEnv(postgres.getDatabaseName()) + " createdb --no-password " + quote(noAdminDb)).getExitCode()).isZero();
            Flyway.configure()
                    .dataSource(jdbcUrlFor(noAdminDb), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration", "classpath:db/postgresql")
                    .load()
                    .migrate();
            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlFor(noAdminDb), postgres.getUsername(), postgres.getPassword());
                 Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO users (username, password_hash, display_name, role, enabled) " +
                        "VALUES ('disabled_admin', 'hash', 'Disabled', 'ADMIN', false)");
            }

            ExecResult backup = runBackup(dir, noAdminDb, null);
            assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();

            ExecResult check = runRestoreCheck(findOnlyDump(dir));
            assertThat(check.getExitCode()).isEqualTo(1);
            assertThat(check.getStderr()).contains("there is no enabled admin");
        } finally {
            exec(pgEnv(postgres.getDatabaseName()) + " dropdb --no-password --if-exists " + quote(noAdminDb));
        }
    }

    @Test
    void wrongOrMissingPrivateKeyCannotOpenTheBackup() throws Exception {
        String dir = uniqueDir("");
        assertThat(runBackup(dir, postgres.getDatabaseName(), null).getExitCode()).isZero();

        for (String keyring : new String[]{OTHER_KEYRING, EMPTY_KEYRING}) {
            ExecResult check = runRestoreCheck(findOnlyDump(dir), keyring);
            assertThat(check.getExitCode()).isEqualTo(1);
            assertThat(check.getStderr()).contains("the private key is missing or wrong");
            assertThat(check.getStdout()).doesNotContain("Restore check OK");
        }
    }

    @Test
    void oldBackupWithoutEncryptionCanStillBeRestored() throws Exception {
        String file = uniqueDir("") + "/shoppos-20260101-023000.dump";
        ExecResult old = exec(pgEnv(postgres.getDatabaseName()) + " pg_dump --format=custom --file=" + file
                + " && cd $(dirname " + file + ") && sha256sum $(basename " + file + ") > " + file + ".sha256");
        assertThat(old.getExitCode()).as(old.getStderr()).isZero();

        ExecResult check = runRestoreCheck(file, EMPTY_KEYRING);
        assertThat(check.getExitCode()).as(check.getStderr()).isZero();
        assertThat(check.getStdout()).contains("Restore check OK");
    }

    @Test
    void statusFileHoldsOnlyTheTimeAndTheAppMayReadIt() throws Exception {
        String dir = uniqueDir("");
        Instant before = Instant.now().minusSeconds(60);
        assertThat(runBackup(dir, postgres.getDatabaseName(), null).getExitCode()).isZero();

        String status = exec("cat " + statusFile(dir)).getStdout();
        assertThat(Instant.parse(status.trim())).isBetween(before, Instant.now().plusSeconds(60));
        assertThat(exec("stat -c '%a' " + statusFile(dir)).getStdout().trim()).isEqualTo("644");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/dev/shm/no-such-folder", "/tmp", "/proc/1"})
    void failedCopyFailsTheRunButKeepsTheBackupAndTheOldTime(String copyTo) throws Exception {
        String dir = uniqueDir("");
        String old = dir + "/shoppos-20200101-000015.dump.gpg";
        exec("echo before > " + statusFile(dir) + "; touch -d '15 days ago' " + old);

        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), "BACKUP_COPY_TO=" + copyTo);
        assertThat(backup.getExitCode()).isEqualTo(1);
        assertThat(backup.getStderr()).contains("Backup FAILED: the copy to " + copyTo + " did not work");
        assertThat(backup.getStdout()).doesNotContain("Backup OK");

        assertThat(exec("cat " + statusFile(dir)).getStdout().trim()).isEqualTo("before");
        assertThat(exec("test -e " + old + " && rm " + old).getExitCode()).isZero();
        assertThat(runRestoreCheck(findOnlyDump(dir)).getExitCode()).isZero();
    }

    /** The image has no SSH, so small stand-ins do the same work on this computer. */
    @Test
    void copyOverSshIsCheckedAtTheOtherComputer() throws Exception {
        String tools = uniqueDir("");
        ExecResult prep = exec("cd " + tools + """
                 && cat > scp <<'EOF'
                #!/bin/bash
                while [ "$1" != -- ]; do shift; done
                [ -z "$DAMAGE" ] || { echo damaged > "${3#backup@other:}"; exit 0; }
                cp -- "$2" "${3#backup@other:}"
                EOF
                cat > ssh <<'EOF'
                #!/bin/bash
                while [ "$1" != -- ]; do shift; done
                [ "$2" = backup@other ] && bash -c "$3"
                EOF
                chmod 700 scp ssh""");
        assertThat(prep.getExitCode()).as(prep.getStderr()).isZero();
        String remote = newSecondPlace();
        String env = "PATH=" + tools + ":$PATH BACKUP_COPY_TO=backup@other:" + remote;

        ExecResult backup = runBackup(uniqueDir(""), postgres.getDatabaseName(), env);
        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        assertThat(runRestoreCheck(findOnlyDump(remote)).getExitCode()).isZero();

        exec("rm " + remote + "/*");
        ExecResult damaged = runBackup(uniqueDir(""), postgres.getDatabaseName(), "DAMAGE=1 " + env);
        assertThat(damaged.getExitCode()).isEqualTo(1);
        assertThat(damaged.getStderr()).contains("the checksum does not match");
        assertThat(exec("ls " + remote).getStdout()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "BACKUP_PUBLIC_KEY=, BACKUP_PUBLIC_KEY is not set.",
            "BACKUP_PUBLIC_KEY=/etc/passwd, is not a readable key file.",
            "BACKUP_PUBLIC_KEY=" + PRIVATE_KEY + ", holds the PRIVATE key.",
            "BACKUP_COPY_TO=, BACKUP_COPY_TO is not set.",
            "BACKUP_COPY_TO=relative, BACKUP_COPY_TO must be",
            "BACKUP_COPY_TO='host:/a;touch /tmp/hacked', BACKUP_COPY_TO must be",
            "BACKUP_COPY_TO=-oProxyCommand=x:/a, BACKUP_COPY_TO must be",
            "BACKUP_STATUS_FILE=, BACKUP_STATUS_FILE is not set.",
            "BACKUP_STATUS_FILE=/no/such/file, does not exist."
    })
    void wrongSettingStopsBeforeTheBackup(String setting, String message) throws Exception {
        String dir = uniqueDir("");
        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), setting);
        assertThat(backup.getExitCode()).isEqualTo(1);
        assertThat(backup.getStderr()).contains("Backup FAILED").contains(message);
        assertThat(exec("ls " + dir).getStdout()).isEmpty();
    }
}
