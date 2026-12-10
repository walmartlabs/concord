package com.walmartlabs.concord.server.security.ldap;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2025 Walmart Inc.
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LdapManagerImplTest {

    private static final String BASE = "dc=corp,dc=internal";

    @Test
    void validDnUnderSearchBase() {
        assertDoesNotThrow(() -> LdapManagerImpl.validateDn("CN=John Doe,OU=Users,DC=corp,DC=internal", BASE));
        assertDoesNotThrow(() -> LdapManagerImpl.validateDn("cn=a\\,b,dc=CORP,dc=internal", BASE));
        assertDoesNotThrow(() -> LdapManagerImpl.validateDn("cn=john,dc=any", null));
    }

    @Test
    void filterInjectionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> LdapManagerImpl.validateDn("(|(objectClass=*)(cn=*)),dc=corp,dc=internal", BASE));
        assertThrows(IllegalArgumentException.class,
                () -> LdapManagerImpl.validateDn("(&(objectClass=user)(title=VP*)),dc=corp,dc=internal", BASE));
    }

    @Test
    void dnOutsideSearchBaseIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> LdapManagerImpl.validateDn("cn=john,dc=other,dc=internal", BASE));
        assertThrows(IllegalArgumentException.class,
                () -> LdapManagerImpl.validateDn("cn=john,dc=internal", BASE));
    }

    @Test
    void malformedDnIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> LdapManagerImpl.validateDn("", BASE));
        assertThrows(IllegalArgumentException.class, () -> LdapManagerImpl.validateDn("   ", BASE));
        assertThrows(IllegalArgumentException.class, () -> LdapManagerImpl.validateDn("not a dn", BASE));
    }
}
