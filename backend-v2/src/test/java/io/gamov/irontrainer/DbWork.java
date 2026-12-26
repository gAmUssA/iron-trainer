package io.gamov.irontrainer;

import io.gamov.irontrainer.athlete.Athlete;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

/** Database work one action caused: SQL statements sent and transactions ended.
 * Each statement and each transaction end is one round trip to the database. */
public record DbWork(long statements, long transactions) {

    public long roundTrips() {
        return statements + transactions;
    }

    public static DbWork of(Runnable action) {
        Statistics stats = Athlete.getEntityManager().getEntityManagerFactory()
                .unwrap(SessionFactory.class).getStatistics();
        boolean before = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            action.run();
            return new DbWork(stats.getPrepareStatementCount(), stats.getTransactionCount());
        } finally {
            stats.setStatisticsEnabled(before);
        }
    }
}
