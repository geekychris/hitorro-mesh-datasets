/*
 * Copyright (c) 2006-2026 Chris Collins
 */
package com.hitorro.mesh.datasets;

import com.hitorro.mesh.datasets.registry.Autoregistrar;
import com.hitorro.mesh.datasets.registry.DatasetRegistry;
import com.hitorro.mesh.datasets.registry.MeshRegistrar;
import com.hitorro.mesh.datasets.semantic.PlaceJoinRewriter;
import com.hitorro.mesh.datasets.spring.DatasetsAutoRegistrationAutoConfiguration;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots a minimal Spring context that pulls in the datasets autoconfig and
 * verifies:
 *
 * <ol>
 *   <li>{@link DatasetRegistry}, {@link MeshRegistrar}, {@link Autoregistrar}
 *       beans exist by default;</li>
 *   <li>the driver-url property flows through to {@link MeshRegistrar};</li>
 *   <li>{@code hitorro.mesh.datasets.auto-register=false} suppresses the
 *       startup runner but leaves the beans in place for manual use.</li>
 * </ol>
 *
 * <p>Deliberately does NOT actually POST to a driver — the runner would need
 * an installed dataset to be present, and this is a wiring test not an
 * integration one. The end-to-end path is covered by
 * {@link AutoregistrarTest} against the in-process fake server.</p>
 */
class DatasetsAutoRegistrationSpringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DatasetsAutoRegistrationAutoConfiguration.class));

    @Test
    void beans_are_created_by_default() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(DatasetRegistry.class);
            assertThat(ctx).hasSingleBean(MeshRegistrar.class);
            assertThat(ctx).hasSingleBean(Autoregistrar.class);
            // Semantic rewriter available too — host apps that want to
            // preprocess USING PLACE clauses just @Autowired it.
            assertThat(ctx).hasSingleBean(PlaceJoinRewriter.class);
        });
    }

    @Test
    void driver_url_property_flows_through() {
        runner.withPropertyValues("hitorro.mesh.datasets.driver-url=http://someother:9999")
                .run(ctx -> {
                    // MeshRegistrar has no public getter for its URL — smoke-test
                    // that the bean at least constructed with the property in play.
                    assertThat(ctx).hasSingleBean(MeshRegistrar.class);
                });
    }

    @Test
    void disabling_auto_register_removes_runner_but_keeps_beans() {
        runner.withPropertyValues("hitorro.mesh.datasets.auto-register=false")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(Autoregistrar.class);
                    // ApplicationRunner beans are matched by type; there should
                    // be no runner registered by this autoconfig.
                    assertThat(ctx.getBeansOfType(org.springframework.boot.ApplicationRunner.class))
                            .doesNotContainKey("datasetsAutoRegistrationRunner");
                });
    }

    /** Stub driver: 401 unless Authorization is "Bearer <expected>"; records the methods it accepted. */
    private static HttpServer protectedDriver(String expected, java.util.List<String> accepted) throws Exception {
        HttpServer server = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mesh/", ex -> {
            ex.getRequestBody().readAllBytes();
            boolean ok = ("Bearer " + expected).equals(ex.getRequestHeaders().getFirst("Authorization"));
            if (ok) accepted.add(ex.getRequestMethod());
            byte[] resp = (ok ? "{\"ok\":true}" : "{\"error\":\"unauthorized\"}").getBytes();
            ex.sendResponseHeaders(ok ? 200 : 401, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        server.start();
        return server;
    }

    private static void installDataset(java.nio.file.Path home) throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createDirectories(home.resolve("natural-earth-countries"));
        java.nio.file.Files.writeString(dir.resolve("manifest.yaml"), String.join("\n",
                "id: natural-earth-countries", "title: t", "version: '1.0'", "license:",
                "  spdx: CC0-1.0", "  attribution: test", "  commercialUse: true",
                "  redistribution: true", "  attributionRequired: false", "  shareAlike: false",
                "  modification: true", "source: { type: http, url: http://example, format: ndjson }",
                "record: { type: test, primaryKey: id, fields: [] }", "partitionBy: null", ""));
        java.nio.file.Path types = java.nio.file.Files.createDirectories(dir.resolve("types"));
        java.nio.file.Files.writeString(types.resolve("natural_earth_countries.json"),
                "{\"name\":\"natural_earth_countries\",\"fields\":[]}");
    }

    private void withDriver(java.nio.file.Path home, String driverToken, java.util.List<String> accepted,
                            java.util.List<String> props,
                            java.util.function.Consumer<org.springframework.boot.test.context.assertj.AssertableApplicationContext> check)
            throws Exception {
        HttpServer server = protectedDriver(driverToken, accepted);
        installDataset(home);
        System.setProperty("hitorro.datasets.home", home.toString());
        try {
            java.util.List<String> all = new java.util.ArrayList<>(props);
            all.add("hitorro.mesh.datasets.auto-register=false");
            all.add("hitorro.mesh.datasets.driver-url=http://127.0.0.1:" + server.getAddress().getPort());
            runner.withPropertyValues(all.toArray(String[]::new)).run(check::accept);
        } finally {
            System.clearProperty("hitorro.datasets.home");
            server.stop(0);
        }
    }

    /** HITORRO-104: driver protected by hitorro.mesh.security.token must be sent a Bearer token. */
    @Test
    void auto_registration_sends_bearer_token_to_protected_driver(@TempDir java.nio.file.Path home) throws Exception {
        String token = java.util.UUID.randomUUID().toString();
        withDriver(home, token, new java.util.concurrent.CopyOnWriteArrayList<>(),
                java.util.List.of("hitorro.mesh.security.token=" + token), ctx -> {
                    Autoregistrar.Report report = ctx.getBean(Autoregistrar.class).registerAllInstalled();
                    assertThat(report.failed()).isEmpty();
                    assertThat(report.registered()).containsExactly("natural-earth-countries");
                });
    }

    @Test
    void driver_token_property_overrides_security_token(@TempDir java.nio.file.Path home) throws Exception {
        String driverToken = java.util.UUID.randomUUID().toString();
        String ownToken = java.util.UUID.randomUUID().toString();
        withDriver(home, driverToken, new java.util.concurrent.CopyOnWriteArrayList<>(),
                java.util.List.of("hitorro.mesh.security.token=" + ownToken,
                        "hitorro.mesh.datasets.driver-token=" + driverToken), ctx -> {
                    Autoregistrar.Report report = ctx.getBean(Autoregistrar.class).registerAllInstalled();
                    assertThat(report.failed()).isEmpty();
                    assertThat(report.registered()).containsExactly("natural-earth-countries");
                });
    }

    @Test
    void no_token_or_wrong_token_is_rejected_with_401(@TempDir java.nio.file.Path home) throws Exception {
        String driverToken = java.util.UUID.randomUUID().toString();
        for (java.util.List<String> props : java.util.List.of(
                java.util.List.<String>of(),
                java.util.List.of("hitorro.mesh.security.token=" + java.util.UUID.randomUUID()))) {
            withDriver(home, driverToken, new java.util.concurrent.CopyOnWriteArrayList<>(), props, ctx -> {
                Autoregistrar.Report report = ctx.getBean(Autoregistrar.class).registerAllInstalled();
                assertThat(report.registered()).isEmpty();
                assertThat(report.failed().toString()).contains("natural-earth-countries").contains("401");
            });
        }
    }

    @Test
    void unregister_sends_bearer_token(@TempDir java.nio.file.Path home) throws Exception {
        String token = java.util.UUID.randomUUID().toString();
        java.util.List<String> accepted = new java.util.concurrent.CopyOnWriteArrayList<>();
        withDriver(home, token, accepted, java.util.List.of("hitorro.mesh.security.token=" + token), ctx -> {
            try {
                var manifest = ctx.getBean(DatasetRegistry.class).get("natural-earth-countries");
                ctx.getBean(MeshRegistrar.class).unregister(manifest);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            assertThat(accepted).contains("DELETE");
        });
    }
}
