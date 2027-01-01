package dev.recallforge.simulator.controller;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import dev.recallforge.simulator.config.SimulationExecutionProperties;
import dev.recallforge.simulator.dto.MultiDayPopulationRequest;
import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.engine.MultiDaySimulationEngine;
import dev.recallforge.simulator.engine.PopulationSimulationEngine;
import dev.recallforge.simulator.service.PopulationExecutionGuard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PopulationSimulationControllerTest {

    private PopulationSimulationEngine engine;

    private MultiDaySimulationEngine multiDayEngine;

    private PopulationExecutionGuard guard;

    private PopulationSimulationController controller;

    @BeforeEach
    void setUp() {

        engine = mock(PopulationSimulationEngine.class);

        multiDayEngine = mock(MultiDaySimulationEngine.class);

        guard = new PopulationExecutionGuard();

        controller = new PopulationSimulationController(
            engine,
            multiDayEngine,
            guard,
            new SimulationExecutionProperties(20)
        );
    }

    private PopulationRequest createRequest() {

        return new PopulationRequest(
            10,
            1000,
            List.of("Java"),
            1,
            null
        );
    }

    @Test
    void shouldExecutePopulationSimulation() {

        var request = createRequest();

        var expected =
            mock(PopulationSimulationResult.class);

        when(engine.run(request))
            .thenReturn(expected);

        var result = controller.run(request);

        assertSame(expected, result);

        verify(engine).run(request);

        assertFalse(guard.isRunning());
    }

    @Test
    void shouldRejectOverlappingSimulation() {

        guard.tryStart();

        var exception = assertThrows(
            ResponseStatusException.class,
            () -> controller.run(createRequest())
        );

        assertEquals(
            HttpStatus.CONFLICT,
            exception.getStatusCode()
        );

        verifyNoInteractions(engine);

        assertTrue(guard.isRunning());
    }

    @Test
    void shouldReleaseGuardAfterFailure() {

        var request = createRequest();

        when(engine.run(request))
            .thenThrow(new IllegalStateException(
                "Simulation failed"
            ));

        assertThrows(
            IllegalStateException.class,
            () -> controller.run(request)
        );

        assertFalse(guard.isRunning());
    }

    @Test
    void shouldReportExecutionStatus() {

        assertEquals(
            false,
            controller.status().get("running")
        );

        guard.tryStart();

        assertEquals(
            true,
            controller.status().get("running")
        );

        guard.finish();

        assertEquals(
            false,
            controller.status().get("running")
        );
    }

    @Test
    void shouldAcceptTheMaximumConcurrency() {

        var request = withConcurrency(20);

        controller.run(request);

        verify(engine).run(request);
    }

    @Test
    void shouldRejectConcurrencyAboveTheMaximum() {

        var request = withConcurrency(21);

        var exception = assertThrows(
            ResponseStatusException.class,
            () -> controller.run(request)
        );

        var multiDayException = assertThrows(
            ResponseStatusException.class,
            () -> controller.runMultiDay(
                new MultiDayPopulationRequest(1, request, null))
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(
            HttpStatus.BAD_REQUEST, multiDayException.getStatusCode());

        verifyNoInteractions(engine, multiDayEngine);

        assertFalse(guard.isRunning());
    }

    private PopulationRequest withConcurrency(int concurrency) {

        return new PopulationRequest(
            1, 1, List.of("Java"), 1, null, concurrency, null);
    }
}
