package tw.com.tymbackend.module.people.domain.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PeopleTraitTest {
    @Test
    void trait_Should_AcceptBothValuesWithoutExposingThemInResponses() throws Exception {
        var mapper = new ObjectMapper();
        for (String trait : new String[] {"dominant", "submissive"}) {
            var json = mapper.createObjectNode().put("name", "Fixture").put("trait", trait);
            var person = mapper.treeToValue(json, People.class);
            assertThat(person.getTrait()).isEqualTo(trait);
            assertThat(mapper.valueToTree(person).has("trait")).isFalse();
        }
    }
}
