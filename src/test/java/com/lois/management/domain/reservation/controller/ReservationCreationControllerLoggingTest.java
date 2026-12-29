package com.lois.management.domain.reservation.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.lois.management.domain.cake.service.CakeMovementService;
import com.lois.management.domain.cake.service.CakeProductionService;
import com.lois.management.domain.cake.service.CakeService;
import com.lois.management.domain.reservation.dto.ReservationCreateReq;
import com.lois.management.domain.reservation.service.ReservationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;

import static org.mockito.Mockito.mock;

class ReservationCreationControllerLoggingTest {
    ReservationService service = mock(ReservationService.class);
    ReservationViewController web = new ReservationViewController(service, mock(CakeMovementService.class), mock(CakeService.class), mock(CakeProductionService.class));
    Logger webLogger = (Logger) LoggerFactory.getLogger(ReservationViewController.class);
    Logger apiLogger = (Logger) LoggerFactory.getLogger(ReservationApiController.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    ReservationCreateReq req = new ReservationCreateReq(3L, "2026-10-16", "15:30", "PRIVATE_CONTACT", true);
    @BeforeEach void attach() { logs.start(); webLogger.addAppender(logs); apiLogger.addAppender(logs); }
    @AfterEach void detach() { webLogger.detachAppender(logs); apiLogger.detachAppender(logs); logs.stop(); }
    String output() { return logs.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a,b) -> a + "\n" + b); }

}
