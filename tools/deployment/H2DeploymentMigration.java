import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.h2.util.ScriptReader;

/** Offline migration gate. Credentials and row fingerprints never leave the process. */
public class H2DeploymentMigration {
    private static final String VERSION = "2.2.224";
    private static final String EMPLOYEE = "EMPLOYEE";
    private static final String EVENT = "EMPLOYEE_GOOGLE_LINK_EVENT";
    private static final Set<String> LEGACY_ACTIONS = Set.of("INVITATION_CANCELLED", "INVITED", "LINKED", "UNLINKED");
    private static final List<String> ACTIONS = List.of("INVITATION_CANCELLED", "INVITED", "LINKED", "UNLINKED", "EMAIL_APPROVED");
    private static final Pattern ACTION_LIST = Pattern.compile(
            "(?i)[(\\s]*\"?ACTION\"?\\s+IN\\s*\\(\\s*('[A-Z_]+'(?:\\s*,\\s*'[A-Z_]+')*)\\s*\\)[)\\s]*");
    private static final Pattern LABEL = Pattern.compile("'([A-Z_]+)'");

    public static void main(String[] args) {
        String stage = "arguments";
        try {
            if (args.length == 2 && args[0].equals("auth")) {
                stage = "administrator authentication";
                int port = Integer.parseInt(args[1]);
                if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid probe port.");
                verifyAdminLogin(URI.create("http://127.0.0.1:" + port));
                return;
            }
            if (args.length == 2 && args[0].equals("auth-https")) {
                stage = "HTTPS administrator authentication";
                URI origin = URI.create(args[1]);
                if (!"https".equals(origin.getScheme()) || origin.getHost() == null || origin.getUserInfo() != null
                        || origin.getQuery() != null || origin.getFragment() != null
                        || !(origin.getPath().isEmpty() || origin.getPath().equals("/"))) {
                    throw new IllegalStateException("Expected an HTTPS origin without credentials or URL parameters.");
                }
                verifyAdminLogin(origin);
                return;
            }
            if (args.length == 3 && args[0].equals("compare-schema")) {
                stage = "candidate schema structure comparison";
                try (var reference = open(Path.of(args[1]).toAbsolutePath(), "sa", "", true);
                     var migrated = open(Path.of(args[2]).toAbsolutePath(), required("SMARTSTOCK_DB_USER"),
                             databasePassword(), true)) {
                    var missing = applicationSchema(reference);
                    missing.addAll(Set.of(
                            "INDEX SUPPLIER_PAYABLE IDX_SUPPLIER_PAYABLE_DUE DUE_DATE",
                            "INDEX REMITTANCE_ALLOCATION IDX_REMITTANCE_ALLOCATION_SOURCE REMITTANCE_ID,SOURCE",
                            "INDEX INVENTORY_LOSS_REQUEST IDX_INVENTORY_LOSS_STATUS STATUS,BUSINESS_DATE",
                            "INDEX OPERATIONAL_EXCEPTION_EVENT IDX_EXCEPTION_EVENT_ACTOR ACTOR,ACTION",
                            "INDEX SUPPLIER_SETTLEMENT IDX_SUPPLIER_SETTLEMENT_RESERVE RESERVE_ID"));
                    missing.removeAll(applicationSchema(migrated));
                    missing.forEach(item -> System.err.println("Missing candidate schema object: " + item));
                    if (!missing.isEmpty()) throw new IllegalStateException("Candidate schema structure is incomplete.");
                    verifyLossDomains(migrated);
                    System.out.println("Verified candidate table, column, primary key, unique key, foreign key and named index signatures.");
                }
                return;
            }
            if (args.length == 3 && args[0].equals("compare")) {
                stage = "read-only preservation comparison";
                Path before = Path.of(args[1]).toAbsolutePath().normalize();
                Path after = Path.of(args[2]).toAbsolutePath().normalize();
                if (Files.isSameFile(before, after)) {
                    throw new IllegalStateException("Compare two separate closed snapshots.");
                }
                String user = required("SMARTSTOCK_DB_USER");
                String password = databasePassword();
                try (var original = open(before, user, password, true);
                     var migrated = open(after, user, password, true)) {
                    var tables = existingColumns(original);
                    verifyPreservation(migrated, tables, fingerprints(original, tables), applicationSchema(original));
                }
                return;
            }
            if (args.length == 2 && args[0].equals("baseline")) {
                stage = "read-only baseline inventory";
                try (var database = open(Path.of(args[1]).toAbsolutePath(), required("SMARTSTOCK_DB_USER"),
                        required("SMARTSTOCK_DB_PASSWORD"), true)) {
                    var tables = existingColumns(database);
                    fingerprints(database, tables);
                    System.out.println("Read all original rows in " + tables.size() + " baseline tables. No candidate schema was required.");
                }
                return;
            }
            if (args.length == 2 && args[0].equals("describe")) {
                try (var database = open(Path.of(args[1]).toAbsolutePath(), required("SMARTSTOCK_DB_USER"),
                        databasePassword(), true)) {
                    applicationSchema(database).forEach(System.out::println);
                }
                return;
            }
            if (args.length == 3 && (args[0].equals("contract") || args[0].equals("ready"))) {
                stage = "candidate schema contract";
                try (var database = open(Path.of(args[1]).toAbsolutePath(), required("SMARTSTOCK_DB_USER"),
                        required("SMARTSTOCK_DB_PASSWORD"), true)) {
                    var missing = new TreeSet<>(Files.readAllLines(Path.of(args[2])));
                    missing.removeIf(line -> line.isBlank() || line.startsWith("#"));
                    missing.removeAll(applicationSchema(database));
                    if (!missing.isEmpty()) {
                        missing.forEach(item -> System.err.println("Missing required schema object: " + item));
                        throw new IllegalStateException("Candidate schema contract is incomplete.");
                    }
                    if (args[0].equals("ready")) {
                        verifyGoogleContract(database);
                        if (!legacyActionChecks(database).isEmpty()) {
                            throw new IllegalStateException("A legacy audit action check still rejects new actions.");
                        }
                    }
                    System.out.println("Verified candidate table, column, key, and index requirements.");
                }
                return;
            }
            if (args.length != 4 || !args[0].equals("migrate")) {
                throw new IllegalArgumentException("Expected migrate, backup, target and migration paths.");
            }
            stage = "closed snapshot identity";
            Path backup = Path.of(args[1]).toAbsolutePath().normalize();
            Path target = Path.of(args[2]).toAbsolutePath().normalize();
            if (!Files.exists(backup)) throw new NoSuchFileException(backup.toString());
            if (!Files.exists(target)) throw new NoSuchFileException(target.toString());
            if (!Files.isRegularFile(backup, java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                    !Files.isRegularFile(target, java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                    Files.isSameFile(backup, target) || Files.mismatch(backup, target) != -1) {
                throw new IllegalStateException("Target must be a separate, byte-identical closed snapshot.");
            }
            stage = "opening and validating versioned migration SQL";
            var statements = readMigrationStatements(Path.of(args[3]));
            String user = required("SMARTSTOCK_DB_USER");
            String password = required("SMARTSTOCK_DB_PASSWORD");
            stage = "opening backup and migration target";
            try (Connection original = open(backup, user, password, true);
                 Connection database = open(target, user, password, false)) {
                stage = "baseline row counts and fingerprints";
                var tables = existingColumns(original);
                var before = fingerprints(original, tables);
                var existingStructure = applicationSchema(original);
                stage = "additive Google schema migration";
                migrate(database, statements);
                stage = "post-migration preservation of existing data and schema";
                verifyPreservation(database, tables, before, existingStructure);
            }
        } catch (Exception failure) {
            String operation = failure instanceof MigrationSqlException sql ? " / " + sql.operation : "";
            String detail = failure instanceof SQLException sql
                    ? " (SQL state " + sql.getSQLState() + ", H2 error " + sql.getErrorCode() + ")" : "";
            System.err.println("Failed stage: " + stage + operation + detail + " [" + failure.getClass().getSimpleName() + "].");
            // JDBC error messages can contain row data or credentials. Only print messages defined here.
            if (failure instanceof NoSuchFileException missing) {
                System.err.println("Missing filesystem input: " + safePath(missing.getFile()));
                if (missing.getFile() != null) {
                    System.err.println("Resolved filesystem input: " +
                            safePath(Path.of(missing.getFile()).toAbsolutePath().normalize().toString()));
                }
                System.err.println("Java working directory: " + safePath(System.getProperty("user.dir")));
                for (StackTraceElement frame : missing.getStackTrace()) {
                    System.err.println("  at " + frame);
                }
            }
            if (failure instanceof IllegalStateException) System.err.println(failure.getMessage());
            System.exit(1);
        }
    }

    private static void verifyAdminLogin(URI origin) throws Exception {
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
                .followRedirects(HttpClient.Redirect.NEVER).cookieHandler(cookies).build();
        URI login = origin.resolve("/login");
        var page = client.send(HttpRequest.newBuilder(login).timeout(Duration.ofSeconds(15)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        logResponse("GET login", origin, login, page);
        var input = Pattern.compile("(?i)<input[^>]*name=\"_csrf\"[^>]*>").matcher(page.body());
        boolean hasInput = input.find();
        var token = Pattern.compile("(?i)value=\"([A-Za-z0-9_=-]+)\"").matcher(hasInput ? input.group() : "");
        boolean hasToken = token.find();
        System.out.printf("Authentication probe: transport=%s csrf=%s cookies-eligible-for-login=%s%n",
                origin.getScheme(), hasToken, hasCookiesFor(cookies, login));
        if (page.statusCode() != 200 || !hasToken) throw new IllegalStateException("The login form or CSRF field was unavailable.");

        String form = "username=admin&password=" +
                URLEncoder.encode(required("SMARTSTOCK_ADMIN_PASSWORD"), StandardCharsets.UTF_8)
                + "&_csrf=" + URLEncoder.encode(token.group(1), StandardCharsets.UTF_8);
        var response = client.send(HttpRequest.newBuilder(login).timeout(Duration.ofSeconds(20))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Origin", login.getScheme() + "://" + login.getAuthority())
                        .header("Referer", login.toString())
                        .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.discarding());
        logResponse("POST login", origin, login, response);
        URI landing = redirect(login, response);
        if (response.statusCode() < 300 || response.statusCode() > 399 || landing == null
                || !sameOrigin(origin, landing) || "/login".equals(landing.getPath())) {
            throw new IllegalStateException("Administrator login did not return a successful same-origin redirect.");
        }

        URI employees = origin.resolve("/employees");
        System.out.printf("Authentication probe: cookies-eligible-for-employees=%s%n",
                hasCookiesFor(cookies, employees));
        var adminPage = client.send(HttpRequest.newBuilder(employees).timeout(Duration.ofSeconds(25)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        logResponse("GET employees", origin, employees, adminPage);
        boolean employeePage = Pattern.compile("(?is)<title>[^<]*employees[^<]*</title>")
                .matcher(adminPage.body()).find();
        if (adminPage.statusCode() != 200 || !employeePage) {
            throw new IllegalStateException("The authenticated Employees page was not returned.");
        }
        System.out.println("Verified authenticated administrator access to Employees.");
    }

    private static boolean hasCookiesFor(CookieManager cookies, URI request) throws java.io.IOException {
        return cookies.get(request, Map.of()).values().stream().flatMap(List::stream)
                .anyMatch(value -> !value.isBlank());
    }

    private static URI redirect(URI request, HttpResponse<?> response) {
        try {
            return response.headers().firstValue("Location").map(request::resolve).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean sameOrigin(URI origin, URI destination) {
        return origin.getScheme().equalsIgnoreCase(destination.getScheme())
                && origin.getHost().equalsIgnoreCase(destination.getHost())
                && effectivePort(origin) == effectivePort(destination) && destination.getUserInfo() == null;
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }

    private static void logResponse(String step, URI origin, URI request, HttpResponse<?> response) {
        URI location = redirect(request, response);
        String destination = location == null ? "none" : !sameOrigin(origin, location) ? "different-origin"
                : Set.of("/", "/login", "/dashboard", "/employees", "/products").contains(location.getPath())
                ? location.getPath() : "other-same-origin";
        System.out.printf("Authentication probe: %s status=%d redirect=%s login-error=%s%n",
                step, response.statusCode(), destination, "/login".equals(destination)
                        && location.getRawQuery() != null && location.getRawQuery().matches("(^|.*&)error(?:[=&].*)?"));
        List<String> headers = response.headers().allValues("Set-Cookie");
        for (String header : headers) {
            var attributes = new HashMap<String, String>();
            String[] parts = header.split(";");
            for (int i = 1; i < parts.length; i++) {
                String[] pair = parts[i].strip().split("=", 2);
                attributes.put(pair[0].toLowerCase(java.util.Locale.ROOT), pair.length == 2 ? pair[1] : "");
            }
            String sameSite = attributes.getOrDefault("samesite", "").toLowerCase(java.util.Locale.ROOT);
            if (!Set.of("lax", "strict", "none").contains(sameSite)) sameSite = "unspecified";
            System.out.printf("Authentication probe: set-cookie secure=%s http-only=%s same-site=%s domain-set=%s root-path=%s%n",
                    attributes.containsKey("secure"), attributes.containsKey("httponly"), sameSite,
                    attributes.containsKey("domain"), "/".equals(attributes.get("path")));
        }
        if (headers.isEmpty()) System.out.println("Authentication probe: set-cookie absent.");
    }

    static Connection open(Path file, String user, String password, boolean readOnly) throws SQLException {
        String path = file.toString().replace('\\', '/');
        if (!path.endsWith(".mv.db") || path.contains(";") || path.contains("\n") || path.contains("\r")) {
            throw new IllegalArgumentException("Expected an H2 MVStore path without JDBC options.");
        }
        Connection connection = DriverManager.getConnection(
                "jdbc:h2:file:" + path.substring(0, path.length() - 6) + ";IFEXISTS=TRUE" +
                        (readOnly ? ";ACCESS_MODE_DATA=r" : ""), user, password);
        if (!connection.getMetaData().getDatabaseProductVersion().startsWith(VERSION + " ")) {
            connection.close();
            throw new IllegalStateException("This migration requires H2 " + VERSION + ".");
        }
        return connection;
    }

    static void migrate(Connection database, Path script) throws Exception {
        migrate(database, readMigrationStatements(script));
    }

    private static void migrate(Connection database, List<Ddl> statements) throws SQLException {
        database.setSchema("PUBLIC");
        var retiring = legacyActionChecks(database);
        try (var table = database.getMetaData().getTables(null, "PUBLIC", EVENT, new String[]{"BASE TABLE"})) {
            if (table.next()) {
                try { widenLegacyAction(database); }
                catch (SQLException failure) { throw new MigrationSqlException("expanding legacy audit enum", failure); }
            }
        }
        try (var statement = database.createStatement()) {
            for (Ddl ddl : statements) {
                try {
                    statement.execute(ddl.sql());
                } catch (SQLException failure) {
                    throw new MigrationSqlException(ddl.label(), failure);
                }
                System.out.println("Applied or already present: " + ddl.label());
            }
        }
        try (var statement = database.createStatement()) {
            for (String check : retiring) {
                // The broader constraint is already in place. Only equivalent legacy allowlists retire.
                try {
                    statement.execute("ALTER TABLE PUBLIC.EMPLOYEE_GOOGLE_LINK_EVENT DROP CONSTRAINT " + quote(check));
                } catch (SQLException failure) {
                    throw new MigrationSqlException("retiring recognized legacy audit action check", failure);
                }
            }
        }
        verifyGoogleContract(database);
    }

    private record Ddl(String sql, String label) {}

    private static List<Ddl> readMigrationStatements(Path script) throws Exception {
        var statements = new ArrayList<Ddl>();
        try (var reader = new ScriptReader(Files.newBufferedReader(script))) {
            reader.setSkipRemarks(true);
            String sql;
            int number = 0;
            while ((sql = reader.readStatement()) != null) {
                if (sql.isBlank()) continue;
                number++;
                var ddl = Pattern.compile("(?is)^\\s*(ALTER TABLE|CREATE UNIQUE INDEX|CREATE INDEX|CREATE TABLE)\\s+"
                        + "(?:IF NOT EXISTS\\s+)?([a-z_][a-z_0-9]*)").matcher(sql);
                if (!ddl.find()) throw new IllegalStateException("Unexpected statement in the additive migration.");
                String label = "statement " + number + " (" + ddl.group(1).toUpperCase(java.util.Locale.ROOT)
                        + " " + ddl.group(2);
                var object = Pattern.compile("(?i)\\bADD (?:COLUMN|CONSTRAINT) (?:IF NOT EXISTS )?([a-z_][a-z_0-9]*)")
                        .matcher(sql);
                label += (object.find() ? "." + object.group(1) : "") + ")";
                statements.add(new Ddl(sql, label));
            }
            if (number != 14) throw new IllegalStateException("Incomplete versioned Google schema migration.");
        }
        return statements;
    }

    private static List<String> legacyActionChecks(Connection database) throws SQLException {
        var legacy = new ArrayList<String>();
        try (var statement = database.createStatement();
             var rows = statement.executeQuery("""
                 SELECT c.CONSTRAINT_NAME, c.CHECK_CLAUSE
                 FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS c
                 JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS t
                   ON t.CONSTRAINT_SCHEMA=c.CONSTRAINT_SCHEMA AND t.CONSTRAINT_NAME=c.CONSTRAINT_NAME
                 WHERE t.TABLE_SCHEMA='PUBLIC' AND t.TABLE_NAME='EMPLOYEE_GOOGLE_LINK_EVENT'
                 """)) {
            while (rows.next()) {
                String clause = rows.getString(2);
                if (!Pattern.compile("(?i)\\bACTION\\b").matcher(clause).find()) continue;
                var match = ACTION_LIST.matcher(clause);
                if (!match.matches()) throw new IllegalStateException("An unrecognized audit action constraint needs review.");
                Set<String> values = LABEL.matcher(match.group(1)).results()
                        .map(result -> result.group(1)).collect(java.util.stream.Collectors.toSet());
                if (values.equals(LEGACY_ACTIONS)) legacy.add(rows.getString(1));
                else if (!values.equals(Set.copyOf(ACTIONS))) {
                    throw new IllegalStateException("An unrecognized audit action allowlist needs review.");
                }
            }
        }
        return legacy;
    }

    private static List<String> enumActions(Connection database) throws SQLException {
        var actions = new ArrayList<String>();
        try (var statement = database.createStatement();
             var rows = statement.executeQuery("""
                 SELECT e.VALUE_NAME FROM INFORMATION_SCHEMA.ENUM_VALUES e
                 JOIN INFORMATION_SCHEMA.COLUMNS c
                   ON e.OBJECT_SCHEMA=c.TABLE_SCHEMA AND e.OBJECT_NAME=c.TABLE_NAME AND e.ENUM_IDENTIFIER=c.DTD_IDENTIFIER
                 WHERE c.TABLE_SCHEMA='PUBLIC' AND c.TABLE_NAME='EMPLOYEE_GOOGLE_LINK_EVENT'
                   AND c.COLUMN_NAME='ACTION' ORDER BY e.VALUE_ORDINAL
                 """)) {
            while (rows.next()) actions.add(rows.getString(1));
        }
        return actions;
    }

    private static void widenLegacyAction(Connection database) throws SQLException {
        var labels = enumActions(database);
        if (Set.copyOf(labels).equals(Set.copyOf(ACTIONS))) return;
        if (!labels.isEmpty() && !Set.copyOf(labels).equals(LEGACY_ACTIONS)) {
            throw new IllegalStateException("An unrecognized audit action type needs review.");
        }
        var ordered = new ArrayList<>(labels.isEmpty() ? ACTIONS : labels);
        if (!labels.isEmpty()) ordered.add("EMAIL_APPROVED");
        String enumValues = ordered.stream().map(value -> "'" + value + "'")
                .collect(java.util.stream.Collectors.joining(","));
        try (var statement = database.createStatement()) {
            statement.execute("ALTER TABLE PUBLIC.EMPLOYEE_GOOGLE_LINK_EVENT ALTER COLUMN ACTION SET DATA TYPE ENUM(" + enumValues + ")");
        }
    }

    private static void verifyGoogleContract(Connection db) throws SQLException {
        var meta = db.getMetaData();
        column(meta, EMPLOYEE, "GOOGLE_SUBJECT", Types.VARCHAR, 255, true);
        column(meta, EMPLOYEE, "GOOGLE_EMAIL", Types.VARCHAR, 254, true);
        column(meta, EMPLOYEE, "GOOGLE_LINKED_AT", Types.TIMESTAMP_WITH_TIMEZONE, 0, true);
        column(meta, EMPLOYEE, "GOOGLE_LINK_VERSION", Types.BIGINT, 0, false);
        try (var rows = meta.getColumns(null, "PUBLIC", EMPLOYEE, "GOOGLE_LINK_VERSION")) {
            if (!rows.next() || !"0".equals(rows.getString("COLUMN_DEF"))) {
                throw new IllegalStateException("Google link version must default to zero.");
            }
        }
        column(meta, EMPLOYEE, "GOOGLE_INVITE_HASH", Types.VARCHAR, 64, true);
        column(meta, EMPLOYEE, "GOOGLE_INVITE_EXPIRES_AT", Types.TIMESTAMP_WITH_TIMEZONE, 0, true);
        column(meta, EMPLOYEE, "GOOGLE_INVITED_BY", Types.VARCHAR, 50, true);
        column(meta, EVENT, "ID", Types.BIGINT, 0, false);
        column(meta, EVENT, "EMPLOYEE_ID", Types.BIGINT, 0, false);
        column(meta, EVENT, "ACTOR", Types.VARCHAR, 50, false);
        column(meta, EVENT, "AUTHORIZED_BY", Types.VARCHAR, 50, true);
        column(meta, EVENT, "OCCURRED_AT", Types.TIMESTAMP_WITH_TIMEZONE, 0, false);
        try (var rows = meta.getColumns(null, "PUBLIC", EVENT, "ACTION")) {
            if (!rows.next() || rows.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls ||
                    !Set.copyOf(enumActions(db)).equals(Set.copyOf(ACTIONS))) {
                throw new IllegalStateException("Audit action enum or nullability is incompatible.");
            }
        }
        try (var rows = meta.getColumns(null, "PUBLIC", EVENT, "ID")) {
            if (!rows.next() || !"YES".equals(rows.getString("IS_AUTOINCREMENT"))) {
                throw new IllegalStateException("Audit identity column is missing.");
            }
        }
        try (var rows = meta.getPrimaryKeys(null, "PUBLIC", EVENT)) {
            if (!rows.next() || !"ID".equals(rows.getString("COLUMN_NAME")) || rows.next()) {
                throw new IllegalStateException("Audit primary key is incompatible.");
            }
        }
        boolean foreignKey = false;
        try (var rows = meta.getImportedKeys(null, "PUBLIC", EVENT)) {
            while (rows.next()) {
                foreignKey |= "EMPLOYEE_ID".equals(rows.getString("FKCOLUMN_NAME")) &&
                        EMPLOYEE.equals(rows.getString("PKTABLE_NAME")) && "ID".equals(rows.getString("PKCOLUMN_NAME"));
            }
        }
        if (!foreignKey) throw new IllegalStateException("Employee audit foreign key is missing.");
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("""
                 SELECT CHECK_CLAUSE FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS
                 WHERE CONSTRAINT_SCHEMA='PUBLIC' AND CONSTRAINT_NAME='CK_EMPLOYEE_GOOGLE_EMAIL_LOWER'
                 """)) {
            if (!rows.next() || !rows.getString(1).replaceAll("[\\s\"]", "")
                    .matches("(?i)\\(?GOOGLE_EMAIL=LOWER\\(GOOGLE_EMAIL\\)\\)?")) {
                throw new IllegalStateException("Google email lower-case check is incompatible.");
            }
        }
        index(meta, EMPLOYEE, "UK_EMPLOYEE_GOOGLE_SUBJECT", true, List.of("GOOGLE_SUBJECT"));
        index(meta, EMPLOYEE, "UK_EMPLOYEE_GOOGLE_EMAIL", true, List.of("GOOGLE_EMAIL"));
        index(meta, EVENT, "IDX_EMPLOYEE_GOOGLE_LINK_EVENT_EMPLOYEE", false, List.of("EMPLOYEE_ID", "OCCURRED_AT"));
    }

    private static void column(DatabaseMetaData meta, String table, String name, int type, int size, boolean nullable)
            throws SQLException {
        try (ResultSet rows = meta.getColumns(null, "PUBLIC", table, name)) {
            if (!rows.next() || rows.getInt("DATA_TYPE") != type ||
                    (size > 0 && rows.getInt("COLUMN_SIZE") < size) ||
                    rows.getInt("NULLABLE") != (nullable ? DatabaseMetaData.columnNullable : DatabaseMetaData.columnNoNulls)) {
                throw new IllegalStateException("Incompatible column " + table + "." + name + ".");
            }
        }
    }

    private static void index(DatabaseMetaData meta, String table, String name, boolean unique, List<String> columns)
            throws SQLException {
        var actual = new TreeMap<Integer, String>();
        try (var rows = meta.getIndexInfo(null, "PUBLIC", table, unique, false)) {
            while (rows.next()) {
                if (name.equals(rows.getString("INDEX_NAME"))) {
                    actual.put(rows.getInt("ORDINAL_POSITION"), rows.getString("COLUMN_NAME"));
                }
            }
        }
        if (!columns.equals(List.copyOf(actual.values()))) throw new IllegalStateException("Incompatible index " + name + ".");
    }

    private static final class MigrationSqlException extends SQLException {
        final String operation;

        MigrationSqlException(String operation, SQLException failure) {
            super(null, failure.getSQLState(), failure.getErrorCode());
            this.operation = operation;
        }
    }

    private record Table(String schema, String name) {}
    private record Fingerprint(long count, BigInteger digest) {}

    private static Map<Table, List<String>> existingColumns(Connection database) throws SQLException {
        var tables = new LinkedHashMap<Table, List<String>>();
        var meta = database.getMetaData();
        try (var rows = meta.getTables(null, null, null, new String[]{"BASE TABLE"})) {
            while (rows.next()) {
                String schema = rows.getString("TABLE_SCHEM");
                if ("INFORMATION_SCHEMA".equals(schema)) continue;
                String name = rows.getString("TABLE_NAME");
                var columns = new ArrayList<String>();
                try (var fields = meta.getColumns(null, schema, name, null)) {
                    while (fields.next()) {
                        if (schema.equals(fields.getString("TABLE_SCHEM")) && name.equals(fields.getString("TABLE_NAME"))) {
                            columns.add(fields.getString("COLUMN_NAME"));
                        }
                    }
                }
                tables.put(new Table(schema, name), columns);
            }
        }
        if (!tables.containsKey(new Table("PUBLIC", EMPLOYEE))) {
            throw new IllegalStateException("The snapshot does not contain the SmartStock employee table.");
        }
        return tables;
    }

    private static Set<String> applicationSchema(Connection database) throws SQLException {
        var result = new TreeSet<String>();
        var meta = database.getMetaData();
        for (var entry : existingColumns(database).entrySet()) {
            var table = entry.getKey();
            if (!table.schema().equals("PUBLIC")) continue;
            String name = table.name();
            result.add("TABLE " + name);
            entry.getValue().forEach(column -> result.add("COLUMN " + name + "." + column));

            var primary = new TreeMap<Integer, String>();
            try (var rows = meta.getPrimaryKeys(null, "PUBLIC", name)) {
                while (rows.next()) primary.put(rows.getInt("KEY_SEQ"), rows.getString("COLUMN_NAME"));
            }
            if (!primary.isEmpty()) result.add("PRIMARY " + name + " " + String.join(",", primary.values()));

            var uniqueIndexes = new HashMap<String, Map<Integer, String>>();
            var explicitIndexes = new HashMap<String, Map<Integer, String>>();
            try (var rows = meta.getIndexInfo(null, "PUBLIC", name, false, false)) {
                while (rows.next()) {
                    String index = rows.getString("INDEX_NAME");
                    String column = rows.getString("COLUMN_NAME");
                    if (index == null || column == null) continue;
                    int ordinal = rows.getInt("ORDINAL_POSITION");
                    if (!rows.getBoolean("NON_UNIQUE")) {
                        uniqueIndexes.computeIfAbsent(index, ignored -> new TreeMap<>()).put(ordinal, column);
                    }
                    if (index.startsWith("IDX_")) {
                        explicitIndexes.computeIfAbsent(index, ignored -> new TreeMap<>()).put(ordinal, column);
                    }
                }
            }
            uniqueIndexes.values().forEach(index -> result.add("UNIQUE " + name + " " + String.join(",", index.values())));
            explicitIndexes.forEach((index, columns) ->
                    result.add("INDEX " + name + " " + index + " " + String.join(",", columns.values())));

            var foreignKeys = new HashMap<String, Map<Integer, String>>();
            try (var rows = meta.getImportedKeys(null, "PUBLIC", name)) {
                while (rows.next()) {
                    foreignKeys.computeIfAbsent(rows.getString("FK_NAME"), ignored -> new TreeMap<>())
                            .put(rows.getInt("KEY_SEQ"), rows.getString("FKCOLUMN_NAME") + "->" +
                                    rows.getString("PKTABLE_SCHEM") + "." + rows.getString("PKTABLE_NAME") + "." +
                                    rows.getString("PKCOLUMN_NAME"));
                }
            }
            foreignKeys.values().forEach(key -> result.add("FOREIGN " + name + " " + String.join(",", key.values())));
        }
        return result;
    }

    private static Map<Table, Fingerprint> fingerprints(Connection database, Map<Table, List<String>> tables)
            throws Exception {
        var result = new HashMap<Table, Fingerprint>();
        var hash = MessageDigest.getInstance("SHA-256");
        for (var entry : tables.entrySet()) {
            Table table = entry.getKey();
            List<String> fields = entry.getValue();
            String projection = fields.stream().map(H2DeploymentMigration::quote)
                    .collect(java.util.stream.Collectors.joining(","));
            long count = 0;
            var combined = BigInteger.ZERO;
            try (var statement = database.createStatement();
                 var rows = statement.executeQuery("SELECT " + projection + " FROM " + quote(table.schema()) + "." + quote(table.name()))) {
                while (rows.next()) {
                    for (int i = 1; i <= fields.size(); i++) {
                        String value = rows.getString(i);
                        byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
                        hash.update(ByteBuffer.allocate(4).putInt(bytes == null ? -1 : bytes.length).array());
                        if (bytes != null) hash.update(bytes);
                    }
                    combined = combined.add(new BigInteger(1, hash.digest()));
                    count++;
                }
            }
            result.put(table, new Fingerprint(count, combined));
        }
        return result;
    }

    private static void verifyLossDomains(Connection database) throws SQLException {
        var definitions = Map.of(
                "CK_INVENTORY_LOSS_CAUSE", "CAUSEIN('DAMAGE','EXCESS','HANDLING','MOISTURE','OTHER','SPOILAGE','UNEXPLAINED')",
                "CK_INVENTORY_LOSS_STATUS", "STATUSIN('APPROVED','PENDING','REJECTED')");
        try (var statement = database.prepareStatement("""
                SELECT checks.CHECK_CLAUSE
                  FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS checks
                  JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS constraints
                    ON checks.CONSTRAINT_CATALOG = constraints.CONSTRAINT_CATALOG
                   AND checks.CONSTRAINT_SCHEMA = constraints.CONSTRAINT_SCHEMA
                   AND checks.CONSTRAINT_NAME = constraints.CONSTRAINT_NAME
                 WHERE constraints.TABLE_SCHEMA = 'PUBLIC'
                   AND constraints.TABLE_NAME = 'INVENTORY_LOSS_REQUEST'
                   AND constraints.CONSTRAINT_NAME = ?
                """)) {
            for (var definition : definitions.entrySet()) {
                statement.setString(1, definition.getKey());
                try (var rows = statement.executeQuery()) {
                    if (!rows.next() || !definition.getValue().equals(
                            rows.getString(1).replaceAll("[\\s\"]", ""))) {
                        throw new IllegalStateException("Missing or incompatible inventory loss domain: "
                                + definition.getKey());
                    }
                }
            }
        }
    }

    private static void verifyPreservation(Connection database, Map<Table, List<String>> tables,
                                           Map<Table, Fingerprint> before, Set<String> existingStructure)
            throws Exception {
        if (!applicationSchema(database).containsAll(existingStructure)) {
            throw new IllegalStateException("An existing table, column, index, or key was removed.");
        }
        if (!before.equals(fingerprints(database, tables))) {
            throw new IllegalStateException("An existing table's row count or data fingerprint changed.");
        }
        System.out.println("Verified original record counts and values in " + tables.size() + " tables.");
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String safePath(String path) {
        return path == null ? "(unspecified)" : path.replaceAll("[\\p{Cntrl}]", "?");
    }

    private static String databasePassword() {
        String value = System.getenv("SMARTSTOCK_DB_PASSWORD");
        if (value == null) throw new IllegalArgumentException("Set the private database password environment.");
        return value;
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("Required database credential is missing.");
        return value;
    }
}
