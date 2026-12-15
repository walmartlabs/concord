package com.walmartlabs.concord.policyengine;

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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormFileStoragePolicyTest {

    @Test
    void defaultLimitsApplyWithoutARule() {
        var policy = new FormFileStoragePolicy(null);
        assertEquals(5L * 1024 * 1024, policy.getMaxSizeInBytes());
        assertEquals(100, policy.getMaxFiles());
        assertTrue(policy.checkSize(policy.getMaxSizeInBytes()).getDeny().isEmpty());
        assertTrue(policy.checkFileCount(100).getDeny().isEmpty());
        assertEquals(policy.getMaxSizeInBytes() + 1,
                policy.checkSize(policy.getMaxSizeInBytes() + 1).getDeny().get(0).getEntity());
        assertEquals(101, policy.checkFileCount(101).getDeny().get(0).getEntity());
        assertEquals(policy.getMaxFiles(), policy.checkFileCount(101).getDeny().get(0).getRule().maxFiles());
    }

    @Test
    void customAndPartialRulesUseIndependentLimits() {
        var policy = new FormFileStoragePolicy(FormFileStorageRule.of("limit {0} of {1}", 10L, 2L));
        assertEquals(10, policy.getMaxSizeInBytes());
        assertEquals(2, policy.getMaxFiles());
        assertTrue(policy.checkSize(10).getDeny().isEmpty());
        assertTrue(policy.checkFileCount(2).getDeny().isEmpty());
        assertEquals("limit {0} of {1}", policy.checkSize(11).getDeny().get(0).getRule().msg());
        assertEquals(3, policy.checkFileCount(3).getDeny().get(0).getEntity());

        assertEquals(100, new FormFileStoragePolicy(FormFileStorageRule.of(null, 10L, null)).getMaxFiles());
        assertEquals(5L * 1024 * 1024,
                new FormFileStoragePolicy(FormFileStorageRule.of(null, null, 2L)).getMaxSizeInBytes());
        var zeroLimits = new FormFileStoragePolicy(FormFileStorageRule.of(null, 0L, 0L));
        assertTrue(zeroLimits.checkSize(0).getDeny().isEmpty());
        assertTrue(zeroLimits.checkFileCount(0).getDeny().isEmpty());
        assertEquals(1, zeroLimits.checkSize(1).getDeny().size());
        assertEquals(1, zeroLimits.checkFileCount(1).getDeny().size());
    }

    @Test
    void policyEngineProvidesFormFileStoragePolicy() {
        var rules = PolicyEngineRules.builder().formFileStorageRule(FormFileStorageRule.of(null, 9L, 3L)).build();
        var policy = new PolicyEngine(rules).getFormFileStoragePolicy();
        assertEquals(9, policy.getMaxSizeInBytes());
        assertEquals(3, policy.getMaxFiles());
    }
}
