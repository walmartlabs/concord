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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Content of the {@code _custom_forms.json} process state item.
 * <p/>
 * Records which custom forms a process has, which of them are stored in the process state
 * ({@code retainedForms}) and the immutable identities of the sources the remaining forms
 * can be reloaded from ({@code sources}, in the order they were applied to the workspace).
 * Never contains secret values.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record CustomFormsState(int version,
                               List<String> forms,
                               List<String> retainedForms,
                               List<Source> sources) {

    public static final int CURRENT_VERSION = 1;

    public static final String TYPE_GIT = "git";
    public static final String TYPE_MVN = "mvn";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public CustomFormsState {
        forms = forms == null ? List.of() : List.copyOf(forms);
        retainedForms = retainedForms == null ? List.of() : List.copyOf(retainedForms);
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public static CustomFormsState read(InputStream in) {
        try {
            CustomFormsState result = MAPPER.readValue(in, CustomFormsState.class);
            if (result.version() != CURRENT_VERSION) {
                throw new IllegalStateException("Unsupported custom forms state version: " + result.version());
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException("Error while reading the custom forms state", e);
        }
    }

    public byte[] toBytes() {
        try {
            return MAPPER.writeValueAsBytes(this);
        } catch (IOException e) {
            throw new UncheckedIOException("Error while writing the custom forms state", e);
        }
    }

    public boolean hasForm(String name) {
        return forms.contains(name);
    }

    /**
     * Returns {@code true} if the form's files are stored in the process state.
     */
    public boolean isRetained(String name) {
        return retainedForms.contains(name);
    }

    @JsonIgnore
    public boolean isEmpty() {
        return forms.isEmpty();
    }

    /**
     * An immutable source of custom form files.
     *
     * @param type     {@link #TYPE_GIT} or {@link #TYPE_MVN}
     * @param main     {@code true} for the process' own repository, {@code false} for imports
     * @param url      repository or artifact URL
     * @param revision resolved commit ID (git) or version (mvn)
     * @param digest   SHA-256 of the artifact (mvn only)
     * @param path     path inside the repository
     * @param dest     destination directory inside the workspace
     * @param exclude  export exclude patterns
     * @param secret   reference to the Secret used to access the source, never its value
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Source(String type,
                         boolean main,
                         String url,
                         String revision,
                         String digest,
                         String path,
                         String dest,
                         List<String> exclude,
                         SecretRef secret) {

        public Source {
            exclude = exclude == null ? List.of() : List.copyOf(exclude);
        }
    }

    public record SecretRef(String org, String name) {
    }
}
