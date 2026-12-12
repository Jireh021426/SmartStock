import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.h2.tools.RunScript;

/** Operate on an existing H2 database using credentials from the environment. */
public class H2ErpMaintenance {
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            throw new IllegalArgumentException("Expected backup <archive>, migrate <sql>, or verify.");
        }
        String url = required("SMARTSTOCK_MAINTENANCE_JDBC_URL");
        if (!url.startsWith("jdbc:h2:") || !url.contains(";IFEXISTS=TRUE")) {
            throw new IllegalArgumentException("Use an existing H2 database with IFEXISTS=TRUE.");
        }
        String user = required("SMARTSTOCK_DB_USER");
        String password = System.getenv("SMARTSTOCK_DB_PASSWORD");
        if (password == null) {
            throw new IllegalArgumentException("Set SMARTSTOCK_DB_PASSWORD through the private environment.");
        }
        try (Connection db = DriverManager.getConnection(url, user, password)) {
            if (!db.getMetaData().getDatabaseProductVersion().startsWith("2.2.224")) {
                throw new IllegalStateException("SmartStock requires H2 2.2.224 for this operation.");
            }
            switch (args[0]) {
                case "backup" -> {
                    Path archive = argument(args);
                    if (Files.exists(archive)) {
                        throw new IllegalArgumentException("The backup destination already exists.");
                    }
                    try (var statement = db.createStatement()) {
                        statement.execute("BACKUP TO '" + archive.toString().replace("'", "''") + "'");
                    }
                }
                case "migrate" -> {
                    try (Reader sql = Files.newBufferedReader(argument(args))) {
                        RunScript.execute(db, sql);
                    }
                }
                case "verify" -> {
                    try (var statement = db.createStatement(); var rows = statement.executeQuery("SCRIPT")) {
                        while (rows.next()) {
                            // H2 serializes every table. Keep data out of console output.
                        }
                    }
                }
                default -> throw new IllegalArgumentException("Unknown H2 maintenance operation.");
            }
        } catch (SQLException error) {
            System.err.printf("H2 maintenance failed (SQLSTATE %s, code %d).%n",
                    error.getSQLState(), error.getErrorCode());
            System.exit(1);
        }
    }

    private static Path argument(String[] args) {
        if (args.length != 2) {
            throw new IllegalArgumentException("This operation requires a path.");
        }
        return Path.of(args[1]).toAbsolutePath().normalize();
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set " + key + " through the private environment.");
        }
        return value;
    }
}
