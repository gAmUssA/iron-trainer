package io.gamov.irontrainer.athlete;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** First REAL entity against the shared schema (V1 = prod pg_dump baseline).
 * Read-mostly subset of columns; Strava token columns intentionally unmapped
 * here — the auth vertical owns those later. */
@Entity
@Table(name = "athlete")
public class Athlete extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)  // FastAPI schema uses serial ids
    public Integer id;

    public String name;

    @Column(name = "readiness_claim_day")
    public java.time.LocalDate readinessClaimDay;

    @Column(name = "strava_athlete_id")
    public Long stravaAthleteId;

    // Sign in with Apple stable user identifier (the token `sub`). Lets an athlete
    // exist without Strava — the Strava-free auth path (bean 3e6w).
    @Column(name = "apple_user_id")
    public String appleUserId;

    public Double ftp;

    @Column(name = "threshold_hr")
    public Integer thresholdHr;

    @Column(name = "max_hr")
    public Integer maxHr;

    @Column(name = "threshold_pace_run")
    public Double thresholdPaceRun;

    @Column(name = "css_swim")
    public Double cssSwim;

    @Column(name = "weekly_hours_target")
    public Double weeklyHoursTarget;

    @Column(name = "manual_weekly_hours")
    public Double manualWeeklyHours;

    // Nutrition profile (shared schema columns; read by the nutrition vertical).
    @Column(name = "body_weight_kg")
    public Double bodyWeightKg;

    @Column(name = "gel_carb_g")
    public Double gelCarbG;

    @Column(name = "sweat_rate_l_h")
    public Double sweatRateLH;

    @Column(name = "gi_tolerance")
    public String giTolerance;

    // Race selection (set by the races vertical: catalog pick or custom race).
    @Column(name = "race_id")
    public Integer raceId;

    @Column(name = "race_name")
    public String raceName;

    @Column(name = "race_date")
    public String raceDate;

    @Column(name = "race_distance")
    public String raceDistance;

    @Column(name = "cutoff_swim_s")
    public Integer cutoffSwimS;

    @Column(name = "cutoff_bike_s")
    public Integer cutoffBikeS;

    @Column(name = "cutoff_finish_s")
    public Integer cutoffFinishS;

    // save_profile bumps this on any threshold change (iOS delta-sync watches it).
    @Column(name = "updated_at")
    public String updatedAt;

    // Strava OAuth tokens. refresh_token presence signals a connection; the sync
    // refreshes the access token when strava_token_expires_at is near.
    @Column(name = "strava_refresh_token")
    public String stravaRefreshToken;

    @Column(name = "strava_access_token")
    public String stravaAccessToken;

    @Column(name = "strava_token_expires_at")
    public Long stravaTokenExpiresAt;

    // WHOOP OAuth (bean 4a6s). Same shape as the Strava trio, but the refresh
    // token is SINGLE-USE and rotates on every refresh — see WhoopTokens for why
    // losing it locks the athlete out rather than merely inconveniencing them.
    @Column(name = "whoop_refresh_token")
    public String whoopRefreshToken;

    @Column(name = "whoop_access_token")
    public String whoopAccessToken;

    @Column(name = "whoop_token_expires_at")
    public Long whoopTokenExpiresAt;

    /** The WHOOP member this connection belongs to. Stamped at connect so that
     * reconnecting to a DIFFERENT member is detectable, instead of silently
     * blending two people's recovery data into one athlete's history. */
    @Column(name = "whoop_user_id")
    public Long whoopUserId;

    /** CSRF state for an in-flight WHOOP OAuth round-trip, consumed by the
     * callback. Stored on the athlete rather than in a cookie so the same flow
     * works from the iOS app, which has no browser cookie jar. */
    @Column(name = "whoop_oauth_state")
    public String whoopOauthState;

    /** Raised when a WHOOP token refresh is rejected, cleared on the next success.
     * Advisory: the refresh token is deliberately NOT wiped, so a transient WHOOP
     * outage heals itself instead of costing the athlete a manual reconnect. */
    @Column(name = "whoop_reconnect_required")
    public Boolean whoopReconnectRequired;
}
