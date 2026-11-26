package ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model;

import java.util.UUID;

public class Match {
    private final String id;
    private final String rosterId;
    private final String mapName;
    private final boolean isWin;
    private final int roundMargin;
    private final PlayerPerformance performance;
    private final int deltaRR;
    private final String tierStatus;

    public Match(String id, String rosterId, String mapName, boolean isWin, int roundMargin,
                 PlayerPerformance performance, int deltaRR, String tierStatus) {
        validateInputs(rosterId, mapName, roundMargin, performance);
        this.id = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id;
        this.rosterId = rosterId;
        this.mapName = mapName;
        this.isWin = isWin;
        this.roundMargin = roundMargin;
        this.performance = performance;
        this.deltaRR = deltaRR;
        this.tierStatus = tierStatus;
    }

    public static void validateInputs(String rosterId, String mapName, int roundMargin, PlayerPerformance performance) {
        if (rosterId == null || rosterId.isBlank()) {
            throw new IllegalArgumentException("Roster ID must not be blank");
        }
        if (mapName == null || mapName.isBlank()) {
            throw new IllegalArgumentException("Map name must not be blank");
        }
        if (roundMargin < 1 || roundMargin > 13) {
            throw new IllegalArgumentException("Round margin must be between 1 and 13");
        }
        if (performance == null) {
            throw new IllegalArgumentException("Player performance must not be null");
        }
    }

    public String getId() { return id; }
    public String getRosterId() { return rosterId; }
    public String getMapName() { return mapName; }
    public boolean isWin() { return isWin; }
    public String getResultLabel() { return isWin ? "WIN" : "LOSS"; }
    public int getRoundMargin() { return roundMargin; }
    public PlayerPerformance getPerformance() { return performance; }
    public int getDeltaRR() { return deltaRR; }
    public String getTierStatus() { return tierStatus; }
}