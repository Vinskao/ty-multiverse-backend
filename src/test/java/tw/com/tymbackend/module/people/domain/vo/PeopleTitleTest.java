package tw.com.tymbackend.module.people.domain.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PeopleTitleTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void writesOnlyCanonicalTitleAndAcceptsLegacyInput() throws Exception {
        var person = mapper.readValue("{\"name\":\"Fixture\",\"knownAs\":\"Legacy\"}", People.class);
        assertThat(person.getTitle()).isEqualTo("Legacy");
        assertThat(mapper.writeValueAsString(person)).doesNotContain("\"knownAs\"");
        for (String json : new String[] {
                "{\"title\":\"Current\",\"knownAs\":\"Legacy\"}",
                "{\"knownAs\":\"Legacy\",\"title\":\"Current\"}" }) {
            assertThat(mapper.readValue(json, People.class).getTitle()).isEqualTo("Current");
        }
    }
}
