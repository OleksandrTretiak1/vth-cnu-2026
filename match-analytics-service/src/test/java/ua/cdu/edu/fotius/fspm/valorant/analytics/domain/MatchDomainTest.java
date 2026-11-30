package ua.cdu.edu.fotius.fspm.valorant.analytics.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.MatchHistoryItem;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerPerformance;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Pure Domain Unit Tests: PlayerPerformance Value Object & Match Aggregate")
class MatchDomainTest {

    private static PlayerPerformance perf() {
        return new PlayerPerformance("p-001", 22, 12, 5, 310, false);
    }

    private static Match match(String id) {
        return new Match(id, "r-101", "Ascent", true, 5, perf(), 25, "PROMOTED");
    }

    // ---------- PlayerPerformance ----------

    @Test
    @DisplayName("GIVEN valid stats WHEN PlayerPerformance is created THEN all fields are stored")
    void shouldCreatePlayerPerformance() {
        var p = new PlayerPerformance("p-001", 22, 12, 5, 310, true);
        assertEquals("p-001", p.playerId());
        assertEquals(22, p.kills());
        assertEquals(12, p.deaths());
        assertEquals(5, p.assists());
        assertEquals(310, p.combatScore());
        assertTrue(p.isAfk());
    }

    @Test
    @DisplayName("GIVEN zero stats WHEN PlayerPerformance is created THEN it is accepted (boundary)")
    void shouldAcceptZeroStats() {
        assertDoesNotThrow(() -> new PlayerPerformance("p-001", 0, 0, 0, 0, false));
    }

