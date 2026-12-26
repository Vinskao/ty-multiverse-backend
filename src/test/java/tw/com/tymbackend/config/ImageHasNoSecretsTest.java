package tw.com.tymbackend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The jar goes into a downloadable image. Whatever the build packed (target/classes, after Maven filled it in)
 * may name a password or token, but never hold its value: the value comes from the cluster when the pod starts.
 */
class ImageHasNoSecretsTest {

    private static final Pattern SECRET_LINE = Pattern.compile(
            "^\\s*([\\w.\\-]*(?:password|passwd|secret|token|api[-_]?key)[\\w.\\-]*)\\s*[=:]\\s*(\\S.*)$",
            Pattern.CASE_INSENSITIVE);
    /** An empty value, a variable whose fallback is empty or another variable, or a name Maven left unfilled. */
    private static final Pattern FROM_OUTSIDE = Pattern.compile("@[\\w.\\-]+@|(\\$\\{[\\w.\\-]+(:(\\$\\{[\\w.\\-]+:?\\})?)?\\})?");

    @Test
    void packedSettingsNameSecretsButNeverHoldThem() throws IOException {
        List<String> held = new ArrayList<>();
        try (var files = Files.walk(Path.of("target/classes"))) {
            for (Path file : files.filter(f -> f.toString().matches(".*\\.(properties|ya?ml)")).toList()) {
                for (String line : Files.readAllLines(file)) {
                    if (line.strip().startsWith("#")) {
                        continue;
                    }
                    Matcher found = SECRET_LINE.matcher(line);
                    if (found.matches() && !FROM_OUTSIDE.matcher(value(found.group(2))).matches()) {
                        held.add(file.getFileName() + ": " + found.group(1)); // never print the value
                    }
                }
            }
        }
        assertEquals(List.of(), held);
    }

    @Test
    void theBuildDoesNotWriteSettingsIntoTheSources() throws IOException {
        String pipeline = Files.readString(Path.of("Jenkinsfile"));
        String build = pipeline.substring(0, pipeline.indexOf("stage('Deploy to Kubernetes')"));
        assertFalse(build.contains("cat > src/main/resources"));
        assertFalse(build.matches("(?s).*credentialsId: '[A-Z_]*(PASSWORD|SECRET|INGEST_TOKEN)'.*"));
        assertFalse(build.contains("--build-arg GITHUB_TOKEN"));
    }

    private static String value(String raw) {
        String text = raw.replaceFirst("\\s+#.*$", "").strip();
        return text.replaceAll("^['\"]|['\"]$", "");
    }
}
