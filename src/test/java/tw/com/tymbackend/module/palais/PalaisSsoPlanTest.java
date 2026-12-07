package tw.com.tymbackend.module.palais;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PalaisSsoPlanTest {
    @Test
    void splitsUnspacedChineseNamesAndRepairsThePreviousBackfill() {
        var plan = PalaisSsoPlan.of(List.of(
                new PalaisSsoPlan.Person("A", "王琳瑩", "a@example.com", "琳瑩", "王"),
                new PalaisSsoPlan.Person("B", "陳怡伶", "b@example.com", "怡伶", "陳"),
                new PalaisSsoPlan.Person("C", "李小明", "c@example.com", "小明", "李"),
                person("D", "佐藤花子", "d@example.com")),
                List.of(
                        new PalaisSsoPlan.Account("1", "a@example.com", null, "王琳瑩", null),
                        new PalaisSsoPlan.Account("3", "c@example.com", null, "Custom", null),
                        new PalaisSsoPlan.Account("4", "d@example.com", null, "佐藤花子", null)));

        assertEquals(List.of(new PalaisSsoPlan.Entry("1", "a@example.com", "琳瑩", "王")), plan.rename());
        assertEquals(List.of(new PalaisSsoPlan.Entry(null, "b@example.com", "怡伶", "陳")), plan.create());
    }

    private static PalaisSsoPlan.Person person(String name, String original, String email) {
        return new PalaisSsoPlan.Person(name, original, email, null, null);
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
