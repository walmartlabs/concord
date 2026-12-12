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

import * as React from 'react';
import { useCallback, useState } from 'react';
import { Loader } from 'semantic-ui-react';
import { ConcordKey, RequestError } from '../../../api/common';
import { ResourceAccessEntry } from '../../../api/org';
import {
    getAccess as apiGetAccess,
    updateAccess as apiUpdateAccess,
} from '../../../api/org/customFormFiles';
import { useApi } from '../../../hooks/useApi';
import { TeamAccessList } from '../../molecules';
import { RequestErrorActivity } from '../../organisms';

interface Props {
    orgName: ConcordKey;
    path: string;
}

const CustomFormFileTeamAccessActivity = ({ orgName, path }: Props) => {
    const [refresh, setRefresh] = useState(false);
    const [saveError, setSaveError] = useState<RequestError>();
    const [saving, setSaving] = useState(false);
    const fetchAccess = useCallback(() => apiGetAccess(orgName, path), [orgName, path]);
    const { data, error, isLoading } = useApi<ResourceAccessEntry[]>(fetchAccess, {
        fetchOnMount: true,
        forceRequest: refresh,
    });

    const handleSubmit = useCallback(
        async (entries: ResourceAccessEntry[]) => {
            setSaving(true);
            setSaveError(undefined);
            try {
                await apiUpdateAccess(orgName, path, entries);
                setRefresh((value) => !value);
            } catch (error) {
                setSaveError(error as RequestError);
            } finally {
                setSaving(false);
            }
        },
        [orgName, path]
    );

    if (error) {
        return <RequestErrorActivity error={error} />;
    }
    if (saveError) {
        return <RequestErrorActivity error={saveError} />;
    }
    if (!data || isLoading) {
        return <Loader active={true} inline="centered" />;
    }

    return (
        <TeamAccessList data={data} submitting={saving} orgName={orgName} submit={handleSubmit} />
    );
};

export default CustomFormFileTeamAccessActivity;
