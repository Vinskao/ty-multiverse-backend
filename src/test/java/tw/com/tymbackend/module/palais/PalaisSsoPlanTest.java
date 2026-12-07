package tw.com.tymbackend.module.palais;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PalaisSsoPlanTest {
    private static PalaisSsoPlan.Person person(String name, String original, String email) {
        return new PalaisSsoPlan.Person(name, original, email);
    }

    @Test
    void createsOnlyPeopleWithANewValidEmailAndFillsInNames() {
        var plan = PalaisSsoPlan.of(List.of(
                person("Xica", "Xica Yuropha", "Xica@Example.com"),
                person("Kyu", "冬次 仇", "kyu@example.com"),
                person("Twin", "Twin", "kyu@example.com"),
                person("NoMail", "No Mail", " "),
                person("Bad", "Bad", "nope"),
                person("Sorane", "森築 空音", "sorane@example.com")),
                List.of(new PalaisSsoPlan.Account("1", "sorane@example.com", "SORANE@example.com", "Sorane", "Morichiku")));

        assertEquals(List.of(
                new PalaisSsoPlan.Entry(null, "xica@example.com", "Xica", "Yuropha"),
                new PalaisSsoPlan.Entry(null, "kyu@example.com", "仇", "冬次")), plan.create());
        assertEquals(List.of(), plan.rename());
        assertEquals(1, plan.existing());
    }

    @Test
    void fillsNamesOnlyOnAccountsThatHaveNeither() {
        var plan = PalaisSsoPlan.of(List.of(
                person("Aela", "Aela", "aela@example.com"),
                person("Kyu", "冬次 仇", "kyu@example.com")),
                List.of(new PalaisSsoPlan.Account("7", "aela@example.com", "aela@example.com", null, ""),
                        new PalaisSsoPlan.Account("8", "kyu@example.com", null, "Own", null)));

        assertEquals(List.of(new PalaisSsoPlan.Entry("7", "aela@example.com", "Aela", "")), plan.rename());
        assertEquals(List.of(), plan.create());
        assertEquals(2, plan.existing());
    }
}
