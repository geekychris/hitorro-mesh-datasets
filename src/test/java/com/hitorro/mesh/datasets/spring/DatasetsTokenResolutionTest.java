/*
 * Copyright (c) 2006-2026 Chris Collins
 */
package com.hitorro.mesh.datasets.spring;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** HITORRO-104: MESH_DRIVER_TOKEN, then driver-token, then hitorro.mesh.security.token. */
class DatasetsTokenResolutionTest {

    @Test
    void precedence() {
        var props = new DatasetsAutoRegistrationProperties();
        var env = new MockEnvironment().withProperty("hitorro.mesh.security.token", "own");
        assertThat(DatasetsAutoRegistrationAutoConfiguration.resolveToken(Map.of(), props, env)).isEqualTo("own");
        props.setDriverToken("prop");
        assertThat(DatasetsAutoRegistrationAutoConfiguration.resolveToken(Map.of(), props, env)).isEqualTo("prop");
        assertThat(DatasetsAutoRegistrationAutoConfiguration.resolveToken(
                Map.of("MESH_DRIVER_TOKEN", "envtok"), props, env)).isEqualTo("envtok");
        assertThat(DatasetsAutoRegistrationAutoConfiguration.resolveToken(
                Map.of("MESH_DRIVER_TOKEN", "  "), props, env)).isEqualTo("prop");
    }

    @Test
    void none_configured_yields_null() {
        assertThat(DatasetsAutoRegistrationAutoConfiguration.resolveToken(
                Map.of(), new DatasetsAutoRegistrationProperties(), new MockEnvironment())).isNull();
    }
}
