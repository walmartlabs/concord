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
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';

vi.mock('../../../organisms', () => ({
    OrganizationActivity: (props: React.ComponentProps<typeof OrganizationActivity>) =>
        <OrganizationActivity {...props} />,
    BreadcrumbsToolbar: ({ children }: { children: React.ReactNode }) => <div>{children}</div>,
    ProjectListActivity: () => <div>Project list</div>,
    SecretListActivity: () => null,
    TeamListActivity: () => null,
    AuditLogActivity: () => null,
}));

vi.mock('../../index', () => ({
    NotFoundPage: () => <div>Not found</div>,
}));

vi.mock('../../CustomFormFilesPage/CustomFormFilesActivity', () => ({
    default: ({ orgName }: { orgName: string }) => <div>Form files for {orgName}</div>,
}));

vi.mock('../../../organisms/OrganizationActivity/OrganizationSettings', () => ({
    default: () => null,
}));

vi.mock('../../../organisms/OrganizationActivity/OrganizationProcesses', () => ({
    default: () => null,
}));

vi.mock('../../JsonStorePage/StoreListActivity', () => ({
    default: () => null,
}));

import OrganizationActivity from '../../../organisms/OrganizationActivity';
import OrganizationPage from '../index';

const CurrentPath = () => <div data-testid="path">{useLocation().pathname}</div>;

const renderPage = (path: string) => render(
    <MemoryRouter initialEntries={[path]}>
        <CurrentPath />
        <Routes>
            <Route path="/org/:orgName/*" element={<OrganizationPage />} />
        </Routes>
    </MemoryRouter>
);

afterEach(cleanup);

test('opens Form Files beneath the active organization tab', async () => {
    renderPage('/org/example/project');
    expect(screen.getByText('Project list')).toBeTruthy();

    fireEvent.click(screen.getByRole('link', { name: 'Form Files' }));

    expect(await screen.findByText('Form files for example')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Form Files' }).parentElement?.className).toContain('active');
    expect(screen.getByRole('link', { name: 'Projects' })).toBeTruthy();
    expect(screen.getByTestId('path').textContent).toBe('/org/example/formfiles');
});

test.each(['/org/example/formfiles/files', '/org/example/formfiles/access', '/org/example/custom-forms'])(
    'redirects the old route %s to the organization tab',
    async (path) => {
        renderPage(path);
        expect(await screen.findByText('Form files for example')).toBeTruthy();
        await waitFor(() => expect(screen.getByTestId('path').textContent).toBe('/org/example/formfiles'));
        expect(screen.getByRole('link', { name: 'Form Files' }).parentElement?.className).toContain('active');
    }
);
