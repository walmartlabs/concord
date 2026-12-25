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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import org.immutables.value.Value;

import javax.annotation.Nullable;
import java.io.Serializable;

@Value.Immutable
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonSerialize(as = ImmutableFormFileStorageRule.class)
@JsonDeserialize(as = ImmutableFormFileStorageRule.class)
public interface FormFileStorageRule extends Serializable {

    long serialVersionUID = 1L;

    @Nullable
    @Value.Parameter
    String msg();

    @Nullable
    @Value.Parameter
    Long maxSizeInBytes();

    @Nullable
    @Value.Parameter
    Long maxFiles();

    static FormFileStorageRule of(String msg, Long maxSizeInBytes, Long maxFiles) {
        return ImmutableFormFileStorageRule.of(msg, maxSizeInBytes, maxFiles);
    }
}
