package com.shopkube.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Deployed flow (REQ-002 AC-17). The real run happens only in CI against minikube, so this checks from the workflow
 * file that the e2e job still has the steps that prove it. No Docker, cluster or network is needed.
 * Surefire runs in the module folder, so the repository root is one level up.
 */
class ShoppingE2eWiringTest {

    private static final Path REPO = Path.of("..").toAbsolutePath().normalize();

    @Test
    void ac17_e2e_job_registers_logs_in_and_shops_through_api_with_the_token() throws IOException { // REQ-002 AC-17
        String script = e2eScript();

        // register and log in, then keep the token
        assertThat(script).contains("$api/register", "$api/login", "token=$(jq -r .token");
        // add to cart with the token, through /api
        assertThat(script).contains("shop=http://localhost:8081/api", "\"$shop/cart/me/items\"");
        assertThat(script).containsPattern("bearer \"\\$token\" \\| expect 200 [^\\n]*\\$\\(item 1 2\\)");
        // checkout with the token, then stock 23 and an empty cart
        assertThat(script).containsPattern("bearer \"\\$token\" \\| expect 201 [^\\n]*-X POST \"\\$shop/orders/me/checkout\"");
        assertThat(script).contains("bearer \"$token\" | expect 200 '.stock == 23' -H @- \"$shop/products/1\"");
        assertThat(script).contains("bearer \"$token\" | expect 200 '.items | length == 0' -H @- \"$shop/cart/me\"");
        // no token: 401 on cart and order calls
        assertThat(script).contains(
                "expect 401 \"$unauth\" \"$shop/cart/me\"",
                "expect 401 \"$unauth\" -X POST \"$shop/orders/me/checkout\"",
                "expect 401 \"$unauth\" \"$shop/orders/me\"");
    }

    private static String e2eScript() throws IOException {
        Map<?, ?> workflow = new Yaml().load(Files.readString(REPO.resolve(".github/workflows/ci-cd.yml")));
        Map<?, ?> job = (Map<?, ?>) ((Map<?, ?>) workflow.get("jobs")).get("e2e-minikube");
        assertThat(job).as("CI job e2e-minikube").isNotNull();
        for (Object step : (List<?>) job.get("steps")) {
            Map<?, ?> map = (Map<?, ?>) step;
            if ("End-to-end test (register, login, me, 401)".equals(map.get("name"))) {
                return String.valueOf(map.get("run"));
            }
        }
        throw new AssertionError("e2e step 'register, login, me, 401' not found");
    }
}
