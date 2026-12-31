package io.gamov.irontrainer.strava;

import io.gamov.irontrainer.activity.SessionHalves.Sample;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Collects the timed readings of one GPX or TCX file, one trackpoint at a time.
 * A trackpoint without a readable time is left out. */
final class SampleReader {

    private static final double EARTH_RADIUS_M = 6_371_000;

    private final List<Sample> samples = new ArrayList<>();
    private Double seconds;
    private Double hr;
    private Double watts;
    private Double metres;
    private Double lat;
    private Double lon;
    private double[] lastPosition;
    private double travelled;
    private boolean gps;

    void time(String text) {
        String s = text.strip();
        try {
            seconds = epoch(OffsetDateTime.parse(s));
        } catch (DateTimeException noOffset) {
            try {
                // Still usable: only the time between readings matters.
                seconds = epoch(LocalDateTime.parse(s).atOffset(ZoneOffset.UTC));
            } catch (DateTimeException unreadable) {
                seconds = null;
            }
        }
    }

    private static double epoch(OffsetDateTime t) {
        return t.toEpochSecond() + t.getNano() / 1e9;
    }

    void hr(Double v) {
        hr = v;
    }

    void watts(Double v) {
        watts = v;
    }

    void metres(Double v) {
        metres = v;
    }

    /** Starts a trackpoint; anything read before it, such as the file's own time, is dropped. */
    void startPoint() {
        seconds = hr = watts = metres = lat = lon = null;
    }

    void latitude(Double v) {
        lat = v;
        gps |= v != null;
    }

    void longitude(Double v) {
        lon = v;
    }

    void endPoint() {
        if (seconds != null) {
            if (metres == null && lat != null && lon != null) {
                if (lastPosition != null) {
                    travelled += distance(lastPosition[0], lastPosition[1], lat, lon);
                }
                lastPosition = new double[] {lat, lon};
                metres = travelled;
            }
            samples.add(new Sample(seconds, hr, watts, metres));
        }
    }

    List<Sample> samples() {
        return samples;
    }

    /** Whether any trackpoint had a position. */
    boolean gps() {
        return gps;
    }

    /** Haversine. */
    private static double distance(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1) / 2;
        double dLon = Math.toRadians(lon2 - lon1) / 2;
        double h = Math.pow(Math.sin(dLat), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLon), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
