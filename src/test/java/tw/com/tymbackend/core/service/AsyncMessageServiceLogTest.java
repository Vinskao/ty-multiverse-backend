package tw.com.tymbackend.core.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tw.com.tymbackend.module.people.domain.vo.People;

/** Saving a character must not write the whole record, with its email, into the log. Invented data. */
class AsyncMessageServiceLogTest {

    @Test
    void savingACharacterLogsItsNameOnly() {
        AsyncMessageService service = new AsyncMessageService();
        ReflectionTestUtils.setField(service, "rabbitTemplate", mock(RabbitTemplate.class));
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper().registerModule(new JavaTimeModule()));
        People person = new People();
        person.setName("Somebody");
        person.setEmail("somebody@example.test");
        Logger logger = (Logger) LoggerFactory.getLogger(AsyncMessageService.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            service.sendPeopleInsertRequest(person);
            service.sendPeopleUpdateRequest(person);
        } finally {
            logger.detachAppender(lines);
        }
        String log = lines.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", String::concat);
        assertTrue(log.contains("Somebody"), log);
        assertFalse(log.contains("somebody@example.test"), "the email is in the log");
    }
}
