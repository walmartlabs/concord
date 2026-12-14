package com.walmartlabs.concord.server.events;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2020 Walmart Inc.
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

import com.walmartlabs.concord.server.org.secret.SecretManager;
import com.walmartlabs.concord.server.org.triggers.TriggerEntry;
import com.walmartlabs.concord.server.org.triggers.TriggerRunAs;
import com.walmartlabs.concord.server.org.triggers.TriggerUtils;
import com.walmartlabs.concord.server.security.UserPrincipal;
import com.walmartlabs.concord.server.security.UserSecurityContext;
import com.walmartlabs.concord.server.security.apikey.ApiKeyEntry;
import com.walmartlabs.concord.server.user.UserEntry;
import com.walmartlabs.concord.server.user.UserManager;

import javax.inject.Inject;

public class TriggerEventInitiatorResolver {

    private final SecretManager secretManager;
    private final UserManager userManager;
    private final UserSecurityContext userSecurityContext;

    @Inject
    public TriggerEventInitiatorResolver(SecretManager secretManager,
                                         UserManager userManager,
                                         UserSecurityContext userSecurityContext) {

        this.secretManager = secretManager;
        this.userManager = userManager;
        this.userSecurityContext = userSecurityContext;
    }

    public UserEntry resolve(TriggerEntry trigger, Event event) throws Exception {
        TriggerRunAs runAs = TriggerUtils.getRunAs(trigger);
        if (runAs != null) {
            return resolveRunAs(trigger, runAs);
        }

        boolean useInitiator = TriggerUtils.isUseInitiator(trigger);
        if (useInitiator) {
            UserEntry initiator = event.initiator().get();
            if (initiator != null) {
                return initiator;
            }
        }

        return UserPrincipal.assertCurrent().getUser();
    }

    private UserEntry resolveRunAs(TriggerEntry trigger, TriggerRunAs runAs) throws Exception {
        ApiKeyEntry apiKey = userSecurityContext.runAs(TriggerRunAs.SYSTEM_USER_ID, () ->
                secretManager.assertApiKey(trigger.getProjectId(), trigger.getOrgId(), runAs.secretName(), null));

        UserEntry u = userManager.get(apiKey.getUserId()).orElse(null);
        if (u == null) {
            throw new IllegalStateException("Can't find user with API token from secret '" + runAs.secretName() + "'");
        }
        if (u.isDisabled()) {
            throw new IllegalStateException("User '" + u.getName() + "' (" + u.getId() + ") disabled");
        }
        return u;
    }
}
