package ua.cdu.edu.fotius.fspm.valorant.analytics.application;

import io.micronaut.http.HttpStatus;
import io.micronaut.http.exceptions.HttpStatusException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchHistoryItem;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerPerformance;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.repository.MatchRepository;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RankCalculatorClient;
import ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.client.RosterServiceClient;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests of the application service. Ports/clients are replaced with hand-written
 * in-memory fakes (no Micronaut context, no DB, no Mockito needed).
 */
@DisplayName("Unit Tests: MatchApplicationService (use case orchestration)")
class MatchApplicationServiceTest {

    private static final String TOKEN = "Bearer t";

    private final List<String> rosterCalls = new ArrayList<>();
    private final List<Match> saved = new ArrayList<>();
    private String rosterStatus;
    private boolean failSave;
    private boolean rankCalled;
    private MatchApplicationService service;

    @BeforeEach
    void setUp() {
        rosterCalls.clear();
        saved.clear();
        rosterStatus = "LOCKED";
        failSave = false;
        rankCalled = false;

        MatchRepository repo = new MatchRepository() {
            @Override public void save(Match match) {
                if (failSave) throw new RuntimeException("db down");
                saved.add(match);
            }
            @Override public List<MatchHistoryItem> findHistoryByPlayerId(String playerId) {
                return List.of(new MatchHistoryItem("m-1", "Ascent", "WIN", 20, "SAME"));
            }
        };
        RankCalculatorClient rank = request -> {
            rankCalled = true;
            return new RankCalculatorClient.RankCalculationResponse(25, "PROMOTED");
        };
        RosterServiceClient roster = new RosterServiceClient() {
            @Override public RosterResponse getRoster(String id, String auth) {
                return new RosterResponse(id, "p-001", "Ascent", rosterStatus, null, null);
            }
            @Override public void archiveRoster(String id, String auth) { rosterCalls.add("archive:" + id); }
            @Override public void unarchiveRoster(String id, String auth) { rosterCalls.add("unarchive:" + id); }
        };
        service = new MatchApplicationService(repo, rank, roster);
    }

    private static PlayerPerformance perf() {
        return new PlayerPerformance("p-001", 22, 12, 5, 310, false);
    }

    @Test
    @DisplayName("GIVEN LOCKED roster WHEN submitMatch THEN rank calculated, roster archived, match saved")
    void shouldSubmitMatchSuccessfully() {
        Match m = service.submitMatch("r-101", "Ascent", true, 5, perf(), TOKEN);

        assertTrue(rankCalled);
        assertEquals(List.of("archive:r-101"), rosterCalls);
        assertEquals(1, saved.size());
        assertSame(m, saved.get(0));
        assertEquals(25, m.getDeltaRR());
        assertEquals("PROMOTED", m.getTierStatus());
        assertEquals("WIN", m.getResultLabel());
        assertNotNull(m.getId());
    }

    @Test
    @DisplayName("GIVEN DRAFT roster WHEN submitMatch THEN 400 BAD_REQUEST and nothing is archived or saved")
    void shouldRejectNonLockedRoster() {
        rosterStatus = "DRAFT";

        var ex = assertThrows(HttpStatusException.class,
            () -> service.submitMatch("r-101", "Ascent", true, 5, perf(), TOKEN));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertFalse(rankCalled);
        assertTrue(rosterCalls.isEmpty());
        assertTrue(saved.isEmpty());
    }

    @Test
    @DisplayName("GIVEN ARCHIVED roster WHEN submitMatch THEN 409 CONFLICT and nothing is saved")
    void shouldRejectArchivedRoster() {
        rosterStatus = "ARCHIVED";

        var ex = assertThrows(HttpStatusException.class,
            () -> service.submitMatch("r-101", "Ascent", true, 5, perf(), TOKEN));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertTrue(rosterCalls.isEmpty());
        assertTrue(saved.isEmpty());
    }

    @Test
    @DisplayName("GIVEN repository fails WHEN submitMatch THEN compensating unarchiveRoster is called and 500 is thrown")
    void shouldCompensateWhenSaveFails() {
        failSave = true;

        var ex = assertThrows(HttpStatusException.class,
            () -> service.submitMatch("r-101", "Ascent", true, 5, perf(), TOKEN));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.getStatus());
        assertEquals(List.of("archive:r-101", "unarchive:r-101"), rosterCalls);
        assertTrue(saved.isEmpty());
    }

    @Test
    @DisplayName("GIVEN invalid input WHEN submitMatch THEN domain validation fails before any remote call")
    void shouldValidateBeforeRemoteCalls() {
        assertThrows(IllegalArgumentException.class,
            () -> service.submitMatch("r-101", "Ascent", true, 99, perf(), TOKEN));
        assertFalse(rankCalled);
        assertTrue(rosterCalls.isEmpty());
    }

    @Test
    @DisplayName("GIVEN a playerId WHEN getMatchHistory THEN delegates to repository")
    void shouldReturnHistoryFromRepository() {
        var history = service.getMatchHistory("p-001");
        assertEquals(1, history.size());
        assertEquals("m-1", history.get(0).matchId());
    }
}
