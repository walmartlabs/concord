package com.walmartlabs.concord.server.process.form;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2026 Walmart Inc.
 * -----
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * =====
 */

import com.walmartlabs.concord.sdk.Constants;
import com.walmartlabs.concord.server.process.state.ProcessStateManager;
import com.walmartlabs.concord.server.sdk.PartialProcessKey;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomFormFileMarkerTest {

    @Test
    void recognizesNestedResourcesForMarkedForms() {
        var stateManager = mock(ProcessStateManager.class);
        var processKey = PartialProcessKey.from(UUID.randomUUID());
        when(stateManager.exists(processKey, "forms/my-form/assets/logo.svg")).thenReturn(false);
        when(stateManager.get(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), any()))
                .thenAnswer(invocation -> {
                    Function<InputStream, Optional<Boolean>> reader = invocation.getArgument(2);
                    return reader.apply(new ByteArrayInputStream(
                            "{\"version\":1,\"forms\":[\"other-form\",\"my-form\"]}".getBytes(StandardCharsets.UTF_8)));
                });

        assertTrue(CustomFormFileMarker.exists(stateManager, processKey, "forms/my-form/assets/logo.svg"));
    }

    @Test
    void doesNotMatchSimilarFormNames() {
        var stateManager = mock(ProcessStateManager.class);
        var processKey = PartialProcessKey.from(UUID.randomUUID());
        when(stateManager.exists(processKey, "forms/my-formish")).thenReturn(false);
        when(stateManager.get(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), any()))
                .thenAnswer(invocation -> {
                    Function<InputStream, Optional<Boolean>> reader = invocation.getArgument(2);
                    return reader.apply(new ByteArrayInputStream(
                            "{\"version\":1,\"forms\":[\"my-form\"]}".getBytes(StandardCharsets.UTF_8)));
                });

        assertFalse(CustomFormFileMarker.exists(stateManager, processKey, "forms/my-formish"));
    }

    @Test
    void doesNotReadMarkerForUnrelatedResourcePaths() {
        var stateManager = mock(ProcessStateManager.class);
        var processKey = PartialProcessKey.from(UUID.randomUUID());
        when(stateManager.exists(processKey, "forms2/my-formish")).thenReturn(false);

        assertFalse(CustomFormFileMarker.exists(stateManager, processKey, "forms2/my-formish"));
        verify(stateManager, never()).get(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), any());
    }

    @Test
    void preservesLegacyProcessStateResources() {
        var stateManager = mock(ProcessStateManager.class);
        var processKey = PartialProcessKey.from(UUID.randomUUID());
        when(stateManager.exists(processKey, "forms/my-form")).thenReturn(true);
        assertTrue(CustomFormFileMarker.exists(stateManager, processKey, "forms/my-form"));
        verify(stateManager, never()).get(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), any());
    }
}
