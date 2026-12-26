package io.gamov.irontrainer.db;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.resource.LoadableResource;
import org.flywaydb.core.internal.resolver.ChecksumCalculator;
import org.flywaydb.core.internal.resource.ResourceName;
import org.flywaydb.core.internal.resource.ResourceNameParser;

/**
 * Compares the Flyway history table with the migrations in this build. It only recognises plain
 * versioned SQL migrations and one baseline row; everything else is "not current", so Flyway
 * handles it.
 */
final class SchemaHistory {

    record Bundled(MigrationVersion version, String description, int checksum) {}

    record Applied(String version, String description, String type, Integer checksum, boolean success) {}

    /** This build uses a Flyway feature that only Flyway itself can judge. */
    static final class UnsupportedSetupException extends RuntimeException {
        UnsupportedSetupException(String message) {
            super(message);
        }
    }

    private SchemaHistory() {}

    /** The bundled migrations in version order, with names and checksums computed by Flyway itself. */
    static List<Bundled> bundled(Configuration config) {
        if (config.getDefaultSchema() != null || config.getSchemas().length > 0) {
            throw new UnsupportedSetupException("custom Flyway schemas");
        }
        if (config.getCallbacks().length > 0 || config.getJavaMigrations().length > 0
                || !config.getJavaMigrationClassProvider().getClasses().isEmpty()) {
            throw new UnsupportedSetupException("Java migrations or callbacks");
        }
        ResourceNameParser parser = new ResourceNameParser(config);
        List<Bundled> found = new ArrayList<>();
        for (LoadableResource file : config.getResourceProvider()
                .getResources("", config.getSqlMigrationSuffixes())) {
            ResourceName name = parser.parse(file.getFilename());
            if (!name.isValid() || name.getVersion() == null
                    || !config.getSqlMigrationPrefix().equals(name.getPrefix())) {
                throw new UnsupportedSetupException("not a versioned migration: " + file.getFilename());
            }
            found.add(new Bundled(name.getVersion(), name.getDescription(),
                    ChecksumCalculator.calculate(file)));
        }
        found.sort(Comparator.comparing(Bundled::version));
        return found;
    }

    static boolean isCurrent(List<Bundled> bundled, List<Applied> applied) {
        if (bundled.isEmpty()) {
            return false;
        }
        Map<MigrationVersion, Bundled> pending = new HashMap<>();
        for (Bundled b : bundled) {
            if (pending.put(b.version(), b) != null) {
                return false;
            }
        }
        MigrationVersion baseline = null;
        for (Applied row : applied) {
            if (!row.success() || row.version() == null) {
                return false;
            }
            MigrationVersion version = MigrationVersion.fromVersion(row.version());
            if ("BASELINE".equals(row.type()) && baseline == null) {
                baseline = version;
                continue;
            }
            Bundled match = pending.remove(version);
            if (!"SQL".equals(row.type()) || match == null || row.checksum() == null
                    || match.checksum() != row.checksum()
                    || !match.description().equals(row.description())) {
                return false;
            }
        }
        // Flyway never applies what a baseline already covers.
        for (MigrationVersion version : pending.keySet()) {
            if (baseline == null || version.compareTo(baseline) > 0) {
                return false;
            }
        }
        return true;
    }
}
