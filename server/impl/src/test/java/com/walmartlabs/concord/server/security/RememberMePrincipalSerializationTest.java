package com.walmartlabs.concord.server.security;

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

import com.walmartlabs.concord.common.ObjectMapperProvider;
import com.walmartlabs.concord.server.cfg.PrincipalSerializationConfiguration;
import com.walmartlabs.concord.server.cfg.RememberMeConfiguration;
import com.walmartlabs.concord.server.security.apikey.ApiKey;
import com.walmartlabs.concord.server.security.apikey.ApiKeyPrincipalSerializer;
import com.walmartlabs.concord.server.security.github.GithubKey;
import com.walmartlabs.concord.server.security.github.GithubKeyPrincipalSerializer;
import com.walmartlabs.concord.server.security.ldap.UsernamePasswordTokenPrincipalSerializer;
import com.walmartlabs.concord.server.security.rememberme.ConcordRememberMeManager;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.lang.io.Serializer;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.web.subject.support.DefaultWebSubjectContext;
import org.junit.jupiter.api.Test;

import java.io.InvalidClassException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RememberMePrincipalSerializationTest {

    @Test
    void readsCookiesWrittenByTheLegacySerializer() {
        var manager = rememberMeManager(principalSerializer(false, true));
        var principals = cookiePrincipals();
        var context = webContext(manager, PrincipalCollectionSerializer.legacySerialize(principals));

        assertRestoredPrincipals(principals, manager.getRememberedPrincipals(context));
    }

    @Test
    void writesLegacyCookiesDuringRollingUpgrade() {
        var writer = cookieSerializer(principalSerializer(true, true));
        var reader = cookieSerializer(principalSerializer(false, true));
        var principals = cookiePrincipals();
        var bytes = writer.serialize(principals);

        assertEquals((byte) 0xac, bytes[0]);
        assertRestoredPrincipals(principals, reader.deserialize(bytes));
    }

    @Test
    void retiresLegacyCookieReadsAndKeepsProcessRestoreAndJsonCookiesWorking() {
        var serializer = principalSerializer(false, false);
        var manager = rememberMeManager(serializer);
        var cookie = manager.getSerializer();
        var principals = cookiePrincipals();
        var legacy = PrincipalCollectionSerializer.legacySerialize(principals);
        var context = webContext(manager, legacy);

        assertThrows(IllegalArgumentException.class, () -> manager.getRememberedPrincipals(context));
        verify((HttpServletResponse) context.getServletResponse()).addHeader(eq("Set-Cookie"), startsWith("rememberMe=deleteMe"));
        assertRestoredPrincipals(principals, serializer.deserialize(legacy).orElseThrow());
        assertRestoredPrincipals(principals, cookie.deserialize(cookie.serialize(principals)));
    }

    @Test
    void rejectsIncompatibleMigrationSettings() {
        assertThrows(IllegalArgumentException.class, () -> principalSerializer(true, false));
    }

    @Test
    void readsUsernamePasswordSnapshotWithoutHost() {
        var mapper = new ObjectMapperProvider().get();
        var serializer = new UsernamePasswordTokenPrincipalSerializer(mapper);
        var data = """
                {"username":"test-user","password":"test-password","rememberMe":true}
                """;

        var restored = serializer.deserialize(data.getBytes(StandardCharsets.UTF_8));

        assertEquals("test-user", restored.getUsername());
        assertArrayEquals("test-password".toCharArray(), restored.getPassword());
        assertTrue(restored.isRememberMe());
        assertNull(restored.getHost());
    }

    @Test
    void rejectsUnsupportedLegacyPrincipalClasses() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var principals = new SimplePrincipalCollection(LocalDate.of(2026, 1, 1), "test");

        assertFilterRejects(cookie, PrincipalCollectionSerializer.legacySerialize(principals));
    }

    @Test
    void rejectsProcessOnlyPrincipalTypesInJsonCookies() {
        var serializer = principalSerializer(false, true);
        var cookie = cookieSerializer(serializer);
        var principals = new SimplePrincipalCollection(new GithubKey("test-key", UUID.randomUUID(), null), "github");
        var json = serializer.serialize(principals);

        var restored = serializer.deserialize(json).orElseThrow().oneByType(GithubKey.class);
        assertEquals("test-key", restored.getKey());
        var error = assertThrows(RuntimeException.class, () -> cookie.deserialize(json));
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
    }

    @Test
    void rejectsStringsInLegacyPrincipalSlots() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var principals = new SimplePrincipalCollection("test-user", "test");

        assertThrows(IllegalArgumentException.class, () -> cookie.deserialize(PrincipalCollectionSerializer.legacySerialize(principals)));
    }

    @Test
    void rejectsOversizedLegacyCookies() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var principals = new SimplePrincipalCollection(new UsernamePasswordToken("test-user", "a".repeat(4096)), "test");

        assertThrows(IllegalArgumentException.class, () -> cookie.deserialize(PrincipalCollectionSerializer.legacySerialize(principals)));
    }

    @Test
    void boundsLegacyCollectionCapacity() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var principals = new SimplePrincipalCollection();
        for (var i = 0; i < 200; i++) {
            principals.add(new UsernamePasswordToken("test-user", (char[]) null), "test");
        }

        assertFilterRejects(cookie, PrincipalCollectionSerializer.legacySerialize(principals));
    }

    @Test
    void boundsLegacyReferences() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var principals = new SimplePrincipalCollection();
        for (var i = 0; i < 96; i++) {
            principals.add(new UsernamePasswordToken("test-user", (char[]) null, true, "localhost"), "test");
        }

        assertFilterRejects(cookie, PrincipalCollectionSerializer.legacySerialize(principals));
    }

    @Test
    void boundsLegacyDepth() {
        var cookie = cookieSerializer(principalSerializer(false, true));
        var nested = new LinkedHashSet<>();
        for (var i = 0; i < 14; i++) {
            nested = new LinkedHashSet<>(Set.of(nested));
        }
        nested.add(new UsernamePasswordToken("test-user", "test-password"));

        assertFilterRejects(cookie, PrincipalCollectionSerializer.legacySerialize(new SimplePrincipalCollection(nested, "test")));
    }

    private static void assertFilterRejects(Serializer<PrincipalCollection> cookie, byte[] bytes) {
        var error = assertThrows(RuntimeException.class, () -> cookie.deserialize(bytes));
        assertInstanceOf(InvalidClassException.class, error.getCause());
    }

    private static SimplePrincipalCollection cookiePrincipals() {
        var principals = new SimplePrincipalCollection();
        principals.add(new UsernamePasswordToken("test-user", "test-password", true, "localhost"), "ldap");
        principals.add(new ApiKey(UUID.randomUUID(), UUID.randomUUID(), "test-key", true), "apikey");
        return principals;
    }

    private static void assertRestoredPrincipals(PrincipalCollection expected, PrincipalCollection restored) {
        assertEquals(expected.getRealmNames(), restored.getRealmNames());
        var token = restored.oneByType(UsernamePasswordToken.class);
        assertEquals("test-user", token.getUsername());
        assertArrayEquals("test-password".toCharArray(), token.getPassword());
        assertEquals("localhost", token.getHost());
        assertTrue(token.isRememberMe());
        var apiKey = restored.oneByType(ApiKey.class);
        assertEquals(expected.oneByType(ApiKey.class).getKeyId(), apiKey.getKeyId());
        assertEquals(expected.oneByType(ApiKey.class).getUserId(), apiKey.getUserId());
        assertEquals("test-key", apiKey.getKey());
        assertTrue(apiKey.isRememberMe());
    }

    private static PrincipalCollectionSerializer principalSerializer(boolean legacyWrite, boolean legacyCookieRead) {
        var config = mock(PrincipalSerializationConfiguration.class);
        when(config.isLegacyWriteEnabled()).thenReturn(legacyWrite);
        when(config.isLegacyCookieReadEnabled()).thenReturn(legacyCookieRead);
        var mapper = new ObjectMapperProvider().get();
        return new PrincipalCollectionSerializer(mapper, Set.of(new UsernamePasswordTokenPrincipalSerializer(mapper),
                new ApiKeyPrincipalSerializer(mapper), new GithubKeyPrincipalSerializer(mapper)), config);
    }

    private static Serializer<PrincipalCollection> cookieSerializer(PrincipalCollectionSerializer serializer) {
        return rememberMeManager(serializer).getSerializer();
    }

    private static ConcordRememberMeManager rememberMeManager(PrincipalCollectionSerializer serializer) {
        var config = mock(RememberMeConfiguration.class);
        when(config.getRememberMeMaxAge()).thenReturn(Duration.ofDays(14));
        return new ConcordRememberMeManager(config, serializer);
    }

    private static DefaultWebSubjectContext webContext(ConcordRememberMeManager manager, byte[] plaintext) {
        var encrypted = manager.getCipherService().encrypt(plaintext, manager.getEncryptionCipherKey()).getBytes();
        var cookie = new Cookie(manager.getCookie().getName(), Base64.getEncoder().encodeToString(encrypted));
        var request = mock(HttpServletRequest.class);
        when(request.getCookies()).thenReturn(new Cookie[]{cookie});
        when(request.getContextPath()).thenReturn("");
        var context = new DefaultWebSubjectContext();
        context.setServletRequest(request);
        context.setServletResponse(mock(HttpServletResponse.class));
        return context;
    }
}
