package com.walmartlabs.concord.server.console;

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

/**
 * Thrown when the sources a process' custom forms must be loaded from are not available
 * or no longer match the ones the process was started with.
 */
public class CustomFormSourceUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CustomFormSourceUnavailableException(String message) {
        super(message);
    }

    public CustomFormSourceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
