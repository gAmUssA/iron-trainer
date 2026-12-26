package io.gamov.irontrainer.db;

import io.quarkus.flyway.FlywayConfigurationCustomizer;
import jakarta.enterprise.context.ApplicationScoped;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.jboss.logging.Logger;

/**
 * Brings the schema up to date before anything else uses the database (ADR 0075).
 *
 * <p>Flyway needs about 40 database round trips to conclude that nothing is pending, on every
 * wake of a sleeping instance. One query answers the same question. Flyway still runs, and still
 * decides, whenever that answer is anything but "exactly current" or cannot be had.
 *
 * <p>Quarkus calls this customizer while it runs Flyway's start actions, which is before
 * Hibernate, every StartupEvent observer and the HTTP port. No later hook keeps that order.
 */
@ApplicationScoped
public class SchemaMigration implements FlywayConfigurationCustomizer {

    private static final Logger LOG = Logger.getLogger(SchemaMigration.class);
    private static final String UNDEFINED_TABLE = "42P01";

    /** Setting this to true or false hands the decision back to Quarkus, which obeys it itself. */
    private static final String MIGRATE_AT_START = "quarkus.flyway.migrate-at-start";

    @Override
    public void customize(FluentConfiguration configuration) {
        Optional<Boolean> override = ConfigProvider.getConfig()
                .getOptionalValue(MIGRATE_AT_START, Boolean.class);
        if (override.isPresent()) {
            LOG.infof("%s=%s is set; quick schema check is off.", MIGRATE_AT_START, override.get());
            return;
        }
        run(configuration.load());
    }

    /** Returns true when Flyway ran. Any failure to reach or migrate the database stops the boot. */
    static boolean run(Flyway flyway) {
        if (isCurrent(flyway.getConfiguration())) {
            return false;
        }
        flyway.migrate();
        return true;
    }

    private static boolean isCurrent(Configuration config) {
        try (Connection connection = connect(config)) {
            if (connection == null) {
                return false;
            }
            List<SchemaHistory.Bundled> bundled = SchemaHistory.bundled(config);
            if (SchemaHistory.isCurrent(bundled, readHistory(connection, config.getTable()))) {
                LOG.infof("Schema is up to date at version %s. No migration necessary.",
                        bundled.getLast().version());
                return true;
            }
            LOG.info("Schema history differs from the bundled migrations; running Flyway.");
        } catch (SQLException e) {
            if (UNDEFINED_TABLE.equals(e.getSQLState())) {
                LOG.info("No schema history yet; running Flyway.");
            } else {
                LOG.warnf(e, "Schema check failed; running Flyway.");
            }
        } catch (SchemaHistory.UnsupportedSetupException e) {
            LOG.warnf("Quick schema check does not support this build (%s), so every boot runs "
                    + "Flyway in full. Extend SchemaHistory to restore fast boots.", e.getMessage());
        } catch (FlywayException e) {
            LOG.warnf(e, "Schema check failed; running Flyway.");
        }
        return false;
    }

    /** Null hands the retries to Flyway. Without retries, trying again would only delay the failure. */
    private static Connection connect(Configuration config) {
        try {
            return config.getDataSource().getConnection();
        } catch (SQLException e) {
            if (config.getConnectRetries() > 0) {
                return null;
            }
            throw new IllegalStateException("Cannot connect to the database to check its schema", e);
        }
    }

    private static List<SchemaHistory.Applied> readHistory(Connection connection, String name)
            throws SQLException {
        String table = '"' + name.replace("\"", "\"\"") + '"';
        // Flyway reads the current schema only; an unqualified name could match a later one.
        String sql = "SELECT version, description, type, checksum, success FROM " + table
                + " h WHERE h.tableoid = to_regclass(quote_ident(current_schema()) || '.' || ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                List<SchemaHistory.Applied> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(new SchemaHistory.Applied(rs.getString(1), rs.getString(2),
                            rs.getString(3), (Integer) rs.getObject(4), rs.getBoolean(5)));
                }
                return rows;
            }
        }
    }
}
