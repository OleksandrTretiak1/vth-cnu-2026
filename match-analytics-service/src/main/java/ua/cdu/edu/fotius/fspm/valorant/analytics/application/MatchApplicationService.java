package ua.cdu.edu.fotius.fspm.valorant.analytics.application;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.exceptions.HttpStatusException;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchHistoryItem;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerPerformance;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RankCalculatorClient;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RosterServiceClient;

@Singleton
public class MatchApplicationService {

    private static final Logger log = LoggerFactory.getLogger(MatchApplicationService.class);

    private final MatchRepository matchRepository;
    private final RankCalculatorClient rankClient;
    private final RosterServiceClient rosterClient;

    @Inject
    public MatchApplicationService(MatchRepository matchRepository,
                                   RankCalculatorClient rankClient,
                                   RosterServiceClient rosterClient) {
        this.matchRepository = matchRepository;
        this.rankClient = rankClient;
        this.rosterClient = rosterClient;
    }

    public Match submitMatch(String rosterId, String mapName, boolean isWin, int roundMargin,
                             PlayerPerformance performance, String token) {
        Match.validateInputs(rosterId, mapName, roundMargin, performance);

        verifyRosterIsLocked(rosterId, token);

        var rankRes = rankClient.calculateRating(new RankCalculatorClient.RankCalculationRequest(
            isWin, roundMargin, performance.kills(),
            performance.deaths(), performance.assists(), performance.combatScore(), performance.isAfk()
        ));
        log.info("Rank calculated: deltaRR={}, tierStatus={}", rankRes.deltaRR(), rankRes.tierStatus());

        archiveRoster(rosterId, token);

        Match match;
        try {
            match = new Match(
                UUID.randomUUID().toString(),
                rosterId,
                mapName,
                isWin,
                roundMargin,
                performance,
                rankRes.deltaRR(),
                rankRes.tierStatus()
            );
            matchRepository.save(match);
        } catch (Exception e) {
            compensateUnarchive(rosterId, token);
            throw new HttpStatusException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Failed to persist match: " + e.getMessage()
            );
        }

        log.info("Match recorded: matchId={}", match.getId());
        return match;
    }

    public List<MatchHistoryItem> getMatchHistory(String playerId) {
        return matchRepository.findHistoryByPlayerId(playerId);
    }

    private void verifyRosterIsLocked(String rosterId, String token) {
        try {
            var roster = rosterClient.getRoster(rosterId, token);
            if ("ARCHIVED".equals(roster.status())) {
                log.warn("Roster {} is ARCHIVED (already submitted), rejecting", rosterId);
                throw new HttpStatusException(
                    HttpStatus.CONFLICT,
                    "Match already submitted for roster " + rosterId
                );
            }
            if (!"LOCKED".equals(roster.status())) {
                log.warn("Roster {} is {} (not LOCKED), rejecting", rosterId, roster.status());
                throw new HttpStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Roster must be LOCKED before match submission (current status: " + roster.status() + ")"
                );
            }
        } catch (HttpStatusException e) {
            throw e;
        } catch (HttpClientResponseException e) {
            if (e.getStatus().getCode() == 404) {
                throw new HttpStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Roster not found for roster " + rosterId
                );
            }
            throw new HttpStatusException(
                HttpStatus.BAD_REQUEST,
                "Could not verify roster status for roster " + rosterId + ": " + e.getMessage()
            );
        } catch (Exception e) {
            throw new HttpStatusException(
                HttpStatus.BAD_REQUEST,
                "Could not verify roster status for roster " + rosterId + ": " + e.getMessage()
            );
        }
    }

    private void archiveRoster(String rosterId, String token) {
        try {
            rosterClient.archiveRoster(rosterId, token);
            log.info("Roster {} archived", rosterId);
        } catch (HttpClientResponseException e) {
            if (e.getStatus().getCode() == 409) {
                log.warn("Roster {} already archived (409), client inconsistent", rosterId);
                throw new HttpStatusException(
                    HttpStatus.CONFLICT,
                    "Match already submitted for roster " + rosterId
                );
            }
            log.warn("Failed to archive roster {}: {}", rosterId, e.getMessage());
            throw new HttpStatusException(
                HttpStatus.BAD_REQUEST,
                "Failed to archive roster " + rosterId + ": " + e.getMessage()
            );
        } catch (Exception e) {
            log.warn("Failed to archive roster {}: {}", rosterId, e.getMessage());
            throw new HttpStatusException(
                HttpStatus.BAD_REQUEST,
                "Failed to archive roster " + rosterId + ": " + e.getMessage()
            );
        }
    }

    private void compensateUnarchive(String rosterId, String token) {
        try {
            rosterClient.unarchiveRoster(rosterId, token);
            log.info("Compensated: roster {} unarchived", rosterId);
        } catch (Exception ignored) {
            log.warn("Compensation failed for roster {}: {}", rosterId, ignored.getMessage());
        }
    }
}