package ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model;

public record PlayerPerformance(
    String playerId,
    int kills,
    int deaths,
    int assists,
    int combatScore,
    boolean isAfk
) {
    public PlayerPerformance {
        if (playerId == null || playerId.isBlank()) {
            throw new IllegalArgumentException("Player ID must not be blank");
        }
        if (kills < 0 || deaths < 0 || assists < 0 || combatScore < 0) {
            throw new IllegalArgumentException("Performance metrics must be non-negative");
        }
    }
}