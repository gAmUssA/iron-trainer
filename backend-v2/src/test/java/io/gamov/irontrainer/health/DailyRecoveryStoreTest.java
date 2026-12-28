package io.gamov.irontrainer.health;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Which database errors stop an ingest and which lead to the per-day retry. */
class DailyRecoveryStoreTest {

    @ParameterizedTest
    @CsvSource({
            ",      true",    // the pool's acquisition timeout
            "08001, true",    // connection refused
            "08006, true",    // connection broken
            "53300, true",    // too many connections
            "57P01, true",    // terminated by an administrator
            "57P03, true",    // server starting up
            "22021, false",   // invalid character
            "23503, false",   // foreign key
            "40P01, false",   // deadlock
            "57014, false"})  // statement cancelled
    void onlyConnectionErrorsStopTheIngest(String state, boolean connectionFailure) {
        assertEquals(connectionFailure, DailyRecoveryStore.isConnectionFailure(new SQLException("x", state)));
    }
}
