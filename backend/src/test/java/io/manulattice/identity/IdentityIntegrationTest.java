package io.manulattice.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.manulattice.ManuLattice;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.postgresql.util.PSQLException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class IdentityIntegrationTest {
    private static final String OPS = "ops-fixture-41fca";
    private static final String MIGRATION = "migration-fixture-41fca";
    private static final String APPLICATION = "application-fixture-41fca";
    private static final String ADMIN_PASSWORD = "admin-fixture-41fca";
    private static final String MEMBER_PASSWORD = "member-fixture-41fca";
    private static final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18.7-trixie")
            .withDatabaseName("manulattice").withUsername("manulattice_ops").withPassword(OPS);
    private static final JsonMapper json = JsonMapper.builder().build();
    private static ServletWebServerApplicationContext app;
    private static JdbcTemplate migrationDb;
    private static JdbcTemplate runtimeDb;
    private static String baseUrl;
    private static String east;
    private static String west;

    @BeforeAll
    static void start() throws Exception {
        database.start();
        var roles = Path.of("../ops/db-roles.sql").toAbsolutePath();
        assertThat(Files.isRegularFile(roles)).isTrue();
        database.copyFileToContainer(MountableFile.forHostPath(roles), "/tmp/db-roles.sql");
        var initialized = database.execInContainer("env", "MIGRATE_PASSWORD=" + MIGRATION,
                "APP_PASSWORD=" + APPLICATION, "psql", "-X", "-U", "manulattice_ops", "-d", "manulattice",
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/db-roles.sql");
        assertThat(initialized.getExitCode()).as(initialized.getStderr()).isZero();

        var migration = dataSource("manulattice_migrate", MIGRATION);
        Flyway.configure().dataSource(migration).defaultSchema("app").createSchemas(false).load().migrate();
        migrationDb = new JdbcTemplate(migration);
        runtimeDb = new JdbcTemplate(dataSource("manulattice_app", APPLICATION));
        var transaction = new TransactionTemplate(new JdbcTransactionManager(migration));
        transaction.executeWithoutResult(status -> {
            InstallationCommand.bootstrap(migrationDb, "east", "东厂", "Asia/Shanghai", "east-admin", ADMIN_PASSWORD);
            InstallationCommand.bootstrap(migrationDb, "west", "西厂", "Asia/Shanghai", "west-admin", ADMIN_PASSWORD);
        });
        east = factoryId("east");
        west = factoryId("west");

        var spring = new SpringApplication(ManuLattice.class);
        spring.setDefaultProperties(Map.of(
                "DB_URL", jdbcUrl(), "spring.datasource.password", APPLICATION));
        app = (ServletWebServerApplicationContext) spring.run("--server.address=127.0.0.1", "--server.port=0");
        baseUrl = "http://127.0.0.1:" + app.getWebServer().getPort();
    }

    @AfterAll
    static void stop() {
        if (app != null) {
            app.close();
        }
        database.stop();
    }

    @Test
    void installationIsIdempotentAndRuntimeRoleCannotEditHistoryOrSchema() {
        var transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource("manulattice_migrate", MIGRATION)));
        transaction.executeWithoutResult(status -> {
            assertThat(InstallationCommand.bootstrap(migrationDb, "east", "东厂", "Asia/Shanghai",
                    "east-admin", "changed-fixture-41fca")).isEqualTo("Already initialized: east");
        });
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> InstallationCommand.bootstrap(
                migrationDb, "east", "东厂改名", "Asia/Shanghai", "east-admin", ADMIN_PASSWORD)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(new Browser().login("east-admin", ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        assertDatabaseDenied(() -> runtimeDb.queryForObject("SELECT count(*) FROM installation", Long.class));
        assertDatabaseDenied(() -> runtimeDb.update("UPDATE audit_event SET action = 'MODIFIED'"));
        assertDatabaseDenied(() -> runtimeDb.update("DELETE FROM audit_event"));
        assertDatabaseDenied(() -> runtimeDb.execute("CREATE TABLE app.should_not_exist(id int)"));
    }

    @Test
    void separatesFactoryRolesAndAppliesRevocationToAnExistingSession() {
        var eastAdmin = login("east-admin");
        var westAdmin = login("west-admin");
        assertFailure(eastAdmin.get(factory("invalid-uuid") + "/workspace"), 400, "INVALID_INPUT");
        assertFailure(eastAdmin.get(factory(west) + "/workspace"), 404, "NOT_FOUND");
        var member = body(eastAdmin.write("POST", factory(east) + "/members",
                internal("line-member", "OPERATOR", "QUALITY_APPROVER"), 201));
        var id = member.get("id").asString();
        westAdmin.write("POST", factory(west) + "/members/link",
                Map.of("username", "line-member", "roles", new String[]{"IDENTITY_ADMIN"}), 201);

        var worker = new Browser();
        assertFailure(worker.get("/api/v1/session/me"), 401, "SESSION_REQUIRED");
        assertThat(worker.login("line-member", MEMBER_PASSWORD).statusCode()).isEqualTo(204);
        assertThat(body(worker.get("/api/v1/session/me")).get("factories").size()).isEqualTo(2);
        assertFailure(worker.get(factory(east) + "/members"), 403, "ACTION_FORBIDDEN");
        assertFailure(worker.write("POST", factory(east) + "/members",
                internal("forged-member", "IDENTITY_ADMIN"), 403), 403, "ACTION_FORBIDDEN");
        assertThat(worker.get(factory(west) + "/members").statusCode()).isEqualTo(200);
        assertFailure(westAdmin.send("PUT", factory(west) + "/members/" + id, "{}", false),
                403, "CSRF_INVALID");
        assertFailure(westAdmin.send("PUT", factory(west) + "/members/" + id,
                json.writeValueAsString(Map.of("version", 2, "active", false, "roles", new String[]{})), true),
                409, "MEMBERSHIP_VERSION_CONFLICT");
        westAdmin.write("PUT", factory(west) + "/members/" + id,
                Map.of("version", 1, "active", false, "roles", new String[]{}), 200);
        assertFailure(worker.get(factory(west) + "/members"), 404, "NOT_FOUND");
        assertThat(body(worker.get("/api/v1/session/me")).get("factories").size()).isEqualTo(1);
        var audit = body(westAdmin.get(factory(west) + "/audit"));
        assertThat(audit.findValuesAsString("action")).containsExactly("MEMBER_REVOKED", "MEMBER_LINKED", "FACTORY_INITIALIZED");
        assertThat(worker.send("POST", "/api/v1/session/logout", null, true).statusCode()).isEqualTo(204);
        assertFailure(worker.get("/api/v1/session/me"), 401, "SESSION_REQUIRED");
    }

    @Test
    void limitsLoginAndRejectsCrossFactorySupplierSubjects() {
        var browser = new Browser();
        for (int attempt = 0; attempt < 10; attempt++) {
            assertFailure(browser.login("no-such-user", MEMBER_PASSWORD), 401, "INVALID_CREDENTIALS");
        }
        assertFailure(browser.login("no-such-user", MEMBER_PASSWORD), 429, "LOGIN_THROTTLED");
        assertThat(browser.get("/internal/ready").statusCode()).isEqualTo(200);

        var supplierId = UUID.randomUUID();
        migrationDb.update("INSERT INTO supplier(factory_id, id, code, name) VALUES (?, ?, ?, ?)",
                UUID.fromString(east), supplierId, "supplier-1", "合成供应商");
        var command = Map.of("username", "supplier-user", "password", MEMBER_PASSWORD, "subjectType", "SUPPLIER",
                "supplierId", supplierId, "roles", new String[]{"SUPPLIER"});
        var westAdmin = login("west-admin");
        assertFailure(westAdmin.write("POST", factory(west) + "/members", command, 404), 404, "NOT_FOUND");
        var eastAdmin = login("east-admin");
        eastAdmin.write("POST", factory(east) + "/members", command, 201);
        var supplier = new Browser();
        assertThat(supplier.login("supplier-user", MEMBER_PASSWORD).statusCode()).isEqualTo(204);
        assertThat(body(supplier.get(factory(east) + "/workspace")).get("allowedActions").size()).isZero();
        assertFailure(supplier.get(factory(east) + "/members"), 403, "ACTION_FORBIDDEN");
        assertFailure(supplier.get(factory(west) + "/workspace"), 404, "NOT_FOUND");
    }

    private static PGSimpleDataSource dataSource(String username, String password) {
        var source = new PGSimpleDataSource();
        source.setUrl(jdbcUrl());
        source.setUser(username);
        source.setPassword(password);
        return source;
    }

    private static String jdbcUrl() {
        return database.getJdbcUrl() + "&currentSchema=app";
    }

    private static String factoryId(String code) {
        return migrationDb.queryForObject("SELECT id FROM factory WHERE code = ?", UUID.class, code).toString();
    }

    private static String factory(String id) {
        return "/api/v1/factories/" + id;
    }

    private static Browser login(String name) {
        var browser = new Browser();
        assertThat(browser.login(name, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        return browser;
    }

    private static Map<String, Object> internal(String user, String... roles) {
        return Map.of("username", user, "password", MEMBER_PASSWORD, "subjectType", "INTERNAL", "roles", roles);
    }

    private static JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private static void assertFailure(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(body(response).get("code").asString()).isEqualTo(code);
        assertThat(body(response).get("requestId").asString()).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    private static void assertDatabaseDenied(ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOf(DataAccessException.class).rootCause()
                .isInstanceOfSatisfying(PSQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("42501"));
    }

    private static class Browser {
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager())
                .connectTimeout(Duration.ofSeconds(5)).build();

        HttpResponse<String> get(String path) {
            return send("GET", path, null, false);
        }

        HttpResponse<String> login(String username, String password) {
            return send("POST", "/api/v1/session/login", "username=" + username + "&password="
                    + URLEncoder.encode(password, StandardCharsets.UTF_8), true);
        }

        HttpResponse<String> write(String method, String path, Object data, int expected) {
            var response = send(method, path, json.writeValueAsString(data), true);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
            return response;
        }

        HttpResponse<String> send(String method, String path, String data, boolean csrf) {
            var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
            if (csrf) {
                var token = body(get("/api/v1/session/csrf"));
                request.header(token.get("headerName").asString(), token.get("token").asString());
            }
            if (data != null) {
                request.header("Content-Type", path.endsWith("/login")
                        ? "application/x-www-form-urlencoded" : "application/json");
            }
            try {
                return http.send(request.method(method, data == null ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(data)).build(),
                        HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            } catch (java.io.IOException error) {
                throw new AssertionError(error);
            }
        }
    }
}
