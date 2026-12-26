package io.gamov.irontrainer;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;

/** Boots with the production profile's Hibernate start setting: no database metadata is
 * queried at start, and database reads still work. */
@QuarkusTest
@TestProfile(ProdHibernateBootTest.ProdStartSetting.class)
class ProdHibernateBootTest {

    static final String START_OFFLINE = "quarkus.hibernate-orm.database.start-offline";

    /** The whole prod profile cannot boot here: Dev Services does not supply its datasource. */
    public static class ProdStartSetting implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            try {
                var prod = new SmallRyeConfigBuilder()
                        .addDefaultInterceptors()
                        .withProfile("prod")
                        .withSources(new PropertiesConfigSource(
                                Thread.currentThread().getContextClassLoader()
                                        .getResource("application.properties")))
                        .build();
                return Map.of(START_OFFLINE,
                        prod.getOptionalValue(START_OFFLINE, String.class).orElse("false"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Inject
    SessionFactory sessionFactory;

    @Test
    void hibernateReadsNoDatabaseMetadataAtBoot() {
        // Hibernate fills the catalog name only from a live connection at boot.
        assertNull(sessionFactory.unwrap(SessionFactoryImplementor.class).getJdbcServices()
                .getExtractedMetaDataSupport().getConnectionCatalogName());
        given().when().get("/api/jobs/summary").then().statusCode(200);
    }
}
