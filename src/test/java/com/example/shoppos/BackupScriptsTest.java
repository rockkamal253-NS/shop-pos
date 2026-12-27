package com.example.shoppos;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class BackupScriptsTest {

    private static final String BACKUP_SCRIPT = "/opt/scripts/backup.sh";
    private static final String RESTORE_CHECK_SCRIPT = "/opt/scripts/restore-check.sh";
    private static final String ARABIC_ADMIN_NAME = "أحمد المدير";
    private static final BigDecimal SALE_TOTAL = new BigDecimal("25.50");

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static String schemaVersion;

    @BeforeAll
    static void setUpDatabaseAndScripts() throws Exception {
        Path backupPath = Path.of("scripts/backup.sh");
        Path restorePath = Path.of("scripts/restore-check.sh");
        assertThat(backupPath).exists();
        assertThat(restorePath).exists();

        postgres.copyFileToContainer(MountableFile.forHostPath(backupPath), BACKUP_SCRIPT);
        postgres.copyFileToContainer(MountableFile.forHostPath(restorePath), RESTORE_CHECK_SCRIPT);

        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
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
        String env = pgEnv(dbName) + " BACKUP_DIR=" + quote(backupDir)
                + (extraEnv == null || extraEnv.isBlank() ? "" : " " + extraEnv);
        return exec(env + " bash " + BACKUP_SCRIPT);
    }

    private ExecResult runRestoreCheck(String filePath) throws Exception {
        return exec(pgEnv(postgres.getDatabaseName()) + " bash " + RESTORE_CHECK_SCRIPT + " " + quote(filePath));
    }

    private String findOnlyDump(String dir) throws Exception {
        ExecResult res = exec("find " + quote(dir) + " -maxdepth 1 -type f -name 'shoppos-*.dump'");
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

        ExecResult check = runRestoreCheck(dumpFile);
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

            ExecResult restore = exec(pgEnv(postgres.getDatabaseName())
                    + " pg_restore --no-password --exit-on-error --single-transaction --no-owner --no-privileges -d "
                    + quote(manualDb) + " " + quote(dumpFile));
            assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlFor(manualDb), postgres.getUsername(), postgres.getPassword());
                 Statement st = conn.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT display_name FROM users")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo(ARABIC_ADMIN_NAME);
                }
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
        String holiday = dir + "/holiday.dump";

        ExecResult prep = exec(
                "touch -d '13 days ago' " + quote(old13Dump) + " " + quote(old13Sha)
                        + " && touch -d '15 days ago' " + quote(old15Dump) + " " + quote(old15Sha)
                        + " && touch -d '99 days ago' " + quote(holiday));
        assertThat(prep.getExitCode()).as(prep.getStderr()).isZero();

        ExecResult backup = runBackup(dir, postgres.getDatabaseName(), null);
        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        assertThat(backup.getStdout()).contains("Backup OK");

        assertThat(exec("test -e " + quote(old13Dump)).getExitCode()).isZero();
        assertThat(exec("test -e " + quote(old13Sha)).getExitCode()).isZero();
        assertThat(exec("test -e " + quote(old15Dump)).getExitCode()).isNotZero();
        assertThat(exec("test -e " + quote(old15Sha)).getExitCode()).isNotZero();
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
    void truncatedBackupWithNewChecksumFailsLoad() throws Exception {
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
        assertThat(check.getStderr()).contains("could not be loaded");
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
                    .locations("classpath:db/migration")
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
}
