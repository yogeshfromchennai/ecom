package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.NodeList;
import org.yaml.snakeyaml.Yaml;

/**
 * Build wiring (AC-17), checked from the build files themselves, so no Docker or CI runner is needed. It does not
 * build the image: it checks that the Dockerfile follows the pattern of the other services and that CI builds it.
 * Surefire runs in the module folder, so the repository root is one level up.
 */
class BuildWiringTest {

    private static final Path REPO = Path.of("..").toAbsolutePath().normalize();

    @Test
    void ac17_root_aggregator_lists_auth_service() throws Exception { // REQ-001 AC-17
        NodeList modules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(REPO.resolve("pom.xml").toFile()).getElementsByTagName("module");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < modules.getLength(); i++) {
            names.add(modules.item(i).getTextContent().trim());
        }

        assertThat(names).contains("auth-service");
    }

    @Test
    void ac17_neither_pom_turns_the_tests_off() throws IOException { // REQ-001 AC-17
        for (String pom : List.of("pom.xml", "auth-service/pom.xml")) {
            assertThat(Files.readString(REPO.resolve(pom))).as(pom)
                    .doesNotContain("skipTests", "maven.test.skip", "testFailureIgnore", "<skip>");
        }
    }

    @Test
    void ac17_ci_backend_job_builds_and_tests_the_whole_aggregator() throws IOException { // REQ-001 AC-17
        Map<?, ?> backend = job("backend");

        // runs from the repository root, unconditionally, and a failure fails the job
        assertThat(backend.keySet().stream().map(String::valueOf))
                .doesNotContain("if", "defaults", "continue-on-error");
        List<Map<?, ?>> mavenSteps = steps(backend).stream()
                .filter(step -> String.valueOf(step.get("run")).contains("mvn "))
                .toList();
        assertThat(mavenSteps).hasSize(1);
        assertThat(mavenSteps.get(0).keySet().stream().map(String::valueOf))
                .doesNotContain("if", "working-directory", "continue-on-error");

        String maven = String.valueOf(mavenSteps.get(0).get("run")).lines()
                .map(String::trim)
                .filter(line -> line.startsWith("mvn "))
                .findFirst().orElseThrow();
        // the command itself, without the output piping that follows it
        String command = maven.split("2>&1|\\|", 2)[0];
        assertThat(command)
                .containsPattern("\\s(verify|install)(\\s|$)")
                .doesNotContain("skipTests", "maven.test.skip", "testFailureIgnore")
                .doesNotContainPattern("\\s(-pl|--projects|-f|--file)[\\s=]");
    }

    @Test
    void ac17_dockerfile_follows_the_same_pattern_as_the_other_services() throws IOException { // REQ-001 AC-17
        List<String> auth = instructions("auth-service/Dockerfile");

        for (String service : List.of("product-service", "cart-service", "order-service")) {
            // every step of the other service's image, in the same order; extra hardening steps are allowed
            assertThat(auth).as("steps shared with " + service)
                    .containsSubsequence(instructions(service + "/Dockerfile"));
        }
        // the jar the runtime stage copies is the one this module builds
        assertThat(Files.readString(REPO.resolve("auth-service/pom.xml"))).contains("<finalName>app</finalName>");
    }

    @Test
    void ac17_ci_builds_the_auth_service_image_like_the_other_services() throws IOException { // REQ-001 AC-17
        String imageBuild = steps(job("e2e-minikube")).stream()
                .map(step -> String.valueOf(step.get("run")))
                .filter(run -> run.contains("minikube image build"))
                .findFirst().orElseThrow();
        assertThat(imageBuild).containsPattern(
                Pattern.compile("^\\s*for svc in [^;]*\\bauth-service\\b[^;]*;", Pattern.MULTILINE));

        Map<?, ?> strategy = (Map<?, ?>) job("publish-images").get("strategy");
        List<?> services = (List<?>) ((Map<?, ?>) strategy.get("matrix")).get("service");
        assertThat(services.stream().map(String::valueOf)).contains("auth-service");
    }

    private static Map<?, ?> job(String name) throws IOException {
        Map<?, ?> workflow = new Yaml().load(Files.readString(REPO.resolve(".github/workflows/ci-cd.yml")));
        Map<?, ?> job = (Map<?, ?>) ((Map<?, ?>) workflow.get("jobs")).get(name);
        assertThat(job).as("CI job " + name).isNotNull();
        return job;
    }

    private static List<Map<?, ?>> steps(Map<?, ?> job) {
        List<Map<?, ?>> steps = new ArrayList<>();
        for (Object step : (List<?>) job.get("steps")) {
            steps.add((Map<?, ?>) step);
        }
        return steps;
    }

    private static List<String> instructions(String dockerfile) throws IOException {
        return Files.readAllLines(REPO.resolve(dockerfile)).stream()
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .toList();
    }
}
