package ua.cdu.edu.fotius.fspm.valorant.analytics.infrastructure.rest;

import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Inject;
import org.jdbi.v3.core.Jdbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Controller("/api/v1")
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);
    private static final String SERVICE_NAME = "match-analytics-service";

    private final Jdbi jdbi;

    @Inject
    public HealthController(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Serdeable
    public record HealthResponse(String status, String service, String database) {}

    @ExecuteOn(TaskExecutors.BLOCKING)
    @Get("/health")
    public HttpResponse<HealthResponse> health() {
        try {
            jdbi.withHandle(handle -> handle.createQuery("SELECT 1").mapTo(Integer.class).one());
            return HttpResponse.ok(new HealthResponse("UP", SERVICE_NAME, "UP"));
        } catch (Exception e) {
            log.warn("Database health check failed for {}: {}", SERVICE_NAME, e.getMessage());
            return HttpResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new HealthResponse("DOWN", SERVICE_NAME, "DOWN"));
        }
    }
}
