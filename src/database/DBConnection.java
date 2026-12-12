package database;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Centralized MySQL JDBC connection manager for the MediCare Hospital Management System.
 *
 * <p>All team modules (Patients, Doctors/Appointments, Billing, and Main Application)
 * must acquire connections through {@link #getConnection()} so connection configuration,
 * driver loading, timeout handling, and error translation remain consistent.</p>
 *
 * <p>Credentials are never hardcoded in source code. Configuration is resolved in order:</p>
 * <ol>
 *   <li>Explicit runtime configuration via {@link #configure(String, String, String)} (for tests)</li>
 *   <li>Environment variables: {@code DB_URL} / {@code HMS_DB_URL},
 *       {@code DB_USERNAME} / {@code DB_USER} / {@code HMS_DB_USERNAME} / {@code HMS_DB_USER},
 *       {@code DB_PASSWORD} / {@code HMS_DB_PASSWORD}</li>
 *   <li>Local properties file: {@code config/db.properties} or {@code db.properties} (gitignored)</li>
 * </ol>
 */
public final class DBConnection {

    private static final Logger LOGGER = Logger.getLogger(DBConnection.class.getName());

    public static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";
    public static final String DEFAULT_DATABASE_NAME = "hospital_management";
    public static final String DEFAULT_DB_URL =
            "jdbc:mysql://localhost:3306/" + DEFAULT_DATABASE_NAME
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
            + "&connectTimeout=5000&socketTimeout=15000";

    private static final int LOGIN_TIMEOUT_SECONDS = 10;

    private static volatile boolean driverLoaded = false;
    private static volatile String overrideUrl;
    private static volatile String overrideUsername;
    private static volatile String overridePassword;
    private static volatile DatabaseConfig cachedConfig;

    private DBConnection() {
        // Utility class; prevent instantiation.
    }

    /**
     * Immutable holder for resolved database connection settings.
     */
    private static final class DatabaseConfig {
        private final String url;
        private final String username;
        private final String password;

        private DatabaseConfig(String url, String username, String password) {
            this.url = url;
            this.username = username;
            this.password = password;
        }
    }

    /**
     * Overrides connection settings in memory (primarily for integration testing).
     *
     * @param url      JDBC URL
     * @param username MySQL username
     * @param password MySQL password
     */
    public static synchronized void configure(String url, String username, String password) {
        overrideUrl = url;
        overrideUsername = username;
        overridePassword = password;
        cachedConfig = null;
    }

    /**
     * Clears any runtime overrides and cached configuration so settings are re-resolved
     * from environment variables or properties files on the next connection request.
     */
    public static synchronized void resetConfiguration() {
        overrideUrl = null;
        overrideUsername = null;
        overridePassword = null;
        cachedConfig = null;
    }

    /**
     * Acquires an open JDBC {@link Connection} to the configured MediCare database.
     *
     * <p>Callers should wrap the returned connection in a {@code try-with-resources} block
     * so connections are promptly closed after each unit of work without creating unnecessary
     * idle connections.</p>
     *
     * @return open JDBC {@link Connection}
     * @throws SQLException if driver loading fails, credentials are missing, or MySQL cannot be reached
     */
    public static Connection getConnection() throws SQLException {
        ensureDriverLoaded();
        DatabaseConfig config = resolveConfig();
        return openConnection(config.url, config.username, config.password);
    }

    /**
     * Acquires a JDBC {@link Connection} to the MySQL server without binding to a specific
     * schema, allowing {@link DatabaseInitializer} to create the {@code hospital_management}
     * database when it does not yet exist.
     *
     * @return open server-level JDBC {@link Connection}
     * @throws SQLException if driver loading fails, credentials are missing, or MySQL cannot be reached
     */
    public static Connection getServerConnection() throws SQLException {
        ensureDriverLoaded();
        DatabaseConfig config = resolveConfig();
        String serverUrl = stripDatabaseFromUrl(config.url);
        return openConnection(serverUrl, config.username, config.password);
    }

    /**
     * Tests whether a connection can be established and validated against MySQL.
     *
     * @return {@code true} if the connection succeeds and responds within 3 seconds
     */
    public static boolean testConnection() {
        try (Connection conn = getConnection()) {
            return conn != null && !conn.isClosed() && conn.isValid(3);
        } catch (SQLException ex) {
            LOGGER.log(Level.WARNING, "Database connectivity check failed: " + ex.getMessage());
            return false;
        }
    }

    /**
     * Returns the target database name parsed from the active JDBC URL.
     *
     * @return database/schema name (defaults to {@code hospital_management})
     */
    public static String getDatabaseName() {
        try {
            DatabaseConfig config = resolveConfig();
            return extractDatabaseName(config.url);
        } catch (SQLException ex) {
            return DEFAULT_DATABASE_NAME;
        }
    }

    /**
     * Returns non-sensitive connection metadata (URL and username, never password)
     * for diagnostics and logging.
     *
     * @return sanitized connection summary
     */
    public static String getMaskedConnectionInfo() {
        try {
            DatabaseConfig config = resolveConfig();
            return "URL=" + config.url + ", User=" + config.username;
        } catch (SQLException ex) {
            return "Database credentials not configured (" + ex.getMessage() + ")";
        }
    }

    /**
     * Quietly closes any JDBC or I/O resource without throwing an exception.
     *
     * @param resource resource to close (may be {@code null})
     */
    public static void closeQuietly(AutoCloseable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (Exception ex) {
                LOGGER.log(Level.FINE, "Failed to close resource cleanly", ex);
            }
        }
    }

    private static void ensureDriverLoaded() throws SQLException {
        if (driverLoaded) {
            return;
        }
        synchronized (DBConnection.class) {
            if (!driverLoaded) {
                try {
                    Class.forName(MYSQL_DRIVER);
                    DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);
                    driverLoaded = true;
                } catch (ClassNotFoundException ex) {
                    throw new SQLException(
                            "MySQL JDBC Driver (" + MYSQL_DRIVER + ") not found on classpath. "
                            + "Ensure mysql-connector-j-*.jar is included in the classpath.",
                            "08001", ex);
                }
            }
        }
    }

    private static DatabaseConfig resolveConfig() throws SQLException {
        if (overrideUrl != null || overrideUsername != null || overridePassword != null) {
            String url = isBlank(overrideUrl) ? DEFAULT_DB_URL : overrideUrl.trim();
            if (isBlank(overrideUsername) || overridePassword == null) {
                throw new SQLException(
                        "Incomplete override database credentials. Username and password must be provided.",
                        "28000");
            }
            return new DatabaseConfig(url, overrideUsername.trim(), overridePassword);
        }

        DatabaseConfig local = cachedConfig;
        if (local != null) {
            return local;
        }

        synchronized (DBConnection.class) {
            if (cachedConfig != null) {
                return cachedConfig;
            }

            Properties props = loadPropertiesFile();

            String url = firstNonBlank(
                    System.getenv("DB_URL"),
                    System.getenv("HMS_DB_URL"),
                    props.getProperty("db.url"),
                    props.getProperty("DB_URL"),
                    DEFAULT_DB_URL);

            String username = firstNonBlank(
                    System.getenv("DB_USERNAME"),
                    System.getenv("DB_USER"),
                    System.getenv("HMS_DB_USERNAME"),
                    System.getenv("HMS_DB_USER"),
                    props.getProperty("db.username"),
                    props.getProperty("db.user"),
                    props.getProperty("DB_USERNAME"));

            String password = firstNonNull(
                    System.getenv("DB_PASSWORD"),
                    System.getenv("HMS_DB_PASSWORD"),
                    props.getProperty("db.password"),
                    props.getProperty("DB_PASSWORD"));

            if (isBlank(username) || password == null) {
                throw new SQLException(
                        "MySQL credentials are not configured. Set environment variables "
                        + "DB_USERNAME and DB_PASSWORD (or HMS_DB_USERNAME and HMS_DB_PASSWORD), "
                        + "or create config/db.properties from config/db.properties.example.",
                        "28000");
            }

            cachedConfig = new DatabaseConfig(url, username.trim(), password);
            return cachedConfig;
        }
    }

    private static Connection openConnection(String url, String username, String password) throws SQLException {
        try {
            Connection conn = DriverManager.getConnection(url, username, password);
            if (conn == null) {
                throw new SQLException("DriverManager returned null connection for URL: " + url, "08001");
            }
            return conn;
        } catch (SQLException ex) {
            throw translateConnectionException(ex, url);
        }
    }

    private static SQLException translateConnectionException(SQLException ex, String url) {
        int errorCode = ex.getErrorCode();
        String sqlState = ex.getSQLState();
        String message;

        if (errorCode == 1045 || "28000".equals(sqlState)) {
            message = "MySQL authentication failed (access denied). Please verify DB_USERNAME and DB_PASSWORD.";
        } else if (errorCode == 1049 || "42000".equals(sqlState)) {
            message = "Target database '" + extractDatabaseName(url)
                    + "' does not exist. Run DatabaseInitializer to create the schema.";
        } else if ("08S01".equals(sqlState) || "08001".equals(sqlState)
                || (ex.getMessage() != null && ex.getMessage().toLowerCase().contains("communications link failure"))) {
            message = "Unable to connect to MySQL server at " + sanitizeUrlForLog(url)
                    + ". Ensure MySQL Server is running and reachable.";
        } else {
            message = "Failed to connect to MySQL database (" + sanitizeUrlForLog(url) + "): " + ex.getMessage();
        }

        LOGGER.log(Level.FINE, "Translated connection SQLException [state=" + sqlState + ", code=" + errorCode + "]", ex);
        return new SQLException(message, sqlState, errorCode, ex);
    }

    private static Properties loadPropertiesFile() {
        Properties props = new Properties();
        Path[] candidates = {
            Paths.get("config", "db.properties"),
            Paths.get("db.properties")
        };
        for (Path candidate : candidates) {
            if (Files.exists(candidate)) {
                try (FileInputStream fis = new FileInputStream(candidate.toFile())) {
                    props.load(fis);
                    break;
                } catch (IOException ex) {
                    LOGGER.log(Level.WARNING, "Could not read database configuration from " + candidate, ex);
                }
            }
        }
        return props;
    }

    private static String stripDatabaseFromUrl(String url) {
        int schemeIdx = url.indexOf("://");
        if (schemeIdx < 0) {
            return url;
        }
        int pathIdx = url.indexOf('/', schemeIdx + 3);
        if (pathIdx < 0) {
            return url;
        }
        int queryIdx = url.indexOf('?', pathIdx);
        String prefix = url.substring(0, pathIdx + 1);
        return queryIdx >= 0 ? prefix + url.substring(queryIdx) : prefix;
    }

    private static String extractDatabaseName(String url) {
        int schemeIdx = url.indexOf("://");
        if (schemeIdx < 0) {
            return DEFAULT_DATABASE_NAME;
        }
        int pathIdx = url.indexOf('/', schemeIdx + 3);
        if (pathIdx < 0 || pathIdx + 1 >= url.length()) {
            return DEFAULT_DATABASE_NAME;
        }
        int queryIdx = url.indexOf('?', pathIdx + 1);
        String dbName = queryIdx >= 0
                ? url.substring(pathIdx + 1, queryIdx)
                : url.substring(pathIdx + 1);
        return isBlank(dbName) ? DEFAULT_DATABASE_NAME : dbName.trim();
    }

    private static String sanitizeUrlForLog(String url) {
        int queryIdx = url.indexOf('?');
        return queryIdx >= 0 ? url.substring(0, queryIdx) : url;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (!isBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