    @Test
    @DisplayName("GIVEN null or blank playerId WHEN PlayerPerformance is created THEN throws IllegalArgumentException")
    void shouldRejectBlankPlayerId() {
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance(null, 1, 1, 1, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("", 1, 1, 1, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("   ", 1, 1, 1, 1, false));
    }

    @Test
    @DisplayName("GIVEN a negative metric WHEN PlayerPerformance is created THEN throws IllegalArgumentException")
    void shouldRejectNegativeMetrics() {
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("p-001", -1, 0, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("p-001", 0, -1, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("p-001", 0, 0, -1, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new PlayerPerformance("p-001", 0, 0, 0, -1, false));
    }

    @Test
    @DisplayName("GIVEN two identical PlayerPerformance WHEN compared THEN are equal by value")
    void shouldComparePerformanceByValue() {
        assertEquals(perf(), perf());
        assertEquals(perf().hashCode(), perf().hashCode());
    }

    // ---------- Match: creation, id, labels ----------

    @Test
    @DisplayName("GIVEN valid data WHEN Match is created THEN all getters return the given values")
    void shouldCreateMatch() {
        Match m = match("m-1");
        assertEquals("m-1", m.getId());
        assertEquals("r-101", m.getRosterId());
        assertEquals("Ascent", m.getMapName());
        assertTrue(m.isWin());
        assertEquals(5, m.getRoundMargin());
        assertEquals(perf(), m.getPerformance());
        assertEquals(25, m.getDeltaRR());
        assertEquals("PROMOTED", m.getTierStatus());
    }

    @Test
    @DisplayName("GIVEN null or blank id WHEN Match is created THEN a UUID is generated")
    void shouldGenerateIdWhenMissing() {
        Match fromNull = match(null);
        Match fromBlank = match("  ");
        assertDoesNotThrow(() -> java.util.UUID.fromString(fromNull.getId()));
        assertDoesNotThrow(() -> java.util.UUID.fromString(fromBlank.getId()));
        assertNotEquals(fromNull.getId(), fromBlank.getId());
    }

    @Test
    @DisplayName("GIVEN a provided id WHEN Match is created THEN the id is preserved")
    void shouldKeepProvidedId() {
        assertEquals("custom-id", match("custom-id").getId());
    }

    @Test
    @DisplayName("GIVEN isWin flag WHEN getResultLabel is called THEN returns WIN or LOSS")
    void shouldComputeResultLabel() {
        Match win = new Match("1", "r-1", "Bind", true, 3, perf(), 20, "SAME");
        Match loss = new Match("2", "r-1", "Bind", false, 3, perf(), -15, "SAME");
        assertEquals("WIN", win.getResultLabel());
        assertEquals("LOSS", loss.getResultLabel());
        assertFalse(loss.isWin());
    }

    // ---------- Match: invariants ----------

    @Test
    @DisplayName("GIVEN null or blank rosterId WHEN Match is created THEN throws IllegalArgumentException")
    void shouldRejectBlankRosterId() {
        for (String bad : new String[] {null, "", "  "}) {
            var ex = assertThrows(IllegalArgumentException.class,
                () -> new Match("1", bad, "Ascent", true, 5, perf(), 0, "SAME"));
            assertEquals("Roster ID must not be blank", ex.getMessage());
        }
    }

    @Test
    @DisplayName("GIVEN null or blank mapName WHEN Match is created THEN throws IllegalArgumentException")
    void shouldRejectBlankMapName() {
        for (String bad : new String[] {null, "", "  "}) {
            var ex = assertThrows(IllegalArgumentException.class,
                () -> new Match("1", "r-1", bad, true, 5, perf(), 0, "SAME"));
            assertEquals("Map name must not be blank", ex.getMessage());
        }
    }

    @Test
    @DisplayName("GIVEN roundMargin outside 1..13 WHEN Match is created THEN throws IllegalArgumentException")
    void shouldRejectRoundMarginOutOfRange() {
        for (int bad : new int[] {Integer.MIN_VALUE, -1, 0, 14, 100}) {
            var ex = assertThrows(IllegalArgumentException.class,
                () -> new Match("1", "r-1", "Ascent", true, bad, perf(), 0, "SAME"));
            assertEquals("Round margin must be between 1 and 13", ex.getMessage());
        }
    }

    @Test
    @DisplayName("GIVEN roundMargin 1 and 13 WHEN Match is created THEN boundaries are accepted")
    void shouldAcceptRoundMarginBoundaries() {
        assertDoesNotThrow(() -> new Match("1", "r-1", "Ascent", true, 1, perf(), 0, "SAME"));
        assertDoesNotThrow(() -> new Match("1", "r-1", "Ascent", true, 13, perf(), 0, "SAME"));
    }

    @Test
    @DisplayName("GIVEN null performance WHEN Match is created THEN throws IllegalArgumentException")
    void shouldRejectNullPerformance() {
        var ex = assertThrows(IllegalArgumentException.class,
            () -> new Match("1", "r-1", "Ascent", true, 5, null, 0, "SAME"));
        assertEquals("Player performance must not be null", ex.getMessage());
    }

    @Test
    @DisplayName("GIVEN static validateInputs WHEN data is valid THEN does not throw; WHEN invalid THEN throws")
    void shouldValidateInputsStatically() {
        assertDoesNotThrow(() -> Match.validateInputs("r-1", "Ascent", 5, perf()));
        assertThrows(IllegalArgumentException.class, () -> Match.validateInputs(null, "Ascent", 5, perf()));
        assertThrows(IllegalArgumentException.class, () -> Match.validateInputs("r-1", null, 5, perf()));
        assertThrows(IllegalArgumentException.class, () -> Match.validateInputs("r-1", "Ascent", 0, perf()));
        assertThrows(IllegalArgumentException.class, () -> Match.validateInputs("r-1", "Ascent", 5, null));
    }

    // ---------- MatchHistoryItem ----------

    @Test
    @DisplayName("GIVEN two identical MatchHistoryItem WHEN compared THEN are equal by value")
    void shouldCompareHistoryItemsByValue() {
        var a = new MatchHistoryItem("m-1", "Ascent", "WIN", 25, "PROMOTED");
        var b = new MatchHistoryItem("m-1", "Ascent", "WIN", 25, "PROMOTED");
        assertEquals(a, b);
        assertEquals("WIN", a.result());
        assertEquals(25, a.deltaRR());
    }
}
