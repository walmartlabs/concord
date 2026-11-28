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

import java.util.Optional;

public class FormFileStoragePolicy {

    public static final long DEFAULT_MAX_SIZE_IN_BYTES = 5L * 1024L * 1024L;
    public static final long DEFAULT_MAX_FILES = 100L;

    private final FormFileStorageRule rule;
    private final long maxSizeInBytes;
    private final long maxFiles;

    public FormFileStoragePolicy(FormFileStorageRule rule) {
        this.maxSizeInBytes = Optional.ofNullable(rule)
                .map(FormFileStorageRule::maxSizeInBytes)
                .orElse(DEFAULT_MAX_SIZE_IN_BYTES);
        this.maxFiles = Optional.ofNullable(rule)
                .map(FormFileStorageRule::maxFiles)
                .orElse(DEFAULT_MAX_FILES);
        this.rule = FormFileStorageRule.of(
                rule != null ? rule.msg() : null,
                maxSizeInBytes,
                maxFiles);
    }

    public long getMaxSizeInBytes() {
        return maxSizeInBytes;
    }

    public long getMaxFiles() {
        return maxFiles;
    }

    public CheckResult<FormFileStorageRule, Long> checkSize(long size) {
        if (size > getMaxSizeInBytes()) {
            return CheckResult.error(new CheckResult.Item<>(rule, size));
        }
        return CheckResult.success();
    }

    public CheckResult<FormFileStorageRule, Long> checkFileCount(long count) {
        if (count > getMaxFiles()) {
            return CheckResult.error(new CheckResult.Item<>(rule, count));
        }
        return CheckResult.success();
    }
}
