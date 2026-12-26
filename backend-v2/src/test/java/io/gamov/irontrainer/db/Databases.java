package io.gamov.irontrainer.db;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.eclipse.microprofile.config.ConfigProvider;
import org.postgresql.ds.PGSimpleDataSource;

/** Extra databases on the Postgres that Dev Services started for the test. */
final class Databases {

    private Databases() {}

    /** The database the application uses when {@code name} is null. */
    static PGSimpleDataSource open(String name) {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setURL(config("quarkus.datasource.jdbc.url"));
        ds.setUser(config("quarkus.datasource.username"));
        ds.setPassword(config("quarkus.datasource.password"));
        if (name != null) {
            ds.setDatabaseName(name);
        }
        return ds;
    }

    static PGSimpleDataSource create(String name) throws SQLException {
        drop(name);
        sql(open(null), "CREATE DATABASE " + name);
        return open(name);
    }

    static void drop(String name) throws SQLException {
        sql(open(null), "DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
    }

    static void sql(DataSource db, String... statements) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }

    static String text(DataSource db, String query) throws SQLException {
        try (Connection c = db.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(query)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static String config(String key) {
        return ConfigProvider.getConfig().getValue(key, String.class);
    }
}
