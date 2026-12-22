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
import * as React from 'react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Search } from 'semantic-ui-react';

import { get as apiGet, list as apiList, UserEntry } from '../../../api/user';
import { ConcordId, RequestError } from '../../../api/common';

interface Props {
    defaultUserId?: ConcordId;
    placeholder?: string;
    onSelect?: (value: UserEntry) => void;
}

const renderDescription = (e: UserEntry): string => (e.email ? `${e.name} - ${e.email}` : e.name);

const renderTitle = (e: UserEntry) => (e.displayName ? e.displayName : e.name);

export default ({ defaultUserId, placeholder, onSelect }: Props) => {
    const [value, setValue] = useState<string | undefined>();
    const [loading, setLoading] = useState(false);
    const [items, setItems] = useState<UserEntry[]>([]);
    const [error, setError] = useState<RequestError>();
    const request = useRef(0);

    // Only the latest lookup may update the field, including its loading and error state.
    const lookup = useCallback(
        async (filter?: string) => {
            const current = ++request.current;
            setItems([]);
            setError(undefined);
            if (filter === undefined ? !defaultUserId : filter.trim().length < 3) {
                setLoading(false);
                return;
            }

            setLoading(true);
            try {
                if (filter === undefined) {
                    const user = await apiGet(defaultUserId);
                    if (current === request.current) {
                        setValue(user ? renderTitle(user) : undefined);
                    }
                } else {
                    const result = await apiList(0, 10, filter);
                    if (current === request.current) {
                        setItems(result.items);
                    }
                }
            } catch (e) {
                if (current === request.current) {
                    setError(e);
                }
            } finally {
                if (current === request.current) {
                    setLoading(false);
                }
            }
        },
        [defaultUserId]
    );

    useEffect(() => {
        lookup();
        return () => {
            request.current++;
        };
    }, [lookup]);

    const results = items.map((i) => ({
        key: i.id,
        title: renderTitle(i),
        description: renderDescription(i)
    }));

    return (
        <Search
            fluid={true}
            input={{
                placeholder,
                error: !!error
            }}
            value={value}
            loading={loading}
            results={results}
            onSearchChange={(ev, data) => {
                setValue(data.value);
                lookup(data.value ?? '');
            }}
            onResultSelect={(ev, data) => {
                setValue(data.result.title);

                if (onSelect) {
                    const item = items.find((i) => i.id === data.result.key);
                    if (item) {
                        onSelect(item);
                    }
                }
            }}
        />
    );
};
