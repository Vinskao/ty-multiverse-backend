package tw.com.tymbackend.module.palais;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which sign-in accounts to add for people who have an email. The realm uses the email as the username, so a person
 * without one cannot have an account. Explicit name fields can also repair a legacy unsplit name.
 */
record PalaisSsoPlan(List<Entry> create, List<Entry> rename, int existing) {
    record Person(String name, String nameOriginal, String email, String firstName, String lastName) { }
    record Account(String id, String username, String email, String firstName, String lastName) { }
    /** id is null for an account that does not exist yet. */
    record Entry(String id, String email, String firstName, String lastName) { }

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]");

    static PalaisSsoPlan of(List<Person> people, List<Account> accounts) {
        var byAddress = new HashMap<String, Account>();
        for (Account account : accounts) {
            byAddress.put(lower(account.username()), account);
            byAddress.put(lower(account.email()), account);
        }
        byAddress.remove("");
        var create = new ArrayList<Entry>();
        var rename = new ArrayList<Entry>();
        var seen = new LinkedHashSet<String>();
        int existing = 0;
        for (Person person : people) {
            String email = lower(person.email());
            if (!EMAIL.matcher(email).matches() || !seen.add(email)) {
                continue;
            }
            String[] names = names(person);
            Account account = byAddress.get(email);
            if (account == null) {
                create.add(new Entry(null, email, names[0], names[1]));
                continue;
            }
            existing++;
            if (blank(account.lastName()) && (blank(account.firstName()) || legacyUnsplit(person, account))) {
                rename.add(new Entry(account.id(), email, names[0], names[1]));
            }
        }
        return new PalaisSsoPlan(create, rename, existing);
    }

    /** {firstName, lastName}. Chinese and Japanese names are written family name first, Latin ones given name first. */
    private static String[] names(Person person) {
        if (!blank(person.firstName()) || !blank(person.lastName())) {
            return new String[] { clean(person.firstName()), clean(person.lastName()) };
        }
        String full = blank(person.nameOriginal()) ? person.name().strip() : person.nameOriginal().strip();
        String[] parts = full.split("[\\s\\u3000]+", 2);
        if (parts.length == 1) {
            return new String[] { parts[0], "" };
        }
        return CJK.matcher(full).find() ? new String[] { parts[1], parts[0] } : parts;
    }

    private static boolean legacyUnsplit(Person person, Account account) {
        String original = clean(person.nameOriginal());
        return !blank(person.firstName()) && !blank(person.lastName())
                && original.equals(clean(account.firstName()))
                && original.equals(person.lastName().strip() + person.firstName().strip());
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String lower(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }
}
