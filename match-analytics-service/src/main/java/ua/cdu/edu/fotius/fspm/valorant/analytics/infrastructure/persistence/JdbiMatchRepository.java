package ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.persistence;

import java.util.List;
import java.util.UUID;

import org.jdbi.v3.core.Jdbi;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchHistoryItem;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerPerformance;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;

@Singleton
public class JdbiMatchRepository implements MatchRepository {

    private final Jdbi jdbi;

    @Inject
    public JdbiMatchRepository(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Override
    public void save(Match match) {
        PlayerPerformance perf = match.getPerformance();
        jdbi.useTransaction(handle -> {
            handle.createUpdate("INSERT INTO matches (id, roster_id, map_name, result, round_margin) VALUES (:id, :rid, :map, :res, :margin)")
                .bind("id", match.getId())
                .bind("rid", match.getRosterId())
                .bind("map", match.getMapName())
                .bind("res", match.getResultLabel())
                .bind("margin", match.getRoundMargin())
                .execute();

            handle.createUpdate("INSERT INTO match_players (id, match_id, player_id, kills, deaths, assists, combat_score, delta_rr, tier_status) " +
                                "VALUES (:id, :mid, :pid, :k, :d, :a, :score, :rr, :tier)")
                .bind("id", UUID.randomUUID().toString())
                .bind("mid", match.getId())
                .bind("pid", perf.playerId())
                .bind("k", perf.kills())
                .bind("d", perf.deaths())
                .bind("a", perf.assists())
                .bind("score", perf.combatScore())
                .bind("rr", match.getDeltaRR())
                .bind("tier", match.getTierStatus())
                .execute();
        });
    }

    @Override
    public List<MatchHistoryItem> findHistoryByPlayerId(String playerId) {
        return jdbi.withHandle(handle ->
            handle.createQuery("SELECT m.id, m.map_name, m.result, mp.delta_rr, mp.tier_status " +
                               "FROM matches m JOIN match_players mp ON m.id = mp.match_id " +
                               "WHERE mp.player_id = :pid ORDER BY m.played_at DESC")
                .bind("pid", playerId)
                .map((rs, ctx) -> new MatchHistoryItem(
                    rs.getString("id"),
                    rs.getString("map_name"),
                    rs.getString("result"),
                    rs.getInt("delta_rr"),
                    rs.getString("tier_status")
                ))
                .list()
        );
    }
}