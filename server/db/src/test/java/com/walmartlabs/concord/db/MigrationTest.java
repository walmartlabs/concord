package com.walmartlabs.concord.db;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2025 Walmart Inc.
 * -----
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * 
 *      http://www.apache.org/licenses/LICENSE-2.0
 * 
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * =====
 */

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MigrationTest {

    private static String dbImage;

    @BeforeAll
    public static void setUp() throws Exception {
        var props = new Properties();
        props.load(MigrationTest.class.getClassLoader().getResourceAsStream("db.properties"));
        dbImage = props.getProperty("db.image");
    }

    @SuppressWarnings("resource")
    private PostgreSQLContainer<?> createDbContainer() {
        return new PostgreSQLContainer<>(DockerImageName.parse(dbImage)
                .asCompatibleSubstituteFor("postgres"))
                .waitingFor(Wait.forListeningPort());
    }

    @Test
    @Timeout(value = 1, unit = TimeUnit.MINUTES)
    public void regularMigration() throws SQLException {
        try (var db = createDbContainer()) {
            db.start();
            applyMigrations(db);
            try (var connection = db.createConnection("")) {
                assertCustomFormFileSchema(connection);
            }
        }
    }

    @Test
    @Timeout(value = 1, unit = TimeUnit.MINUTES)
    public void concurrentMigrations() {
        try (var db = createDbContainer()) {
            db.start();

            var threads = new Thread[5];

            for (int i = 0; i < threads.length; i++) {
                threads[i] = new Thread(() -> applyMigrations(db), "migration#" + i);
            }

            for (Thread value : threads) {
                value.start();
            }

            for (Thread thread : threads) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    private void applyMigrations(PostgreSQLContainer<?> db) {
        var cfg = new DatabaseConfigurationImpl(db.getJdbcUrl(), db.getUsername(), db.getPassword());
        DataSourceUtils.migrateDb(cfg, new MainDBChangeLogProvider());
    }

    private static void assertCustomFormFileSchema(Connection connection) throws SQLException {
        var metadata = connection.getMetaData();
        Set<String> fileColumns = new HashSet<>();
        try (var columns = metadata.getColumns(null, "public", "org_custom_form_files", null)) {
            while (columns.next()) {
                fileColumns.add(columns.getString("COLUMN_NAME"));
            }
        }
        assertTrue(fileColumns.containsAll(Set.of(
                "org_id", "file_path", "content_type", "file_size", "data", "visibility", "updated_at")),
                "organization custom form files table should contain its persisted file fields");
        assertTrue(primaryKeyColumns(metadata, "org_custom_form_files")
                        .containsAll(Set.of("org_id", "file_path")),
                "organization custom form files should be keyed by organization and file path");

        Set<String> accessColumns = new HashSet<>();
        try (var columns = metadata.getColumns(null, "public", "org_custom_form_team_access", null)) {
            while (columns.next()) {
                accessColumns.add(columns.getString("COLUMN_NAME"));
            }
        }
        assertTrue(accessColumns.containsAll(Set.of("org_id", "file_path", "team_id", "access_level")),
                "custom form team access table should contain per-file access fields");
        assertTrue(primaryKeyColumns(metadata, "org_custom_form_team_access")
                        .containsAll(Set.of("org_id", "file_path", "team_id")),
                "team access should be keyed by organization, file path, and team");

        Set<String> accessForeignTables = new HashSet<>();
        boolean cascadesOnFileDelete = false;
        try (var keys = metadata.getImportedKeys(null, "public", "org_custom_form_team_access")) {
            while (keys.next()) {
                String referencedTable = keys.getString("PKTABLE_NAME");
                accessForeignTables.add(referencedTable);
                cascadesOnFileDelete |= "org_custom_form_files".equals(referencedTable)
                        && keys.getShort("DELETE_RULE") == DatabaseMetaData.importedKeyCascade;
            }
        }
        assertTrue(accessForeignTables.containsAll(Set.of("org_custom_form_files", "teams")),
                "team access should reference custom form files and teams");
        assertTrue(cascadesOnFileDelete, "team access should be deleted with its custom form file");
    }

    private static Set<String> primaryKeyColumns(DatabaseMetaData metadata, String table)
            throws SQLException {
        Set<String> result = new HashSet<>();
        try (var keys = metadata.getPrimaryKeys(null, "public", table)) {
            while (keys.next()) {
                result.add(keys.getString("COLUMN_NAME"));
            }
        }
        return result;
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(UTF_8));
    }

    private static final class DatabaseConfigurationImpl implements DatabaseConfiguration {

        private final String url;
        private final String username;
        private final String password;

        private DatabaseConfigurationImpl(String url, String username, String password) {
            this.url = url;
            this.username = username;
            this.password = password;
        }

        @Override
        public String url() {
            return url;
        }

        @Override
        public String username() {
            return username;
        }

        @Override
        public String password() {
            return password;
        }

        @Override
        public int maxPoolSize() {
            return 10;
        }

        @Override
        public Duration maxLifetime() {
            return Duration.ofMinutes(30);
        }

        @Override
        public Map<String, Object> changeLogParameters() {
            return Map.of(
                    "createExtensionAvailable", "true",
                    "defaultAdminToken", base64("foobar"),
                    "skipAdminTokenGeneration", "false",
                    "defaultAgentToken", base64("barbaz"),
                    "skipAgentTokenGeneration", "false",
                    "secretStoreSalt", base64("foo"),
                    "serverPassword", base64("bar"));
        }
    }
}
