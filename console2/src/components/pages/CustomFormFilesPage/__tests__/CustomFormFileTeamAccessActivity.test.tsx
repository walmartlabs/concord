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
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
    getAccess: vi.fn(),
    updateAccess: vi.fn(),
    useApi: vi.fn(),
}));

vi.mock('../../../../api/org/customFormFiles', () => ({
    ...mocks,
}));

vi.mock('../../../../hooks/useApi', () => ({
    useApi: mocks.useApi,
}));

vi.mock('../../../molecules', () => ({
    TeamAccessList: ({ data, submit }: { data: unknown[]; submit: (entries: unknown[]) => void }) => (
        <div>
            <span>{data.length} team access entries</span>
            <button onClick={() => submit(data)}>Save team access</button>
        </div>
    ),
}));

vi.mock('../../../organisms', () => ({
    RequestErrorActivity: () => null,
}));

import CustomFormFileTeamAccessActivity from '../CustomFormFileTeamAccessActivity';

const teamAccess = [{ teamId: 'team-id', teamName: 'form-maintainers', level: 'WRITER' }];

afterEach(cleanup);

beforeEach(() => {
    vi.clearAllMocks();
    mocks.getAccess.mockResolvedValue(teamAccess);
    mocks.updateAccess.mockResolvedValue(new Response());
    mocks.useApi.mockReturnValue({ data: teamAccess, isLoading: false });
});

test('loads and saves per-file team access for the selected organization file', async () => {
    render(<CustomFormFileTeamAccessActivity orgName="test-org" path="forms/testForm/index.html" />);

    expect(screen.getByText('1 team access entries')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Save team access' }));

    await waitFor(() => {
        expect(mocks.updateAccess).toHaveBeenCalledWith(
            'test-org',
            'forms/testForm/index.html',
            teamAccess
        );
    });
});
