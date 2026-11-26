package ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.rest;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Error;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Inject;
import ua.cdu.edu.fotius.fspm.valorant.analytics.application.MatchApplicationService;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.Match;
import ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model.PlayerPerformance;

@Controller("/api/v1/matches")
public class MatchController {

    private static final Logger log = LoggerFactory.getLogger(MatchController.class);

    private final MatchApplicationService matchService;

    @Inject
    public MatchController(MatchApplicationService matchService) {
        this.matchService = matchService;
    }

    @Serdeable public record MatchSubmissionRequest(String rosterId, String playerId, String mapName, boolean isWin, int roundMargin, int kills, int deaths, int assists, int combatScore, boolean isAfk) {}
    @Serdeable public record MatchSubmissionResponse(String matchId, int deltaRR, String tierStatus) {}
    @Serdeable public record MatchHistoryItemDto(String matchId, String mapName, String result, int deltaRR, String tierStatus) {}
    @Serdeable public record ErrorDto(String code, String message) {}

    @ExecuteOn(TaskExecutors.BLOCKING)
    @Post("/submit")
    public MatchSubmissionResponse submitMatch(@Body MatchSubmissionRequest request,
                                               @Header("Authorization") Optional<String> authHeader) {
        log.info("POST /matches/submit - rosterId={}, playerId={}, map={}",
            request.rosterId(), request.playerId(), request.mapName());

        String token = authHeader
            .filter(h -> !h.isBlank() && h.startsWith("Bearer "))
            .orElseThrow(() -> {
                log.warn("POST /matches/submit - missing or invalid Authorization header, rejecting");
                return new HttpStatusException(HttpStatus.UNAUTHORIZED, "Missing or invalid Bearer token");
            });

        PlayerPerformance performance = new PlayerPerformance(
            request.playerId(),
            request.kills(),
            request.deaths(),
            request.assists(),
            request.combatScore(),
            request.isAfk()
        );

        Match match = matchService.submitMatch(
            request.rosterId(),
            request.mapName(),
            request.isWin(),
            request.roundMargin(),
            performance,
            token
        );

        return new MatchSubmissionResponse(match.getId(), match.getDeltaRR(), match.getTierStatus());
    }

    @Get("/history/{playerId}")
    public HttpResponse<List<MatchHistoryItemDto>> getMatchHistory(String playerId) {
        log.info("GET /matches/history/{}", playerId);
        List<MatchHistoryItemDto> history = matchService.getMatchHistory(playerId).stream()
            .map(item -> new MatchHistoryItemDto(
                item.matchId(),
                item.mapName(),
                item.result(),
                item.deltaRR(),
                item.tierStatus()
            ))
            .toList();
        log.info("GET /matches/history/{} - {} matches found", playerId, history.size());
        return HttpResponse.ok(history);
    }

    @Error(exception = IllegalArgumentException.class)
    public HttpResponse<ErrorDto> handleValidationError(HttpRequest<?> request, IllegalArgumentException ex) {
        log.warn("Domain validation failed: {}", ex.getMessage());
        return HttpResponse.badRequest(new ErrorDto("VALIDATION_ERROR", ex.getMessage()));
    }
}